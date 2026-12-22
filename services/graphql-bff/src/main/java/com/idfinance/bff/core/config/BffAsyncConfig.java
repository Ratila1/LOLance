package com.idfinance.bff.core.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration
public class BffAsyncConfig {

    @Bean(name = "bffTaskExecutor", destroyMethod = "close")
    public ExecutorService bffTaskExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
