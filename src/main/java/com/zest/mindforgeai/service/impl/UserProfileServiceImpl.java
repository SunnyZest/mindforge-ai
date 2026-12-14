package com.zest.mindforgeai.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.zest.mindforgeai.common.constant.AuditConstants;
import com.zest.mindforgeai.common.constant.ErrorCode;
import com.zest.mindforgeai.common.constant.UploadConstants;
import com.zest.mindforgeai.common.exception.BizException;
import com.zest.mindforgeai.mapper.UserMapper;
import com.zest.mindforgeai.pojo.dto.ChangePasswordDTO;
import com.zest.mindforgeai.pojo.dto.UserProfileUpdateDTO;
import com.zest.mindforgeai.pojo.entity.SysFile;
import com.zest.mindforgeai.pojo.entity.User;
import com.zest.mindforgeai.pojo.vo.UserProfileVO;
import com.zest.mindforgeai.service.AuditService;
import com.zest.mindforgeai.service.FileService;
import com.zest.mindforgeai.service.LoginAttemptService;
import com.zest.mindforgeai.service.RefreshTokenService;
import com.zest.mindforgeai.service.UserProfileService;
import com.zest.mindforgeai.security.util.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * 用户自己的资料服务实现
 *
 * @author crx
 * @since 2026-10-08
 */
