package com.zest.mindforgeai.common.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 文件存储配置，对应 application.yml 的 mindforge.storage.*
 * <p>
 * 通过 {@code type} 切换存储后端，业务代码只依赖 {@code FileStorageService} 接口，
 * 换存储不需要改业务逻辑。
 *
 * @author crx
 * @since 2026-10-05
 */
@Data
@Component
@ConfigurationProperties(prefix = "mindforge.storage")
public class StorageProperties {

    /** 存储类型：OSS / MINIO / LOCAL */
    private String type = "OSS";

    /**
     * 已删除文件的<b>恢复窗口</b>（天）。
     * <p>
     * 用户删除文件时只做逻辑删除，OSS 对象<b>不立即删</b> ——
     * 超过这个天数后，后台清理任务才真正物理删除。
     * 这样误删还有救，存储最终也会释放。
     */
    private int retentionDays = 30;

    /** 清理任务的 cron，默认每天 03:20 */
    private String purgeCron = "0 20 3 * * ?";

    /**
     * 单用户存储配额（MB），对 LOCAL / OSS / MINIO 都生效；<= 0 表示不限。
     * <p>
     * 只靠「全局磁盘剩余空间」挡不住单个账号把盘写满 —— 攻击者可以持续上传，
     * 直到整个服务不可写。按用户汇总 {@code sys_file.file_size} 才是正确的边界。
     */
    private long perUserQuotaMb = 500;

    /**
     * 单用户文件记录数上限；<= 0 表示不限。
     * <p>
     * 秒传不会新增物理对象，但会新增一条 {@code sys_file} 记录 ——
     * 不限制的话，脚本可以用同一份内容无限刷记录，把表撑大。
     */
    private int perUserMaxFiles = 2000;

    private Oss oss = new Oss();

    private Local local = new Local();

    @Data
    public static class Local {

        /**
         * 本地磁盘存储物理根目录，默认 {@code ./data/files}。
         */
        private String baseDir = "./data/files";

        /**
         * 本地文件服务域名或基地址前缀，默认 {@code http://localhost:8080/api}。
         */
        private String domain = "http://localhost:8080/api";

        /**
         * 安全下载端点路径，默认 {@code /files/download}。
         */
        private String downloadPath = "/files/download";

        /**
         * 签名密钥（HMAC-SHA256），用于本地预签名 URL 防伪造与防篡改。
         */
        private String secretKey = "mindforge-local-storage-secret-key-salt";

        /**
         * 最小可用磁盘配额阈值（MB），低于该阈值时拒绝新文件写入以防磁盘被恶意写满，默认 100MB。
         */
        private long minFreeSpaceMb = 100;

        /**
         * 单文件最大上传限制（MB），默认 50MB。
         */
        private long maxFileSizeMb = 50;
    }

    @Data
    public static class Oss {

        /**
         * 访问域名，如 {@code oss-cn-hangzhou.aliyuncs.com}。
         * <p>
         * ⚠️ 必须用<b>公网</b> endpoint，不要用 {@code -internal} 结尾的内网地址 ——
         * 内网地址只有同地域 ECS 能访问，本机连不上，预签名 URL 也会失效。
         */
        private String endpoint;

        /** 桶名 */
        private String bucket;

        /** RAM 子账号的 AccessKey ID */
        private String accessKeyId;

        /** RAM 子账号的 AccessKey Secret */
        private String accessKeySecret;
    }
}
