package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.StorageProperties;
import com.zest.mindforgeai.pojo.vo.StoredFileVO;
import com.zest.mindforgeai.service.FileStorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

/**
 * 本地物理磁盘文件存储实现。
 * <p>
 * 适用于纯单机无 MinIO/OSS 云端依赖的轻量级开发与私有化部署环境。
 * 提供本地路径沙箱安全校验、防目录穿越保护与基于 HMAC-SHA256 的临时下载直链签名。
 *
 * @author crx
 * @since 2026-11-21
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "mindforge.storage.type", havingValue = "LOCAL")
public class LocalFileStorageServiceImpl implements FileStorageService {

    private static final Duration DEFAULT_TTL = Duration.ofHours(1);
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final StorageProperties props;

    public LocalFileStorageServiceImpl(StorageProperties props) {
        this.props = props;
    }

    @Override
    public StoredFileVO upload(String objectKey, byte[] content, String contentType) {
        if (content == null) {
            content = new byte[0];
        }
        long maxBytes = props.getLocal().getMaxFileSizeMb() * 1024 * 1024;
        if (maxBytes > 0 && content.length > maxBytes) {
            log.warn("上传文件超过单文件上限 contentSize={} maxAllowed={}MB objectKey={}",
                    content.length, props.getLocal().getMaxFileSizeMb(), objectKey);
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "上传文件体积超过单文件最大限制 (" + props.getLocal().getMaxFileSizeMb() + "MB)");
        }

        Path targetPath = resolveSafePath(objectKey);
        try {
            if (targetPath.getParent() != null) {
                Files.createDirectories(targetPath.getParent());
            }
            java.io.File diskFile = targetPath.getParent() != null
                    ? targetPath.getParent().toFile()
                    : targetPath.toFile();
            long usableSpace = diskFile.getUsableSpace();
            long minFreeBytes = props.getLocal().getMinFreeSpaceMb() * 1024 * 1024;
            if (usableSpace > 0 && (usableSpace - content.length) < minFreeBytes) {
                log.error("本地磁盘可用配额不足 usableSpace={}MB minFreeRequired={}MB objectKey={}",
                        usableSpace / (1024 * 1024), props.getLocal().getMinFreeSpaceMb(), objectKey);
                throw new BizException(ErrorCode.SYSTEM_ERROR, "服务器磁盘存储空间不足，已触发安全配额防护");
            }

            Files.write(targetPath, content, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (BizException e) {
            throw e;
        } catch (IOException e) {
            log.error("本地磁盘写入文件失败 objectKey={}", objectKey, e);
            throw new BizException(ErrorCode.SYSTEM_ERROR, "本地文件存储失败，请稍后重试");
        }

        StoredFileVO vo = new StoredFileVO();
        vo.setObjectKey(objectKey);
        vo.setBucketName("local");
        vo.setStorageType(props.getType());
        vo.setSize(content.length);
        return vo;
    }

    @Override
    public String presignedUrl(String objectKey, Duration ttl) {
        long expiresAt = System.currentTimeMillis() + (ttl == null ? DEFAULT_TTL : ttl).toMillis();
        String signature = generateSignature(objectKey, expiresAt);
        String domain = trimTrailingSlash(props.getLocal().getDomain());
        String downloadPath = ensureLeadingSlash(props.getLocal().getDownloadPath());
        String encodedKey = URLEncoder.encode(objectKey, StandardCharsets.UTF_8);
        return String.format("%s%s?key=%s&expires=%d&sign=%s", domain, downloadPath, encodedKey, expiresAt, signature);
    }

    @Override
    public void delete(String objectKey) {
        try {
            Path targetPath = resolveSafePath(objectKey);
            Files.deleteIfExists(targetPath);
        } catch (Exception e) {
            log.warn("删除本地磁盘文件失败 objectKey={}", objectKey, e);
        }
    }

    /**
     * 解析并校验安全的本地绝对路径（严密防目录穿越攻击）。
     *
     * @param objectKey 目标文件 key
     * @return 经过沙箱约束的合法物理绝对路径
     */
    public Path resolveSafePath(String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "文件标识不能为空");
        }
        Path basePath = Paths.get(props.getLocal().getBaseDir()).toAbsolutePath().normalize();
        String sanitizedKey = objectKey.replace('\\', '/').replaceAll("^/+", "");
        Path targetPath = basePath.resolve(sanitizedKey).normalize();
        if (!targetPath.startsWith(basePath)) {
            log.warn("检测到非法目录穿越访问尝试 objectKey={}", objectKey);
            throw new BizException(ErrorCode.PARAM_INVALID, "非法文件存储路径");
        }
        return targetPath;
    }

    /**
     * 生成带有时效与防伪校验的 HMAC-SHA256 签名。
     */
    public String generateSignature(String objectKey, long expiresAt) {
        String payload = objectKey + ":" + expiresAt;
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            byte[] secretBytes = props.getLocal().getSecretKey().getBytes(StandardCharsets.UTF_8);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALGORITHM));
            byte[] hash = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            log.error("生成本地文件签名失败 objectKey={}", objectKey, e);
            throw new BizException(ErrorCode.SYSTEM_ERROR, "生成下载签名失败");
        }
    }

    /**
     * 校验下载签名与时效性。
     */
    public boolean verifySignature(String objectKey, long expiresAt, String sign) {
        if (!StringUtils.hasText(objectKey) || !StringUtils.hasText(sign) || expiresAt <= 0) {
            return false;
        }
        if (System.currentTimeMillis() > expiresAt) {
            return false;
        }
        String expectedSignature = generateSignature(objectKey, expiresAt);
        return MessageDigest.isEqual(
                expectedSignature.getBytes(StandardCharsets.UTF_8),
                sign.getBytes(StandardCharsets.UTF_8)
        );
    }

    private String trimTrailingSlash(String str) {
        if (!StringUtils.hasText(str)) {
            return "";
        }
        return str.endsWith("/") ? str.substring(0, str.length() - 1) : str;
    }

    private String ensureLeadingSlash(String str) {
        if (!StringUtils.hasText(str)) {
            return "/";
        }
        return str.startsWith("/") ? str : "/" + str;
    }
}