@Slf4j
@Service
public class UserProfileServiceImpl extends ServiceImpl<UserMapper, User>
        implements UserProfileService {

    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;
    private final AuditService auditService;
    private final FileService fileService;
    private final LoginAttemptService loginAttemptService;
    private final com.zest.mindforgeai.service.UserAuthCacheService userAuthCacheService;

    public UserProfileServiceImpl(PasswordEncoder passwordEncoder,
                                  RefreshTokenService refreshTokenService,
                                  AuditService auditService,
                                  FileService fileService,
                                  LoginAttemptService loginAttemptService,
                                  com.zest.mindforgeai.service.UserAuthCacheService userAuthCacheService) {
        this.passwordEncoder = passwordEncoder;
        this.refreshTokenService = refreshTokenService;
        this.auditService = auditService;
        this.fileService = fileService;
        this.loginAttemptService = loginAttemptService;
        this.userAuthCacheService = userAuthCacheService;
    }

    @Override
    public UserProfileVO getProfile() {
        return UserProfileVO.of(requireCurrentUser());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserProfileVO updateProfile(UserProfileUpdateDTO dto) {
        User user = requireCurrentUser();
        Long userId = user.getId();

        // 什么都没传就没什么可改的，不必白打一次 UPDATE
        if (dto.getNickname() == null && dto.getAvatarUrl() == null && dto.getReminderEnabled() == null) {
            return UserProfileVO.of(user);
        }

        // MyBatis-Plus 默认策略：null 字段不进 UPDATE 语句 → 天然支持局部更新
        updateById(new User()
                .setId(userId)
                .setNickname(dto.getNickname())
                .setAvatarUrl(dto.getAvatarUrl())
                // Boolean 转 tinyint：库里是 1/0，别把 true/false 直接塞给 MyBatis
                .setReminderEnabled(dto.getReminderEnabled() == null
                        ? null : (dto.getReminderEnabled() ? 1 : 0))
                .setUpdatedAt(LocalDateTime.now()));

        log.info("用户修改自己的资料 userId={} 昵称={} 头像={} 提醒开关={}",
                userId, dto.getNickname() != null, dto.getAvatarUrl() != null, dto.getReminderEnabled());

        // 这个接口也允许改头像（传任意 URL）。旧头像如果还是本地上传的文件，同样得清掉，
        // 否则它顶着一个 deleted=0 的身份继续公开可读（见 discardReplacedAvatar 的说明）。
        // ⚠️ 值没变就不动 —— 否则「原样再提交一次」会把正在用的头像文件删掉，头像立刻 404。
        if (dto.getAvatarUrl() != null && !dto.getAvatarUrl().equals(user.getAvatarUrl())) {
            discardReplacedAvatar(user.getAvatarUrl(), null);
        }

        // 只记「改了哪几项」，不记具体值 —— 昵称可能包含个人信息，审计表不该变成个人资料副本
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("nicknameChanged", dto.getNickname() != null);
        detail.put("avatarChanged", dto.getAvatarUrl() != null);
        if (dto.getReminderEnabled() != null) {
            detail.put("reminderEnabled", dto.getReminderEnabled());
        }
        auditService.recordSuccess(AuditConstants.ACTION_USER_UPDATE_PROFILE,
                AuditConstants.RESOURCE_USER, String.valueOf(userId), detail);

        return UserProfileVO.of(getById(userId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserProfileVO uploadAvatar(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "请选择要上传的图片");
        }
        // 先按字节数拦一道 —— 让 10MB 的文件在进 OSS 之前就被挡掉
        if (file.getSize() > UploadConstants.MAX_AVATAR_BYTES) {
            throw new BizException(ErrorCode.FILE_TOO_LARGE,
                    "头像不能超过 " + (UploadConstants.MAX_AVATAR_BYTES / 1024 / 1024) + "MB");
        }
        String ext = UploadConstants.extensionOf(file.getOriginalFilename());
        if (!UploadConstants.AVATAR_EXT.contains(ext)) {
            // ⚠️ 只放图片。头像的读取接口是【公开】的（<img src> 带不上 Authorization），
            //    口子越小越好 —— 放 PDF 进去等于开了一个公开的文件分享通道。
            throw new BizException(ErrorCode.FILE_TYPE_UNSUPPORTED,
                    "头像只支持 " + String.join(" / ", new TreeSet<>(UploadConstants.AVATAR_EXT)));
        }

        Long userId = SecurityUtils.getUserId();
        // 先把旧头像记下来：下面这次 UPDATE 之后，库里的值就变成新的了
        User before = requireCurrentUser();

        // 扩展名是客户端说了算的，必须再校验真实内容：
        // 头像是公开读接口，不能让 .png 后缀夹带任意文件变成公开文件分享通道。
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "读取头像文件失败");
        }
        String detectedType = detectImageContentType(content);
        if (detectedType == null) {
            throw new BizException(ErrorCode.FILE_TYPE_UNSUPPORTED,
                    "头像内容不是有效图片（只接受 PNG / JPEG / GIF / WEBP）");
        }
        SysFile stored = fileService.uploadBytes(
                content, file.getOriginalFilename(), detectedType, FileService.BIZ_AVATAR);

        // ★ 存的是【后端路径】而不是 OSS 预签名 URL ——
        //   预签名会过期，存进库里过几天头像就全裂了；这里每次请求现签一个。
        String avatarUrl = UploadConstants.AVATAR_URL_PREFIX + stored.getId();
        updateById(new User()
                .setId(userId)
                .setAvatarUrl(avatarUrl)
                .setUpdatedAt(LocalDateTime.now()));

        // 换完才清旧的：万一上面失败，旧头像还在，用户的页面不会变成空白
        discardReplacedAvatar(before.getAvatarUrl(), stored.getId());

        log.info("用户上传头像 userId={} fileId={} size={}", userId, stored.getId(), stored.getFileSize());

        // 只记「传了多大、什么类型」，不记 URL —— 审计表不该变成文件清单
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("fileId", String.valueOf(stored.getId()));
        detail.put("fileSize", stored.getFileSize());
        detail.put("contentType", stored.getContentType());
        auditService.recordSuccess(AuditConstants.ACTION_USER_UPLOAD_AVATAR,
                AuditConstants.RESOURCE_USER, String.valueOf(userId), detail);

        return UserProfileVO.of(getById(userId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(ChangePasswordDTO dto) {
        changePassword(dto, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(ChangePasswordDTO dto, String clientIp) {
        User user = requireCurrentUser();
        Long userId = user.getId();

        // 检查是否处于锁定中（防旧密码暴力破解）
        loginAttemptService.checkPasswordChangeNotLocked(user.getUsername(), clientIp);

        // ① 校验原密码。
        //    只认 accessToken 就允许改密码的话，token 一旦泄漏（XSS / 日志 / 截图），
        //    攻击者拿到就能直接接管账号 —— 所以必须再验一次只有本人知道的东西。
        if (!passwordEncoder.matches(dto.getOldPassword(), user.getPasswordHash())) {
            // 记录失败尝试（按用户和 IP 累加计数，超限即锁）
            loginAttemptService.recordPasswordChangeFailure(user.getUsername(), clientIp);

            // 失败要留痕：拿着有效 token 却不知道原密码，是很可疑的信号
            auditService.recordFailure(AuditConstants.ACTION_USER_CHANGE_PASSWORD,
                    AuditConstants.RESOURCE_USER, String.valueOf(userId),
                    Map.of("reason", "原密码不正确"));
            throw new BizException(ErrorCode.PARAM_INVALID, "原密码不正确");
        }

        // ② 新旧不能相同 —— 否则「改了密码」是个假动作，
        //    用户以为旧密码已经失效，实际上还能登。
        if (passwordEncoder.matches(dto.getNewPassword(), user.getPasswordHash())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "新密码不能与原密码相同");
        }

        updateById(new User()
                .setId(userId)
                .setPasswordHash(passwordEncoder.encode(dto.getNewPassword()))
                .setUpdatedAt(LocalDateTime.now()));

        // ③ 撤销该用户全部 refresh token 并淘汰 Redis 鉴权缓存 —— 密码换了，之前发出去的所有会话都该失效。
        refreshTokenService.revokeAll(userId);
        userAuthCacheService.evict(userId);

        // ④ 成功重置修改密码失败计数
        loginAttemptService.recordPasswordChangeSuccess(user.getUsername(), clientIp);

        log.info("用户修改密码成功 userId={}", userId);
        auditService.recordSuccess(AuditConstants.ACTION_USER_CHANGE_PASSWORD,
                AuditConstants.RESOURCE_USER, String.valueOf(userId),
                Map.of("note", "已撤销该用户全部 refreshToken"));
    }

    /* ---------- 内部工具 ---------- */

    /**
     * 取当前登录用户。
     * <p>
     * 目标 id 一律来自 SecurityContext —— 所有「操作自己」的方法都走这里，
     * 从根上避免「入参传个 id 就改到别人」。
     */
    /** 只认真实图片头；不引入 ImageIO，避免大图解码的 CPU/内存开销。 */
    private static String detectImageContentType(byte[] b) {
        if (b.length >= 8
                && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && (b[4] & 0xFF) == 0x0D && (b[5] & 0xFF) == 0x0A
                && (b[6] & 0xFF) == 0x1A && (b[7] & 0xFF) == 0x0A) {
            return "image/png";
        }
        if (b.length >= 3
                && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 4 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') {
            return "image/gif";
        }
        if (b.length >= 12
                && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private User requireCurrentUser() {
        Long userId = SecurityUtils.getUserId();
        User user = getById(userId);
        if (user == null) {
            // 正常走不到：JwtAuthenticationFilter 已经确认过用户存在。
            // 只有「token 有效但账号刚被删掉」这个极窄的窗口会命中。
            throw new BizException(ErrorCode.USER_NOT_FOUND);
        }
        return user;
    }

    /**
     * 换头像后把<b>旧头像文件</b>标记为删除。
     *
     * <p><b>为什么必须清</b>：头像读取接口是公开的，{@code sys_file.id} 又可枚举。
     * 不清的话每换一次头像就多一条 {@code deleted=0} 的记录，而且旧的
     * {@code /api/app/avatars/{旧id}} <b>依然能被任何人读出来</b> ——
     * 换头像本来就是为了让别人别再看到旧图，旧 URL 还活着等于白换。
     *
     * <p><b>为什么只做逻辑删除</b>：和文档 / 简历的删除口径保持一致 ——
     * OSS 对象交给 {@code FilePurgeTask} 按保留期（默认 30 天）回收，误删还能救。
     *
     * <p>整个方法<b>幂等且不抛异常</b>：拿不到旧 fileId、旧记录已经删过、旧记录压根不是头像，
     * 都直接返回。清理失败不该让「换头像」这个动作失败。
     *
     * @param oldAvatarUrl 换之前 {@code user.avatar_url} 的值，可能为 null
     * @param newFileId    新头像的 fileId；传 null 表示调用方只想清掉旧的那个
     */
    private void discardReplacedAvatar(String oldAvatarUrl, Long newFileId) {
        // 没换过头像；或者存的是外部 URL（资料接口允许传任意地址，那种没有本地文件可清）
        if (oldAvatarUrl == null || !oldAvatarUrl.startsWith(UploadConstants.AVATAR_URL_PREFIX)) {
            return;
        }

        Long oldFileId;
        try {
            oldFileId = Long.valueOf(
                    oldAvatarUrl.substring(UploadConstants.AVATAR_URL_PREFIX.length()));
        } catch (NumberFormatException e) {
            // 脏数据：不是我们自己写进去的形状。宁可留下一个垃圾文件，也别凭猜删东西。
            log.warn("旧头像 URL 解析不出 fileId，跳过清理 avatarUrl={}", oldAvatarUrl);
            return;
        }

        if (oldFileId.equals(newFileId)) {
            return;
        }

        // getByBiz 已经把「不存在 / 已逻辑删除 / 不是 avatars」都归成 null ——
        // 于是重复调用天然是空操作，也顺带挡住了「拿别处的 fileId 冒充头像」
        SysFile old = fileService.getByBiz(oldFileId, FileService.BIZ_AVATAR);
        if (old == null) {
            return;
        }

        fileService.softDelete(old);
        log.info("旧头像已标记删除 oldFileId={} newFileId={}", oldFileId, newFileId);
    }
}
