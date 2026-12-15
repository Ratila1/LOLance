package com.idfinance.bff.core.util;

import org.springframework.http.HttpHeaders;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ApiExtensionBuilder {

    private ApiExtensionBuilder() {
    }

    public static Map<String, Object> buildExtensions(
            int status,
            String code,
            String traceId,
            HttpHeaders headers
    ) {
        var map = new LinkedHashMap<String, Object>();
        map.put("httpStatus", status);
        if (code != null) {
            map.put("code", code);
        }
        if (traceId != null) {
            map.put("traceId", traceId);
        }
        if (headers != null && status == 429) {
            if (headers.get("Retry-After") != null) {
                map.put("retryAfter", headers.get("Retry-After"));
            }
            if (headers.get("X-RateLimit-Limit") != null) {
                map.put("rateLimitLimit", headers.get("X-RateLimit-Limit"));
            }
            if (headers.get("X-RateLimit-Remaining") != null) {
                map.put("rateLimitRemaining", headers.get("X-RateLimit-Remaining"));
            }
        }
        return Map.copyOf(map);
    }
}