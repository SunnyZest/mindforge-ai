package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.client.ai.calendar.dto.InvitationExtractRequest;
import com.zest.mindforgeai.client.ai.calendar.dto.InvitationExtractResponse;
import com.zest.mindforgeai.client.AiServiceClient;
import com.zest.mindforgeai.common.constant.AiQuotaScene;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.pojo.dto.InvitationExtractDTO;
import com.zest.mindforgeai.pojo.vo.InvitationExtractVO;
import com.zest.mindforgeai.service.AiQuotaService;
import com.zest.mindforgeai.service.InvitationExtractService;
import com.zest.mindforgeai.service.support.invitation.InvitationEventProcessor;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Locale;
import java.util.Set;

/**
 * 面试邀约抽取实现。
 * <p>
 * ★ <b>这个类的核心不是「调 AI」，而是「不信 AI」。</b>
 * 模型返回的每个字段都要过三道闸，任何一道不过就当它没说过：
 * <ol>
 *   <li><b>evidence 子串校验（硬闸）</b>：模型对每个字段回一段「支撑该值的原文片段」，
 *       这里校验 {@code 原文.contains(片段)}，不过就丢弃该字段。这条不依赖模型听话 ——
 *       即使它编了一个不存在的面试时间，片段在原文里也找不到，照样被扔掉。</li>
 *   <li><b>枚举与区间钳制</b>：{@code eventType} / {@code eventMode} 必须在白名单里，
 *       {@code durationMinutes} 必须在 0~1440，越界一律置 null，不猜。</li>
 *   <li><b>时间可解析</b>：解析不了就是 null。绝不「大概是今天吧」。</li>
 * </ol>
 * 唯一允许推导的是「明天」「下周三」这类相对表述的换算，且必须由 Python 侧
 * 回 {@code eventAtDerived = true}，前端标黄让人核对 —— 换算错一小时，
 * 邮件提醒就会在错的时间发出去。
 *
 * @author crx
 * @since 2026-10-28
 */
@Slf4j
@Service
public class InvitationExtractServiceImpl implements InvitationExtractService {

    /** 限流 key 前缀：按<b>用户</b>计，不按 IP —— 同一个办公室的两个人不该互相挤占额度 */
    private static final String PREFIX_QUOTA = "mf:invitation:extract:u:";

    /**
     * 每用户每小时的识别次数。
     * <p>
     * 实测正常用量一天 1~3 次（收到邀约才用一次），20 次/小时足够覆盖
     * 「一次邀约反复调格式试几遍」的场景，同时挡住脚本刷 AI 额度。
     */
    private static final int MAX_PER_HOUR = 20;

    /** 粘贴文本的字符上限，与 {@link InvitationExtractDTO#getText()} 的 {@code @Size} 保持一致 */
    private static final int MAX_TEXT_CHARS = 20_000;

    /** 文件字节上限，与前端一致 */
    private static final int MAX_FILE_BYTES = 10 * 1024 * 1024;

    private static final Set<String> ALLOWED_FILE_TYPES =
            Set.of("PDF", "DOCX", "TXT", "MD", "PNG", "JPG");

    private final AiServiceClient aiServiceClient;
    private final StringRedisTemplate redis;
    private final InvitationEventProcessor processor;
    private final AiQuotaService aiQuotaService;

    public InvitationExtractServiceImpl(AiServiceClient aiServiceClient,
                                        @Qualifier("guardStringRedisTemplate") StringRedisTemplate redis,
                                        InvitationEventProcessor processor,
                                        AiQuotaService aiQuotaService) {
        this.aiServiceClient = aiServiceClient;
        this.redis = redis;
        this.processor = processor;
        this.aiQuotaService = aiQuotaService;
    }

    @Override
    public InvitationExtractVO extract(InvitationExtractDTO dto) {
        Long userId = SecurityUtils.getUserId();
        boolean byFile = "FILE".equalsIgnoreCase(dto.getSource());

        // 先校验入参再扣额度：参数错是白费，不该占用户的次数
        String fileType = byFile ? normalizeFileType(dto.getFileType()) : null;
        String text = byFile ? null : trimToNull(dto.getText());
        validateInput(byFile, fileType, text, dto.getContentBase64());
        // 统一闸门：分钟级限速 + token/全局预算 + kill switch；原有的每小时 20 次继续保留。
        aiQuotaService.consume(AiQuotaScene.INVITATION_EXTRACT, userId);
        checkQuota(userId);

        InvitationExtractResponse data = invokeAiExtract(userId, byFile, fileType, text, dto.getContentBase64());
        String sourceText = resolveAndValidateSourceText(userId, byFile, text, data);

        InvitationEventProcessor.ProcessedResult processed = processor.process(
                userId, data.events(), sourceText, byFile, fileType,
                Boolean.TRUE.equals(data.truncated()));

        log.info("[method=extract] userId={} byFile={} sourceTextLength={} candidateCount={} droppedFields={}",
                userId, byFile, countChars(sourceText), processed.events().size(), processed.droppedFields());

        return InvitationExtractVO.of(processed.events(), countChars(sourceText), processed.warning());
    }

