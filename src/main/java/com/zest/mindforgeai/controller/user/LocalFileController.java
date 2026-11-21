package com.zest.mindforgeai.controller.user;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.service.impl.LocalFileStorageServiceImpl;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 本地文件存储下载控制器。
 * <p>
 * 仅在 {@code mindforge.storage.type=LOCAL} 时生效。
 * 通过 HMAC-SHA256 签名与有效时间戳保障文件公网下载安全，并支持 HTTP Range（206 Partial Content）大文件分片流式断点续传。
 *
 * @author crx
 * @since 2026-11-21
 */
@Slf4j
@Tag(name = "基础设施-本地存储")
@RestController
@RequestMapping("/files")
@ConditionalOnProperty(name = "mindforge.storage.type", havingValue = "LOCAL")
public class LocalFileController {

    private final LocalFileStorageServiceImpl localFileStorageService;

    public LocalFileController(LocalFileStorageServiceImpl localFileStorageService) {
        this.localFileStorageService = localFileStorageService;
    }

    /**
     * 本地存储安全流式下载（验证签名与时效性，支持 Range 头断点续传）。
     */
    @Operation(summary = "本地签名文件安全下载（支持 Range 206 断点续传）")
    @GetMapping("/download")
    public ResponseEntity<?> download(
            @RequestParam("key") String objectKey,
            @RequestParam("expires") long expires,
            @RequestParam("sign") String sign,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader) {
        if (!localFileStorageService.verifySignature(objectKey, expires, sign)) {
            throw new BizException(ErrorCode.FORBIDDEN, "下载链接无效或已过期");
        }
        Path filePath = localFileStorageService.resolveSafePath(objectKey);
        if (!Files.exists(filePath) || !Files.isRegularFile(filePath)) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND, "文件不存在或已被移除");
        }
        return buildFileResponse(filePath, rangeHeader);
    }

    public ResponseEntity<?> download(String objectKey, long expires, String sign) {
        return download(objectKey, expires, sign, null);
    }

    private ResponseEntity<?> buildFileResponse(Path filePath, String rangeHeader) {
        try {
            Resource resource = new UrlResource(filePath.toUri());
            long fileLength = Files.size(filePath);
            String contentType = Files.probeContentType(filePath);
            if (!StringUtils.hasText(contentType)) {
                contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE;
            }
            MediaType mediaType = MediaType.parseMediaType(contentType);
            Path fileName = filePath.getFileName();
            String fileNameStr = (fileName != null) ? fileName.toString() : "file";
            String disposition = "inline; filename=\"" + fileNameStr + "\"";

            if (StringUtils.hasText(rangeHeader) && rangeHeader.startsWith("bytes=")) {
                try {
                    List<HttpRange> ranges = HttpRange.parseRanges(rangeHeader);
                    if (!ranges.isEmpty()) {
                        HttpRange range = ranges.get(0);
                        ResourceRegion region = range.toResourceRegion(resource);
                        return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                                .contentType(mediaType)
                                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                                .body(region);
                    }
                } catch (IllegalArgumentException e) {
                    log.warn("无法满足的 Range 请求 header={} fileLength={}", rangeHeader, fileLength);
                    return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                            .header(HttpHeaders.CONTENT_RANGE, "bytes */" + fileLength)
                            .build();
                }
            }

            return ResponseEntity.ok()
                    .contentType(mediaType)
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .header(HttpHeaders.CONTENT_LENGTH, String.valueOf(fileLength))
                    .body(resource);
        } catch (MalformedURLException e) {
            log.error("本地文件 URL 格式错误 filePath={}", filePath, e);
            throw new BizException(ErrorCode.SYSTEM_ERROR, "读取本地文件资源失败");
        } catch (IOException e) {
            log.error("探测本地文件类型失败 filePath={}", filePath, e);
            throw new BizException(ErrorCode.SYSTEM_ERROR, "解析文件内容类型失败");
        }
    }
}
