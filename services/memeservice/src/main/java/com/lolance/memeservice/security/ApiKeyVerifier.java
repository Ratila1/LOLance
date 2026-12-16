package com.lolance.memeservice.security;

import java.util.Optional;

public interface ApiKeyVerifier {

    Optional<PlayerPrincipal> verify(String apiKey);
}
