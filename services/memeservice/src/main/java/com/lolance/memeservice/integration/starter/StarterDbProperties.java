package com.lolance.memeservice.integration.starter;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "meme.starter-db")
public class StarterDbProperties {

    private boolean enabled = true;
    private String url;
    private String username;
    private String password;
}
