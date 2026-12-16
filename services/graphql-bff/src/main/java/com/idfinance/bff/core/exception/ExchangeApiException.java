package com.idfinance.bff.core.exception;

import lombok.Getter;
import org.springframework.http.HttpHeaders;

import java.util.Map;

import static com.idfinance.bff.core.util.ApiExtensionBuilder.buildExtensions;

@Getter
public class ExchangeApiException extends RuntimeException {

    private final int status;
    private final String code;
    private final String detail;
    private final String traceId;
    private final Map<String, Object> extensions;

    public ExchangeApiException(int status, String code, String title, String detail,
                                String traceId, HttpHeaders headers) {
        super(detail != null && !detail.isBlank() ? detail : title);
        this.status = status;
        this.code = code;
        this.detail = detail;
        this.traceId = traceId;
        this.extensions = buildExtensions(status, code, traceId, headers);
    }
}