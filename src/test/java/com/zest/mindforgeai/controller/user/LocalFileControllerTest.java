package com.zest.mindforgeai.controller.user;

import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.service.impl.LocalFileStorageServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@DisplayName("本地文件存储下载控制器单元测试")
class LocalFileControllerTest {

    @TempDir
    Path tempDir;

    private LocalFileStorageServiceImpl storageService;
    private LocalFileController controller;

    @BeforeEach
    void setUp() {
        storageService = Mockito.mock(LocalFileStorageServiceImpl.class);
        controller = new LocalFileController(storageService);
    }

    @Test
    @DisplayName("签名无效或已过期时抛出 40301 FORBIDDEN")
    void downloadInvalidSignatureForbidden() {
        when(storageService.verifySignature(anyString(), anyLong(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> controller.download("test.pdf", 12345L, "invalid-sign"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getErrorCode()).contains(ErrorCode.FORBIDDEN);
                });
    }

    @Test
    @DisplayName("文件不存在时抛出 40402 RESOURCE_NOT_FOUND")
    void downloadFileNotFoundThrowsNotFound() {
        when(storageService.verifySignature(anyString(), anyLong(), anyString())).thenReturn(true);
        when(storageService.resolveSafePath("missing.pdf")).thenReturn(tempDir.resolve("missing.pdf"));

        assertThatThrownBy(() -> controller.download("missing.pdf", 12345L, "valid-sign"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getErrorCode()).contains(ErrorCode.RESOURCE_NOT_FOUND);
                });
    }

    @Test
    @DisplayName("签名有效且物理文件存在时正常流式输出 200 OK")
    void downloadSuccess() throws IOException {
        Path existingFile = tempDir.resolve("sample.txt");
        Files.writeString(existingFile, "hello local storage", StandardCharsets.UTF_8);

        when(storageService.verifySignature("sample.txt", 12345L, "valid-sign")).thenReturn(true);
        when(storageService.resolveSafePath("sample.txt")).thenReturn(existingFile);

        ResponseEntity<?> response = controller.download("sample.txt", 12345L, "valid-sign");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody()).isInstanceOf(Resource.class);
        assertThat(((Resource) response.getBody()).exists()).isTrue();
        assertThat(response.getHeaders().getContentDisposition().toString()).contains("sample.txt");
    }

    @Test
    @DisplayName("携带 HTTP Range 请求头时返回 206 Partial Content 分片流式响应")
    void downloadWithRangeHeaderReturns206() throws IOException {
        Path existingFile = tempDir.resolve("video.mp4");
        Files.writeString(existingFile, "0123456789abcdefghij", StandardCharsets.UTF_8);

        when(storageService.verifySignature("video.mp4", 12345L, "valid-sign")).thenReturn(true);
        when(storageService.resolveSafePath("video.mp4")).thenReturn(existingFile);

        ResponseEntity<?> response = controller.download("video.mp4", 12345L, "valid-sign", "bytes=0-4");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.PARTIAL_CONTENT);
        assertThat(response.getHeaders().get(HttpHeaders.ACCEPT_RANGES)).contains("bytes");
        assertThat(response.getBody()).isInstanceOf(org.springframework.core.io.support.ResourceRegion.class);
    }
}
