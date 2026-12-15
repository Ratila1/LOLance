package io.lolance.hypenews.config;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

import java.security.MessageDigest;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.security.config.Customizer.withDefaults;
import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

@Configuration(proxyBeanMethods = false)
public class NewsSecurityConfiguration {
    @Bean
    @Order(1)
    SecurityFilterChain newsAdminSecurityFilterChain(
            HttpSecurity http, @Value("${ADMIN_TOKEN:}") String adminToken) throws Exception {
        byte[] expectedToken = adminToken.getBytes(UTF_8);
        boolean tokenConfigured = !adminToken.isBlank();
        return http
                .securityMatcher(new OrRequestMatcher(
                        pathPattern(HttpMethod.POST, "/admin/config"),
                        pathPattern(HttpMethod.POST, "/admin/news")))
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().access((authentication, context) -> {
                    String token = context.getRequest().getHeader("X-Admin-Token");
                    return new AuthorizationDecision(tokenConfigured && token != null
                            && MessageDigest.isEqual(expectedToken, token.getBytes(UTF_8)));
                }))
                .build();
    }

    @Bean
    SecurityFilterChain newsSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(authorize -> authorize
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/news", "/actuator/health", "/actuator/health/**").permitAll()
                        .anyRequest().authenticated())
                .formLogin(withDefaults())
                .httpBasic(withDefaults())
                .build();
    }
}
