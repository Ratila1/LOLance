package io.lolance.exchange.application.auth;

import io.lolance.exchange.api.dto.AuthDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.OutboxMessage;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.mail.MailService;
import io.lolance.exchange.infrastructure.persistence.CredentialsRepository;
import io.lolance.exchange.infrastructure.persistence.EmailVerificationTokenRepository;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.security.JwtService;
import org.slf4j.MDC;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;

@Service
public class AuthService {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PlayerRepository playerRepository;
    private final CredentialsRepository credentialsRepository;
    private final EmailVerificationTokenRepository tokenRepository;
    private final ExchangeCoreService exchangeCoreService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final MailService mailService;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final long initialBalanceMinor;

    public AuthService(PlayerRepository playerRepository,
                       CredentialsRepository credentialsRepository,
                       EmailVerificationTokenRepository tokenRepository,
                       ExchangeCoreService exchangeCoreService,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       MailService mailService,
                       OutboxRepository outboxRepository,
                       ObjectMapper objectMapper,
                       @Value("${exchange.bootstrap.initial-balance-minor:1000000}") long initialBalanceMinor) {
        this.playerRepository = playerRepository;
        this.credentialsRepository = credentialsRepository;
        this.tokenRepository = tokenRepository;
        this.exchangeCoreService = exchangeCoreService;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.mailService = mailService;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.initialBalanceMinor = initialBalanceMinor;
    }

    @Transactional
    public AuthDtos.RegisterResponse register(AuthDtos.RegisterRequest request) {
        String email = normalizeEmail(request.email());
        credentialsRepository.findByEmail(email).ifPresent(existing -> {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_ALREADY_EXISTS", "Email is already registered");
        });

        Instant now = Instant.now();
        UUID playerId = UUID.randomUUID();
        Player player = new Player(
                playerId,
                request.displayName().trim(),
                PlayerKind.HUMAN,
                PlayerStatus.ACTIVE,
                null,
                null,
                now,
                now
        );
        playerRepository.insert(player);
        credentialsRepository.insert(playerId, email, passwordEncoder.encode(request.password()), now);
        exchangeCoreService.createAccount(playerId, initialBalanceMinor);

        String token = generateToken();
        tokenRepository.insert(token, playerId, now.plus(24, ChronoUnit.HOURS), now);
        mailService.sendEmailConfirmation(email, token);

        return new AuthDtos.RegisterResponse(
                "Registration successful. Confirm your email using the link sent by mail.",
                new AuthDtos.PlayerResponse(playerId.toString(), email, player.displayName(), false)
        );
    }

    @Transactional
    public AuthDtos.AuthResponse confirmEmail(String token) {
        Instant now = Instant.now();
        EmailVerificationTokenRepository.TokenRecord tokenRecord = tokenRepository.findValid(token, now)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "Token is invalid or expired"));

        tokenRepository.markUsed(token, now);
        credentialsRepository.markEmailVerified(tokenRecord.playerId(), now);

        Player player = playerRepository.findById(tokenRecord.playerId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
        CredentialsRepository.CredentialsRecord creds = credentialsRepository.findByPlayerId(player.id())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Credentials not found"));

        String jwt = jwtService.generate(player.id(), creds.email(), player.kind().name());
        return new AuthDtos.AuthResponse(jwt, "Bearer", jwtService.ttlSeconds(),
                new AuthDtos.PlayerResponse(player.id().toString(), creds.email(), player.displayName(), true));
    }

    @Transactional
    public void resendVerification(String email) {
        String normalized = normalizeEmail(email);
        CredentialsRepository.CredentialsRecord creds = credentialsRepository.findByEmail(normalized)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
        if (creds.emailVerified()) {
            return; // уже подтверждён — не раскрываем состояние повторно
        }
        Instant now = Instant.now();
        String token = generateToken();
        tokenRepository.insert(token, creds.playerId(), now.plus(24, ChronoUnit.HOURS), now);
        Player player = playerRepository.findById(creds.playerId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
        mailService.sendEmailConfirmation(normalized, token);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthDtos.AuthResponse login(AuthDtos.LoginRequest request) {
        String email = normalizeEmail(request.email());
        CredentialsRepository.CredentialsRecord creds = credentialsRepository.findByEmail(email)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password"));

        if (!passwordEncoder.matches(request.password(), creds.passwordHash())) {
            credentialsRepository.incrementFailedLogin(creds.playerId());
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
        }
        if (!creds.emailVerified()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "EMAIL_NOT_CONFIRMED", "Email is not confirmed");
        }

        Player player = playerRepository.findById(creds.playerId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
        if (player.status() != PlayerStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "PLAYER_BLOCKED", "Player is blocked");
        }

        credentialsRepository.updateLastLogin(player.id(), Instant.now());
        String jwt = jwtService.generate(player.id(), creds.email(), player.kind().name());
        return new AuthDtos.AuthResponse(jwt, "Bearer", jwtService.ttlSeconds(),
                new AuthDtos.PlayerResponse(player.id().toString(), creds.email(), player.displayName(), true));
    }

    private String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
