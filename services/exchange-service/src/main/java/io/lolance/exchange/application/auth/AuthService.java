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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String TOPIC_PLAYERS = "players";
    private static final String CODE_PATTERN = "\\d{6}";
    static final String REGISTER_MESSAGE = "Код подтверждения отправлен на email.";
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
    private final String codeSecret;
    private final Duration codeTtl;
    private final int maxCodeAttempts;
    private final Duration resendCooldown;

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
                       @Value("${exchange.security.login.lockout-minutes:15}") long lockoutMinutes,
                       @Value("${exchange.auth.code-secret:}") String codeSecret,
                       @Value("${exchange.auth.code-ttl-minutes:10}") long codeTtlMinutes,
                       @Value("${exchange.auth.code-max-attempts:5}") int maxCodeAttempts,
                       @Value("${exchange.auth.code-resend-cooldown-seconds:60}") long resendCooldownSeconds) {
        if (codeSecret == null || codeSecret.isBlank()) {
            throw new IllegalStateException("exchange.auth.code-secret must be set");
        }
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
        this.codeSecret = codeSecret;
        this.codeTtl = Duration.ofMinutes(codeTtlMinutes);
        this.maxCodeAttempts = maxCodeAttempts;
        this.resendCooldown = Duration.ofSeconds(resendCooldownSeconds);
    }

    @Transactional
    public AuthDtos.RegisterResponse register(AuthDtos.RegisterRequest request) {
        String email = normalizeEmail(request.email());
        String displayName = request.displayName().trim();
        Optional<CredentialsRepository.CredentialsRecord> existing = credentialsRepository.findByEmail(email);
        if (existing.isPresent()) {
            // Anti-enumeration: keep the same success-shaped response, but notify the real owner.
            // Never echo the existing player's id or verification state — those are an existence oracle.
            sendRegistrationAttemptNoticeAfterCommit(email);
            return new AuthDtos.RegisterResponse(REGISTER_MESSAGE,
                    new AuthDtos.PlayerResponse(UUID.randomUUID().toString(), email, displayName, false));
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
        issueCode(playerId, email, now);

        return new AuthDtos.RegisterResponse(REGISTER_MESSAGE,
                new AuthDtos.PlayerResponse(playerId.toString(), email, player.displayName(), false)
        );
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthDtos.AuthResponse confirmEmail(String email, String code) {
        String normalizedEmail = normalizeEmail(email);
        if (normalizedEmail == null || !code.matches(CODE_PATTERN)) {
            throw invalidCode();
        }
        Optional<CredentialsRepository.CredentialsRecord> credsOpt = credentialsRepository.findByEmail(normalizedEmail);
        if (credsOpt.isEmpty() || credsOpt.get().emailVerified()) {
            throw invalidCode();
        }
        CredentialsRepository.CredentialsRecord creds = credsOpt.get();
        Instant now = Instant.now();
        EmailVerificationTokenRepository.CodeRecord record = tokenRepository.findActiveCode(creds.playerId(), now)
                .orElseThrow(AuthService::invalidCode);

        if (record.expiresAt().isBefore(now)) {
            tokenRepository.markConsumed(record.token(), now);
            throw invalidCode();
        }
        if (!MessageDigest.isEqual(
                record.codeHash().getBytes(StandardCharsets.UTF_8),
                hashCode(code).getBytes(StandardCharsets.UTF_8))) {
            int attempts = tokenRepository.incrementAttempts(record.token(), now);
            if (attempts >= maxCodeAttempts) {
                tokenRepository.markConsumed(record.token(), now);
            }
            throw invalidCode();
        }

        tokenRepository.markConsumed(record.token(), now);
        credentialsRepository.markEmailVerified(creds.playerId(), now);

        Player player = playerRepository.findById(creds.playerId())
                .orElseThrow(AuthService::invalidCode);
        CredentialsRepository.CredentialsRecord current = credentialsRepository.findByPlayerId(creds.playerId())
                .orElseThrow(AuthService::invalidCode);

        String jwt = jwtService.generate(player.id(), current.email(), player.kind().name());
        return new AuthDtos.AuthResponse(jwt, "Bearer", jwtService.ttlSeconds(),
                new AuthDtos.PlayerResponse(player.id().toString(), current.email(), player.displayName(), true));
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
        EmailVerificationTokenRepository.CodeRecord active = tokenRepository.findActiveCode(creds.playerId(), now).orElse(null);
        if (active != null && active.resendAfter() != null && active.resendAfter().isAfter(now)) {
            return;
        }
        issueCode(creds.playerId(), normalized, now);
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
            int failedLoginCount = credentialsRepository.incrementFailedLogin(creds.playerId());
            if (failedLoginCount >= maxFailedLoginAttempts) {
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

    private void issueCode(UUID playerId, String email, Instant now) {
        tokenRepository.invalidateAllForPlayer(playerId, now);
        String code = generateCode();
        tokenRepository.insertCode(
                UUID.randomUUID().toString(),
                hashCode(code),
                playerId,
                now.plus(codeTtl),
                now.plus(resendCooldown),
                now);
        sendCodeAfterCommit(email, code);
    }

    private static ApiException invalidCode() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CODE", "Code is invalid or expired");
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
    }

    private String generateCode() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    String hashCode(String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(codeSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(code.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to hash email code", e);
        }
    }

    private void sendCodeAfterCommit(String email, String code) {
        Runnable send = () -> {
            try {
                mailService.sendEmailVerificationCode(email, code);
            } catch (RuntimeException e) {
                log.warn("failed to send confirmation code to={}", email, e);
            }
        };
        runAfterCommit(send);
    }

    private void sendRegistrationAttemptNoticeAfterCommit(String email) {
        Runnable send = () -> {
            try {
                mailService.sendRegistrationAttemptNotice(email);
            } catch (RuntimeException e) {
                log.warn("failed to send registration attempt notice to={}", email, e);
            }
        };
        runAfterCommit(send);
    }

    private void runAfterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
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
}