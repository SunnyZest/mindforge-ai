package com.zest.mindforgeai.config;

import com.zest.mindforgeai.common.properties.PerfMetricsProperties;
import com.zest.mindforgeai.common.web.PerfHttpInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 注册性能耗时拦截器；只挂在配置的关键用户端路径上。 */
@Configuration
public class WebMetricsConfig implements WebMvcConfigurer {

    private final PerfHttpInterceptor perfHttpInterceptor;
    private final PerfMetricsProperties properties;

    public WebMetricsConfig(PerfHttpInterceptor perfHttpInterceptor,
                            PerfMetricsProperties properties) {
        this.perfHttpInterceptor = perfHttpInterceptor;
        this.properties = properties;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if (!properties.isEnabled() || properties.getHttpPatterns().isEmpty()) {
            return;
        }
        registry.addInterceptor(perfHttpInterceptor)
                .addPathPatterns(properties.getHttpPatterns());
    }
}