    private InvitationExtractResponse invokeAiExtract(Long userId, boolean byFile,
                                                                   String fileType, String text,
                                                                   String contentBase64) {
        return aiServiceClient.extractInvitation(
                new InvitationExtractRequest(
                        String.valueOf(userId),
                        text,
                        fileType,
                        byFile ? contentBase64 : null));
    }

    private String resolveAndValidateSourceText(Long userId, boolean byFile, String text,
                                                InvitationExtractResponse data) {
        String sourceText = byFile ? data.sourceText() : text;
        if (!StringUtils.hasText(sourceText)) {
            log.error("[method=extract] 邀约抽取没有拿到原文，无法做证据校验 userId={} byFile={}", userId, byFile);
            throw new BizException(ErrorCode.AI_SERVICE_ERROR, "识别结果缺少原文，无法校验，请稍后重试");
        }
        return sourceText;
    }

    // ---------- 入参校验与限流 ----------

    private String normalizeFileType(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        // 前端把 JPEG 统一成 JPG 再传，这里再兜一次（别的客户端未必这么做）
        return "JPEG".equals(value) ? "JPG" : value;
    }

    /**
     * 入参兜底校验。
     * <p>
     * DTO 上已经有 {@code @AssertTrue} 挡在入口，这里是防「绕过校验直接调 service」的
     * 兜底 —— 同 {@code LoginAttemptServiceImpl} 里截断用户名的写法。
     */
    private void validateInput(boolean byFile, String fileType, String text, String contentBase64) {
        if (!byFile) {
            if (!StringUtils.hasText(text)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "请先粘贴邀约内容");
            }
            if (text.length() > MAX_TEXT_CHARS) {
                throw new BizException(ErrorCode.PARAM_INVALID,
                        String.format("内容最长 %d 个字符（当前 %d），请只粘贴邀约相关的部分",
                                MAX_TEXT_CHARS, text.length()));
            }
            return;
        }

        if (!ALLOWED_FILE_TYPES.contains(fileType)) {
            throw new BizException(ErrorCode.FILE_TYPE_UNSUPPORTED,
                    "只支持 PDF / DOCX / TXT / MD / PNG / JPG");
        }
        if (!StringUtils.hasText(contentBase64)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "上传文件时请提供文件内容");
        }
        // 不真解码：按 base64 长度估字节数（4 字符 → 3 字节），避免为了一次校验
        // 在内存里再复制一份 10MB 的字节数组
        long estimatedBytes = (long) contentBase64.length() * 3 / 4;
        if (estimatedBytes > MAX_FILE_BYTES) {
            throw new BizException(ErrorCode.FILE_TOO_LARGE,
                    String.format("文件不能超过 %dMB", MAX_FILE_BYTES / 1024 / 1024));
        }
    }

    /**
     * 每用户每小时的识别次数限制。
     * <p>
     * ★ 计数在<b>调 AI 之前</b>就 +1，失败也照样占额度 —— 这是刻意的：
     * 额度防的是 AI 调用成本，不是「成功的次数」。如果只在成功时计数，
     * 一个把请求打到超时的脚本可以无限消耗模型 token。
     * <p>
     * Redis 不可用时放行（fail-open），与 {@code LoginAttemptServiceImpl} 同一套取舍：
     * 限流组件故障不该升级成「功能全挂」。
     */
    private void checkQuota(Long userId) {
        String key = PREFIX_QUOTA + userId;
        try {
            Long count = redis.opsForValue().increment(key);
            if (count == null) {
                return;
            }
            // 只在第一次设过期，后续不续期 —— 否则一直用的用户永远等不到窗口重置
            if (count == 1L) {
                redis.expire(key, Duration.ofHours(1));
            }
            if (count > MAX_PER_HOUR) {
                log.warn("邀约识别触发限流 userId={} count={}", userId, count);
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS,
                        String.format("识别次数太频繁，每小时最多 %d 次，请稍后再试", MAX_PER_HOUR));
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("邀约识别限流检查失败（Redis 不可用？），本次放行 userId={}", userId, e);
        }
    }

    // ---------- 小工具 ----------

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 有效字符数：不含空白，前端拿来显示「已读取 N 字」 */
    private static int countChars(String text) {
        if (text == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c) && c != '\u00a0' && c != '\u3000') {
                count++;
            }
        }
        return count;
    }

}
