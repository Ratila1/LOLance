package com.idfinance.bff.core.util;

import com.idfinance.bff.exchange.dto.auth.AuthContext;

/**
 * Helpers for inspecting the request authentication context without modifying
 * or substituting credentials. Credentials are forwarded downstream as-is.
 */
public final class AuthContextHelper {

    private AuthContextHelper() {
    }

    public static boolean hasUserAuth(AuthContext auth) {
        if (auth == null) {
            return false;
        }
        return auth.normalizedBearer() != null
                || (auth.apiKey() != null && !auth.apiKey().isBlank());
    }
}
