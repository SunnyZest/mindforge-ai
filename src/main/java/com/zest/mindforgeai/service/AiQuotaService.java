package com.zest.mindforgeai.service;

import com.zest.mindforgeai.pojo.vo.AiQuotaVO;

import java.util.List;

/**
 * 用户级 AI 调用配额闸门。
 * <p>
 * 目的只有一个：<b>让单个账号不能无限烧模型成本</b>。
 * 计费口径是「发起调用」，不是「调用成功」。
 *
 * @author crx
 * @since 2026-12-05
 */
public interface AiQuotaService {

    /**
     * 扣一次配额；超限抛 {@code BizException(TOO_MANY_REQUESTS)}。
     * <p>
     * ⚠️ 必须在<b>真正发起模型调用之前</b>调用。放在调用之后等于没做闸门。
     * <p>
     * Redis 不可用时放行（fail-open）：限流组件故障不该升级成「AI 功能全挂」，
     * 与现有邀约识别 / 登录失败计数的取舍保持一致。
     *
     * @param scene  场景，见 {@link com.zest.mindforgeai.common.constant.AiQuotaScene}
     * @param userId 当前用户
     */
    void consume(String scene, Long userId);

    /**
     * 查询当前用户今日各场景的配额使用情况。
     * <p>
     * 只读，不扣额度。Redis 不可用时返回空列表（前端不展示额度条即可），
     * 而不是让首页跟着报错。
     */
    List<AiQuotaVO> currentUsage(Long userId);
}
