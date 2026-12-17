package com.idfinance.bff.core.util;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ApiExtensionBuilder {

    public static final String DEFAULT_PROBLEM_TYPE = "about:blank";

    private ApiExtensionBuilder() {
    }

    public static Map<String, Object> buildProblemDetails(
            String type,
            String title,
            int status,
            String detail,
            String instance,
            String code,
            String traceId,
            HttpHeaders headers
    ) {
        var map = new LinkedHashMap<String, Object>();
        map.put("type", type != null && !type.isBlank() ? type : DEFAULT_PROBLEM_TYPE);
        map.put("title", title != null && !title.isBlank() ? title : defaultTitle(status));
        map.put("status", status);
        if (detail != null) {
            map.put("detail", detail);
        }
        if (instance != null) {
            map.put("instance", instance);
        }
        if (code != null) {
            map.put("code", code);
        }
        if (traceId != null) {
            map.put("traceId", traceId);
        }
        map.put("httpStatus", status);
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

    private static String defaultTitle(int status) {
        HttpStatus resolved = HttpStatus.resolve(status);
        return resolved != null ? resolved.getReasonPhrase() : "HTTP " + status;
    }
}
