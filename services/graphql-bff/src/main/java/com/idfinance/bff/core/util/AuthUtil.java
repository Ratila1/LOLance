package com.idfinance.bff.core.util;

import com.idfinance.bff.exchange.dto.auth.AuthContext;

public class AuthUtil {
    public static AuthContext safeAuth(AuthContext auth) {
        return auth != null ? auth : new AuthContext(null, null);
    }
}
