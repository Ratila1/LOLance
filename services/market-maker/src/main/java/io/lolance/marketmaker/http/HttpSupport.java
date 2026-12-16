package io.lolance.marketmaker.http;

/** Shared URL helpers so both clients encode paths and trim base URLs the same way. */
public final class HttpSupport {

    private HttpSupport() {
    }

    public static String stripTrailingSlash(String url) {
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }

    /** Encodes one path segment; spaces become {@code %20}, never {@code +}. */
    public static String encodePath(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    public static String encodeQuery(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }
}
