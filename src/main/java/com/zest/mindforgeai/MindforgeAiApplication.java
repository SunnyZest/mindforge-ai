package com.zest.mindforgeai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 应用启动类。
 * <p>
 * {@code @EnableScheduling} 用于启用定时任务（见 {@code task} 包），
 * 覆盖 refresh token 清理、审计/告警归档、文档认领超时回收、
 * 回收站清理、文件物理清理与日程提醒等任务。
 */
@SpringBootApplication
@EnableScheduling
public class MindforgeAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(MindforgeAiApplication.class, args);
    }

}
