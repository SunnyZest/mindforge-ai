package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.common.properties.StorageProperties;
import com.zest.mindforgeai.mapper.SysFileMapper;
import com.zest.mindforgeai.pojo.entity.SysFile;
import com.zest.mindforgeai.pojo.vo.StoredFileVO;
import com.zest.mindforgeai.service.FileService;
import com.zest.mindforgeai.service.FileStorageService;
import com.zest.mindforgeai.common.util.HashUtils;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 文件服务实现
 *
 * @author crx
 * @since 2026-10-05
 */
@Slf4j
@Service
public class FileServiceImpl extends ServiceImpl<SysFileMapper, SysFile> implements FileService {

    /** 预签名下载 URL 有效期 */
    private static final Duration DOWNLOAD_TTL = Duration.ofHours(1);

    private static final DateTimeFormatter DATE_PATH = DateTimeFormatter.ofPattern("yyyy/MM");

    private final FileStorageService storageService;
    private final StorageProperties storageProperties;

    public FileServiceImpl(FileStorageService storageService, StorageProperties storageProperties) {
        this.storageService = storageService;
        this.storageProperties = storageProperties;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysFile upload(MultipartFile file, String bizType) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "上传文件不能为空");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            log.error("读取上传文件失败", e);
            throw new BizException(ErrorCode.SYSTEM_ERROR, "读取上传文件失败");
        }
        String originalName = StringUtils.hasText(file.getOriginalFilename())
                ? file.getOriginalFilename()
                : "unnamed";
        return uploadBytes(content, originalName, file.getContentType(), bizType);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysFile uploadBytes(byte[] content, String originalName, String contentType, String bizType) {
        if (content == null || content.length == 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "上传文件内容不能为空");
        }
        Long userId = SecurityUtils.getUserId();
        ensureUserFileCount(userId);
        String hash = HashUtils.sha256Hex(content);
        if (!StringUtils.hasText(originalName)) {
            originalName = "unnamed";
        }

        // 秒传：同一用户传过相同内容 → 复用已有对象，不再上传一遍。
        // 注意是「复用对象 + 新建记录」：不同业务（文档/简历）可能引用同一份内容，
        // 各自需要自己的 sys_file 记录。
        SysFile existing = getOne(new LambdaQueryWrapper<SysFile>()
                .eq(SysFile::getUserId, userId)
                .eq(SysFile::getContentHash, hash)
                .last("LIMIT 1"));

        // 文件已上传过，直接将当前文件信息返回
        if (existing != null) {
            log.info("秒传命中 userId={} hash={} 复用 objectKey={}",
                    userId, hash, existing.getObjectKey());
            return saveRecord(userId, originalName, existing.getObjectKey(),
                    existing.getBucketName(), existing.getStorageType(),
                    contentType, content.length, hash, bizType);
        }

        // 文件未上传 —— 真正要落盘前先看个人配额，避免单个账号把磁盘写满。
        // 秒传路径不占新物理空间，所以放在 existing 判断之后。
        ensureUserStorageQuota(userId, content.length);

        String objectKey = buildObjectKey(bizType, userId, originalName);
        StoredFileVO stored = storageService.upload(objectKey, content, contentType);

        log.info("文件上传成功 userId={} objectKey={} size={}", userId, objectKey, stored.getSize());

        return saveRecord(userId, originalName, stored.getObjectKey(), stored.getBucketName(),
                stored.getStorageType(), contentType, stored.getSize(), hash, bizType);
    }

    @Override
    public SysFile getOwned(Long fileId) {
        SysFile file = getById(fileId);
        if (file == null) {
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND, "文件不存在");
        }
        if (!file.getUserId().equals(SecurityUtils.getUserId())) {
            // ⚠️ 刻意抛「不存在」而不是「无权访问」：
            // 抛 403 等于告诉调用方「这个 id 存在，只是不归你」，
            // 相当于帮他确认了别人的数据范围。抛 404 什么都不泄漏。
            throw new BizException(ErrorCode.RESOURCE_NOT_FOUND, "文件不存在");
        }
        return file;
    }

    @Override
    public String downloadUrl(SysFile file) {
        return storageService.presignedUrl(file.getObjectKey(), DOWNLOAD_TTL);
    }

    @Override
    public void softDelete(SysFile file) {
        // 手动写 deleted + deleted_at。
        // MP 的 removeById 只会设 deleted，deleted_at 会一直是 NULL，
        // 那样清理任务就永远认为它「没到期」，对象永远清不掉。
        update(new LambdaUpdateWrapper<SysFile>()
                .eq(SysFile::getId, file.getId())
                .set(SysFile::getDeleted, 1)
                .set(SysFile::getDeletedAt, LocalDateTime.now()));
    }

    /* ---------- 内部工具 ---------- */

    /**
     * 个人文件记录数上限。
     * <p>
     * 秒传命中时不会新增物理对象，但每次仍会写一条 sys_file 记录；
     * 不限制的话，脚本可以用同一份内容把表刷大。
     */
    private void ensureUserFileCount(Long userId) {
        int maxFiles = storageProperties.getPerUserMaxFiles();
        if (maxFiles <= 0) {
            return;
        }
        Long count = baseMapper.countFilesByUserId(userId);
        long current = count == null ? 0L : count;
        if (current >= maxFiles) {
            log.warn("用户文件记录数已达上限 userId={} count={} max={}", userId, current, maxFiles);
            throw new BizException(ErrorCode.FILE_TOO_LARGE,
                    "个人文件数量已达上限，请删除不需要的文件后重试");
        }
    }

    /**
     * 个人存储配额。
     * <p>
     * 这是「检查后写入」，并发上传最多多放过一个文件；配额是防滥用边界，
     * 不是精确计费，没必要为它加分布式锁。真正的硬限制还有单文件 50MB 和磁盘水位。
     */
    private void ensureUserStorageQuota(Long userId, long incomingBytes) {
        long quotaMb = storageProperties.getPerUserQuotaMb();
        if (quotaMb <= 0) {
            return;
        }
        Long used = baseMapper.sumFileSizeByUserId(userId);
        long usedBytes = used == null ? 0L : used;
        long quotaBytes = quotaMb * 1024L * 1024L;
        if (usedBytes + incomingBytes > quotaBytes) {
            log.warn("用户存储配额不足 userId={} usedMB={} incomingMB={} quotaMB={}",
                    userId, usedBytes / (1024 * 1024), incomingBytes / (1024 * 1024), quotaMb);
            throw new BizException(ErrorCode.FILE_TOO_LARGE,
                    "个人存储空间不足，请删除不需要的文件后重试");
        }
    }

    /**
     * objectKey 命名规则：{@code {业务}/{userId}/{yyyy}/{MM}/{uuid}.{ext}}
     * <ul>
     *   <li><b>按 userId 隔离</b> —— 用户删号时能一把清理，也避免互相覆盖</li>
     *   <li><b>文件名用 UUID</b> —— 用户可能传同名文件，用原名会互相覆盖；
     *       原名存在 {@code sys_file.original_name} 里，不影响展示</li>
     *   <li><b>按年月分片</b> —— 控制台里好找，也方便将来配生命周期规则</li>
     * </ul>
     */
    private String buildObjectKey(String bizType, Long userId, String originalName) {
        String ext = "";
        int dot = originalName.lastIndexOf('.');
        if (dot > 0 && dot < originalName.length() - 1) {
            ext = originalName.substring(dot).toLowerCase();
        }
        String uuid = UUID.randomUUID().toString().replace("-", "");
        return String.format("%s/%d/%s/%s%s",
                bizType, userId, LocalDate.now().format(DATE_PATH), uuid, ext);
    }

    private SysFile saveRecord(Long userId, String originalName, String objectKey, String bucketName,
                               String storageType, String contentType, long size, String hash,
                               String bizType) {
        SysFile record = new SysFile()
                .setUserId(userId)
                .setOriginalName(originalName)
                .setObjectKey(objectKey)
                .setBucketName(bucketName)
                .setStorageType(storageType)
                .setContentType(contentType)
                .setFileSize(size)
                .setContentHash(hash)
                // ⚠️ 必须记业务类型：秒传会跨业务复用 objectKey（同一份字节先当简历
                //    再当头像是，这条记录的 objectKey 会指向 resumes/…），
                //    所以判断「这是不是头像」只能靠这一列，不能靠 key 的前缀。
                .setBizType(bizType);
        save(record);
        return record;
    }

    @Override
    public SysFile getByBiz(Long fileId, String bizType) {
        if (fileId == null || !StringUtils.hasText(bizType)) {
            return null;
        }
        SysFile file = getById(fileId);
        // 不存在 / 已逻辑删除 / 不是这个业务 —— 一律当「没有」
        if (file == null
                || Integer.valueOf(1).equals(file.getDeleted())
                || !bizType.equals(file.getBizType())) {
            return null;
        }
        return file;
    }
}
