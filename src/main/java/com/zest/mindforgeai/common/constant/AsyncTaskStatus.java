package com.zest.mindforgeai.common.constant;

/**
 * 异步长任务状态常量。
 *
 * @author crx
 * @since 2026-11-20
 */
public final class AsyncTaskStatus {

    private AsyncTaskStatus() {
    }

    /** 待处理排队中 */
    public static final String PENDING = "PENDING";

    /** 执行处理中 */
    public static final String RUNNING = "RUNNING";

    /** 执行成功 */
    public static final String SUCCESS = "SUCCESS";

    /** 执行失败 */
    public static final String FAILED = "FAILED";
}
