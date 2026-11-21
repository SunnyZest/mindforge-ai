package com.zest.mindforgeai.service.impl;

import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.StorageProperties;
import com.zest.mindforgeai.pojo.vo.StoredFileVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("本地磁盘文件存储实现测试")
class LocalFileStorageServiceImplTest {

    @TempDir
    Path tempDir;

    private StorageProperties props;
    private LocalFileStorageServiceImpl storageService;

    @BeforeEach
    void setUp() {
        props = new StorageProperties();
        props.setType("LOCAL");
        props.getLocal().setBaseDir(tempDir.toString());
        props.getLocal().setDomain("http://localhost:8080/api");
        props.getLocal().setDownloadPath("/files/download");
        props.getLocal().setSecretKey("test-secret-salt-12345");
        storageService = new LocalFileStorageServiceImpl(props);
    }

    @Test
    @DisplayName("上传文件成功：物理写入正确且元数据对齐")
    void uploadSuccess() throws IOException {
        String objectKey = "resumes/2026/test-resume.pdf";
        byte[] content = "test pdf binary content".getBytes(StandardCharsets.UTF_8);

        StoredFileVO vo = storageService.upload(objectKey, content, "application/pdf");

        assertThat(vo).isNotNull();
        assertThat(vo.getObjectKey()).isEqualTo(objectKey);
        assertThat(vo.getBucketName()).isEqualTo("local");
        assertThat(vo.getStorageType()).isEqualTo("LOCAL");
        assertThat(vo.getSize()).isEqualTo(content.length);

        Path savedFile = tempDir.resolve("resumes/2026/test-resume.pdf");
        assertThat(Files.exists(savedFile)).isTrue();
        assertThat(Files.readAllBytes(savedFile)).isEqualTo(content);
    }

    @Test
    @DisplayName("防目录穿越拦截：尝试遍历上级目录抛出业务异常")
    void preventDirectoryTraversal() {
        assertThatThrownBy(() -> storageService.resolveSafePath("../../etc/passwd"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("非法文件存储路径");

        assertThatThrownBy(() -> storageService.resolveSafePath("..\\..\\windows\\system.ini"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("非法文件存储路径");
    }

    @Test
    @DisplayName("预签名直链生成与签名校验：正常有效链路校验通过")
    void presignedUrlAndSignatureValid() {
        String objectKey = "avatars/u1001.png";
        String presignedUrl = storageService.presignedUrl(objectKey, Duration.ofMinutes(10));

        assertThat(presignedUrl).contains("http://localhost:8080/api/files/download");
        assertThat(presignedUrl).contains("key=avatars%2Fu1001.png");
        assertThat(presignedUrl).contains("expires=");
        assertThat(presignedUrl).contains("sign=");

        long futureExpires = System.currentTimeMillis() + 60000;
        String validSign = storageService.generateSignature(objectKey, futureExpires);
        boolean isValid = storageService.verifySignature(objectKey, futureExpires, validSign);
        assertThat(isValid).isTrue();
    }

    @Test
    @DisplayName("过期签名或被篡改签名拒绝访问")
    void signatureExpiredOrTamperedRejected() {
        String objectKey = "documents/contract.pdf";
        long pastExpires = System.currentTimeMillis() - 1000;
        String sign = storageService.generateSignature(objectKey, pastExpires);

        // 已过期应返回 false
        assertThat(storageService.verifySignature(objectKey, pastExpires, sign)).isFalse();

        long futureExpires = System.currentTimeMillis() + 60000;
        // 篡改签名应返回 false
        assertThat(storageService.verifySignature(objectKey, futureExpires, "fake-invalid-signature")).isFalse();
    }

    @Test
    @DisplayName("物理删除文件成功")
    void deleteFileSuccess() throws IOException {
        String objectKey = "temp/to-delete.txt";
        byte[] content = "delete me".getBytes(StandardCharsets.UTF_8);
        storageService.upload(objectKey, content, "text/plain");

        Path savedFile = tempDir.resolve("temp/to-delete.txt");
        assertThat(Files.exists(savedFile)).isTrue();

        storageService.delete(objectKey);
        assertThat(Files.exists(savedFile)).isFalse();
    }

    @Test
    @DisplayName("上传超过单文件限额时抛出业务异常")
    void uploadExceedsMaxFileSizeThrows() {
        props.getLocal().setMaxFileSizeMb(1);
        byte[] largeContent = new byte[2 * 1024 * 1024];

        assertThatThrownBy(() -> storageService.upload("large.zip", largeContent, "application/zip"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("超过单文件最大限制");
    }
}
