package io.lolance.exchange.infrastructure.tracing;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class TraceMdcWebConfig implements WebMvcConfigurer {

    private final TraceMdcInterceptor traceMdcInterceptor;

    public TraceMdcWebConfig(TraceMdcInterceptor traceMdcInterceptor) {
        this.traceMdcInterceptor = traceMdcInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(traceMdcInterceptor);
    }
}