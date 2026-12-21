package com.idfinance.bff.core.util;

import com.idfinance.bff.exchange.dto.auth.AuthContext;

/**
 * Resolves downstream service credentials from GraphQL request context.
 */
public final class AuthContextHelper {

    private AuthContextHelper() {
    }

    public static String resolveInternalToken(
            String headerInternalToken,
            AuthContext auth,
            String configuredInternalToken
    ) {
        if (headerInternalToken != null && !headerInternalToken.isBlank()) {
            return headerInternalToken;
        }
        if (hasUserAuth(auth) && configuredInternalToken != null && !configuredInternalToken.isBlank()) {
            return configuredInternalToken;
        }
        return headerInternalToken;
    }

    public static boolean hasUserAuth(AuthContext auth) {
        if (auth == null) {
            return false;
        }
        return auth.normalizedBearer() != null
                || (auth.apiKey() != null && !auth.apiKey().isBlank());
    }
}
