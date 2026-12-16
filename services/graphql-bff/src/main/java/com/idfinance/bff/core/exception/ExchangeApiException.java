package com.idfinance.bff.core.exception;

import lombok.Getter;
import org.springframework.http.HttpHeaders;

import java.util.Map;

import static com.idfinance.bff.core.util.ApiExtensionBuilder.buildProblemDetails;

@Getter
public class ExchangeApiException extends RuntimeException {

    private final int status;
    private final String code;
    private final String title;
    private final String detail;
    private final String traceId;
    private final String type;
    private final String instance;
    private final Map<String, Object> extensions;

    public ExchangeApiException(int status, String code, String title, String detail,
                                String traceId, HttpHeaders headers) {
        this(status, code, title, detail, traceId, headers, null, null);
    }

    public ExchangeApiException(int status, String code, String title, String detail,
                                String traceId, HttpHeaders headers, String type, String instance) {
        super(detail != null && !detail.isBlank() ? detail : title);
        this.status = status;
        this.code = code;
        this.title = title;
        this.detail = detail;
        this.traceId = traceId;
        this.type = type;
        this.instance = instance;
        this.extensions = buildProblemDetails(
                type,
                title,
                status,
                detail,
                instance,
                code,
                traceId,
                headers
        );
    }
}
