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
import io.lolance.exchange.infrastructure.tracing.TraceContextPropagator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static io.lolance.exchange.infrastructure.security.ApiKeyAuthenticationFilter.sha256Hex;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String TOPIC_PLAYERS = "players";
    static final String REGISTER_MESSAGE =
            "Registration successful. Confirm your email using the link sent by mail.";
    // Valid BCrypt hash (of "password") used only to spend the same time as a real
    // password check when the email is unknown, killing the timing enumeration oracle.
    static final String DUMMY_PASSWORD_HASH =
            "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

    private final PlayerRepository playerRepository;
    private final CredentialsRepository credentialsRepository;
    private final EmailVerificationTokenRepository tokenRepository;
    private final ExchangeCoreService exchangeCoreService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final MailService mailService;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final TraceContextPropagator traceContextPropagator;
    private final long initialBalanceMinor;
    private final int maxFailedLoginAttempts;
    private final Duration lockoutDuration;

    public AuthService(PlayerRepository playerRepository,
                       CredentialsRepository credentialsRepository,
                       EmailVerificationTokenRepository tokenRepository,
                       ExchangeCoreService exchangeCoreService,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       MailService mailService,
OutboxRepository outboxRepository,
                        ObjectMapper objectMapper,
                        TraceContextPropagator traceContextPropagator,
                        @Value("${exchange.bootstrap.initial-balance-minor:1000000}") long initialBalanceMinor,
                       @Value("${exchange.security.login.max-failed-attempts:5}") int maxFailedLoginAttempts,
                       @Value("${exchange.security.login.lockout-minutes:15}") long lockoutMinutes) {
        this.playerRepository = playerRepository;
        this.credentialsRepository = credentialsRepository;
        this.tokenRepository = tokenRepository;
        this.exchangeCoreService = exchangeCoreService;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.mailService = mailService;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.traceContextPropagator = traceContextPropagator;
        this.initialBalanceMinor = initialBalanceMinor;
        this.maxFailedLoginAttempts = maxFailedLoginAttempts;
        this.lockoutDuration = Duration.ofMinutes(lockoutMinutes);
    }

    @Transactional
    public AuthDtos.RegisterResponse register(AuthDtos.RegisterRequest request) {
        String email = normalizeEmail(request.email());
        String displayName = request.displayName().trim();
        Optional<CredentialsRepository.CredentialsRecord> existing = credentialsRepository.findByEmail(email);
        if (existing.isPresent()) {
            // Anti-enumeration: same success-shaped response, no player creation, no mail.
            return new AuthDtos.RegisterResponse(REGISTER_MESSAGE,
                    new AuthDtos.PlayerResponse(existing.get().playerId().toString(), email, displayName, false));
        }

        Instant now = Instant.now();
        UUID playerId = UUID.randomUUID();
        Player player = new Player(
                playerId,
                displayName,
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
        publishPlayerRegistered(player, initialBalanceMinor, now);

        String rawToken = generateToken();
        tokenRepository.insert(sha256Hex(rawToken), playerId, now.plus(24, ChronoUnit.HOURS), now);
        sendConfirmationAfterCommit(email, rawToken);

        return new AuthDtos.RegisterResponse(REGISTER_MESSAGE,
                new AuthDtos.PlayerResponse(playerId.toString(), email, player.displayName(), false)
        );
    }

    @Transactional
    public AuthDtos.AuthResponse confirmEmail(String token) {
        Instant now = Instant.now();
        UUID playerId = tokenRepository.redeem(sha256Hex(token), now)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "Token is invalid or expired"));

        credentialsRepository.markEmailVerified(playerId, now);

        Player player = playerRepository.findById(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "Token is invalid or expired"));
        CredentialsRepository.CredentialsRecord creds = credentialsRepository.findByPlayerId(player.id())
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TOKEN", "Token is invalid or expired"));

        String jwt = jwtService.generate(player.id(), creds.email(), player.kind().name());
        return new AuthDtos.AuthResponse(jwt, "Bearer", jwtService.ttlSeconds(),
                new AuthDtos.PlayerResponse(player.id().toString(), creds.email(), player.displayName(), true));
    }

    @Transactional
    public void resendVerification(String email) {
        String normalized = normalizeEmail(email);
        // Anti-enumeration: unknown email and already-verified email are silent no-ops (204).
        Optional<CredentialsRepository.CredentialsRecord> credsOpt = credentialsRepository.findByEmail(normalized);
        if (credsOpt.isEmpty() || credsOpt.get().emailVerified()) {
            return;
        }
        CredentialsRepository.CredentialsRecord creds = credsOpt.get();
        Instant now = Instant.now();
        tokenRepository.invalidateAllForPlayer(creds.playerId(), now);
        String rawToken = generateToken();
        tokenRepository.insert(sha256Hex(rawToken), creds.playerId(), now.plus(24, ChronoUnit.HOURS), now);
        sendConfirmationAfterCommit(normalized, rawToken);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthDtos.AuthResponse login(AuthDtos.LoginRequest request) {
        String email = normalizeEmail(request.email());
        Optional<CredentialsRepository.CredentialsRecord> credsOpt = credentialsRepository.findByEmail(email);
        if (credsOpt.isEmpty()) {
            // Timing-oracle kill: spend a real BCrypt comparison against a dummy hash.
            passwordEncoder.matches(request.password(), DUMMY_PASSWORD_HASH);
            throw invalidCredentials();
        }
        CredentialsRepository.CredentialsRecord creds = credsOpt.get();
        Instant now = Instant.now();

        boolean passwordOk = passwordEncoder.matches(request.password(), creds.passwordHash());

        Instant lockedUntil = credentialsRepository.lockedUntil(creds.playerId());
        if (lockedUntil != null && lockedUntil.isAfter(now)) {
            throw invalidCredentials();
        }
        if (!passwordOk) {
            credentialsRepository.incrementFailedLogin(creds.playerId());
            if (creds.failedLoginCount() + 1 >= maxFailedLoginAttempts) {
                credentialsRepository.setLockedUntil(creds.playerId(), now.plus(lockoutDuration));
            }
            throw invalidCredentials();
        }
        if (!creds.emailVerified()) {
            throw invalidCredentials();
        }

        Player player = playerRepository.findById(creds.playerId())
                .orElseThrow(AuthService::invalidCredentials);
        if (player.status() != PlayerStatus.ACTIVE) {
            throw invalidCredentials();
        }

        credentialsRepository.updateLastLogin(player.id(), now);
        String jwt = jwtService.generate(player.id(), creds.email(), player.kind().name());
        return new AuthDtos.AuthResponse(jwt, "Bearer", jwtService.ttlSeconds(),
                new AuthDtos.PlayerResponse(player.id().toString(), creds.email(), player.displayName(), true));
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
    }

    private void sendConfirmationAfterCommit(String email, String rawToken) {
        Runnable send = () -> {
            try {
                mailService.sendEmailConfirmation(email, rawToken);
            } catch (RuntimeException e) {
                log.warn("failed to send confirmation email to={}", email, e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    private void publishPlayerRegistered(Player player, long balance, Instant now) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            UUID eventId = UUID.randomUUID();
            payload.put("eventId", eventId.toString());
            payload.put("occurredAt", now.toString());
            payload.put("schemaVersion", 1);
            payload.put("playerId", player.id().toString());
            payload.put("displayName", player.displayName());
            payload.put("kind", player.kind().name());
            payload.put("initialBalanceMinor", balance);
            String json = objectMapper.writeValueAsString(payload);
            outboxRepository.insert(OutboxMessage.pending(eventId, TOPIC_PLAYERS,
                    player.id().toString(), "PlayerRegistered", json, traceContextPropagator.currentTraceparent(), now));
        } catch (JacksonException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Failed to serialize PlayerRegistered event");
        }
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
