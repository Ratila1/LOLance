package io.lolance.exchange.infrastructure.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class CorsConfigTest {

    @Test
    void allowsLocalhostAndCloudflareTunnelOrigins() {
        CorsConfig corsConfig = new CorsConfig();
        ReflectionTestUtils.setField(corsConfig, "allowedOrigins", new String[]{
                "http://localhost:5173",
                "http://localhost:3000",
                "https://*.trycloudflare.com"
        });
        ReflectionTestUtils.setField(corsConfig, "allowedMethods", new String[]{"GET", "POST", "OPTIONS"});
        ReflectionTestUtils.setField(corsConfig, "allowedHeaders", new String[]{"Authorization", "Content-Type"});
        ReflectionTestUtils.setField(corsConfig, "exposedHeaders", new String[]{"Retry-After"});
        ReflectionTestUtils.setField(corsConfig, "allowCredentials", false);
        ReflectionTestUtils.setField(corsConfig, "maxAge", 3600L);

        CorsConfigurationSource source = corsConfig.corsConfigurationSource();
        CorsConfiguration config = source.getCorsConfiguration(new MockHttpServletRequest("POST", "/api/auth/register"));

        assertNotNull(config);
        assertEquals("https://demo-app.trycloudflare.com", config.checkOrigin("https://demo-app.trycloudflare.com"));
        assertEquals("http://localhost:5173", config.checkOrigin("http://localhost:5173"));
        assertNull(config.checkOrigin("https://evil.example.com"));
    }
}
