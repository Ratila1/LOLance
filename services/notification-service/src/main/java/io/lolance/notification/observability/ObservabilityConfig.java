package io.lolance.notification.observability;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ObservabilityConfig {

    @Bean
    public FilterRegistrationBean<MdcFilter> mdcFilter() {
        var registration = new FilterRegistrationBean<MdcFilter>();
        registration.setFilter(new MdcFilter());
        registration.addUrlPatterns("/*");
        registration.setOrder(1);
        return registration;
    }

    @Bean
    public LogMasker logMasker() {
        return new LogMasker();
    }
}