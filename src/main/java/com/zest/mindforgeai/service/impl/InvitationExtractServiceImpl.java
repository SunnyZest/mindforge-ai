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
import com.zest.mindforgeai.service.support.invitation.InvitationExtractGuard;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;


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

    private final AiServiceClient aiServiceClient;
    private final InvitationExtractGuard guard;
    private final InvitationEventProcessor processor;
    private final AiQuotaService aiQuotaService;

    public InvitationExtractServiceImpl(AiServiceClient aiServiceClient,
                                        InvitationExtractGuard guard,
                                        InvitationEventProcessor processor,
                                        AiQuotaService aiQuotaService) {
        this.aiServiceClient = aiServiceClient;
        this.guard = guard;
        this.processor = processor;
        this.aiQuotaService = aiQuotaService;
    }

    @Override
    public InvitationExtractVO extract(InvitationExtractDTO dto) {
        Long userId = SecurityUtils.getUserId();
        // 先校验入参再扣额度：参数错是白费，不该占用户的次数
        InvitationExtractGuard.NormalizedInput input = guard.prepare(dto);
        // 统一闸门：分钟级限速 + token/全局预算 + kill switch；原有的每小时 20 次继续保留。
        aiQuotaService.consume(AiQuotaScene.INVITATION_EXTRACT, userId);
        guard.consumeHourlyQuota(userId);

        InvitationExtractResponse data = invokeAiExtract(userId, input.byFile(), input.fileType(),
                input.text(), dto.getContentBase64());
        String sourceText = resolveAndValidateSourceText(userId, input.byFile(), input.text(), data);

        InvitationEventProcessor.ProcessedResult processed = processor.process(
                userId, data.events(), sourceText, input.byFile(), input.fileType(),
                Boolean.TRUE.equals(data.truncated()));

        log.info("[method=extract] userId={} byFile={} sourceTextLength={} candidateCount={} droppedFields={}",
                userId, input.byFile(), countChars(sourceText), processed.events().size(),
                processed.droppedFields());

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

    // ---------- 小工具 ----------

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
