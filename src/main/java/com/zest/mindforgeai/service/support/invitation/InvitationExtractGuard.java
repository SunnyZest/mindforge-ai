package com.zest.mindforgeai.service.support.invitation;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.pojo.dto.InvitationExtractDTO;
import com.zest.mindforgeai.service.support.guard.RedisUnavailableAlerter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Locale;
import java.util.Set;

/** 邀约抽取的入参校验与每用户每小时限流。 */
@Slf4j
@Component
public class InvitationExtractGuard {

    /** 限流 key 前缀：按用户计，不按 IP */
    private static final String PREFIX_QUOTA = "mf:invitation:extract:u:";

    /** 每用户每小时的识别次数，挡住脚本刷 AI 额度 */
    private static final int MAX_PER_HOUR = 20;

    /** 粘贴文本的字符上限，与 {@link InvitationExtractDTO#getText()} 的 @Size 保持一致 */
    private static final int MAX_TEXT_CHARS = 20_000;

    /** 文件字节上限，与前端一致 */
    private static final int MAX_FILE_BYTES = 10 * 1024 * 1024;

    private static final Set<String> ALLOWED_FILE_TYPES =
            Set.of("PDF", "DOCX", "TXT", "MD", "PNG", "JPG");

    private final StringRedisTemplate redis;
    private final RedisUnavailableAlerter redisAlerter;

    public InvitationExtractGuard(@Qualifier("guardStringRedisTemplate") StringRedisTemplate redis,
                                  RedisUnavailableAlerter redisAlerter) {
        this.redis = redis;
        this.redisAlerter = redisAlerter;
    }

    /**
     * 校验并归一化入参。
     * <p>
     * DTO 上已有 {@code @AssertTrue} 挡在入口，这里是防「绕过校验直接调 service」的兜底。
     */
    public NormalizedInput prepare(InvitationExtractDTO dto) {
        boolean byFile = "FILE".equalsIgnoreCase(dto.getSource());
        String fileType = byFile ? normalizeFileType(dto.getFileType()) : null;
        String text = byFile ? null : trimToNull(dto.getText());
        validateInput(byFile, fileType, text, dto.getContentBase64());
        return new NormalizedInput(byFile, fileType, text);
    }

    public record NormalizedInput(boolean byFile, String fileType, String text) {}

    /**
     * 每用户每小时的识别次数限制。
     * <p>
     * 计数在调 AI 之前 +1，失败也照样占额度 —— 额度防的是 AI 调用成本，不是成功次数。
     * Redis 不可用时放行（fail-open），限流组件故障不该升级成功能全挂。
     */
    public void consumeHourlyQuota(Long userId) {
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
            redisAlerter.alert("INVITATION_GUARD", e);
        }
    }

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
        // 不真解码：按 base64 长度估字节数（4 字符 → 3 字节），避免再复制一份 10MB 字节数组
        long estimatedBytes = (long) contentBase64.length() * 3 / 4;
        if (estimatedBytes > MAX_FILE_BYTES) {
            throw new BizException(ErrorCode.FILE_TOO_LARGE,
                    String.format("文件不能超过 %dMB", MAX_FILE_BYTES / 1024 / 1024));
        }
    }

    private String normalizeFileType(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        // 前端把 JPEG 统一成 JPG 再传，这里再兜一次
        return "JPEG".equals(value) ? "JPG" : value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}