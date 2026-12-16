package io.lolance.marketmaker.http;

import java.net.http.HttpHeaders;

/** Status, body and headers of one response, with the body already read through a size limit. */
public record RawResponse(int status, String body, HttpHeaders headers) {

    public String header(String name) {
        return headers == null ? null : headers.firstValue(name).orElse(null);
    }
}
