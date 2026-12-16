package com.lolance.memeservice;

import com.lolance.memeservice.integration.hypenews.HypeNewsProperties;
import com.lolance.memeservice.integration.starter.StarterDbProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({HypeNewsProperties.class, StarterDbProperties.class})
public class MemeServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(MemeServiceApplication.class, args);
    }
}
