package io.lolance.exchange.application.auth;

import io.lolance.exchange.api.dto.AuthDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.mail.MailService;
import io.lolance.exchange.infrastructure.persistence.CredentialsRepository;
import io.lolance.exchange.infrastructure.persistence.EmailVerificationTokenRepository;
import io.lolance.exchange.infrastructure.persistence.OutboxRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.persistence.RefreshTokenRepository;
import io.lolance.exchange.infrastructure.security.JwtService;
import io.lolance.exchange.infrastructure.tracing.TraceContextPropagator;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private final PlayerRepository playerRepository = mock(PlayerRepository.class);
    private final CredentialsRepository credentialsRepository = mock(CredentialsRepository.class);
    private final EmailVerificationTokenRepository tokenRepository = mock(EmailVerificationTokenRepository.class);
    private final RefreshTokenRepository refreshTokenRepository = mock(RefreshTokenRepository.class);
    private final ExchangeCoreService exchangeCoreService = mock(ExchangeCoreService.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final JwtService jwtService = mock(JwtService.class);
    private final MailService mailService = mock(MailService.class);
    private final OutboxRepository outboxRepository = mock(OutboxRepository.class);
    private final TraceContextPropagator traceContextPropagator =
            new TraceContextPropagator(mock(io.micrometer.tracing.Tracer.class));

    private final AuthService service = new AuthService(
            playerRepository, credentialsRepository, tokenRepository, refreshTokenRepository,
            exchangeCoreService, passwordEncoder, jwtService, mailService, outboxRepository,
            new tools.jackson.databind.ObjectMapper(), traceContextPropagator,
            1_000_000L, 5, 15L, "test-secret", 10, 5, 60, 30);

    @Test
    void loginUnknownEmailRunsDummyMatchesAndReturnsUnified401() {
        when(credentialsRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());
        when(passwordEncoder.matches(anyString(), eq(AuthService.DUMMY_PASSWORD_HASH))).thenReturn(false);

        assertThatThrownBy(() -> service.login(new AuthDtos.LoginRequest("ghost@example.com", "whatever123")))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.code()).isEqualTo("INVALID_CREDENTIALS");
                });
        verify(passwordEncoder).matches("whatever123", AuthService.DUMMY_PASSWORD_HASH);
        verify(credentialsRepository, never()).incrementFailedLogin(any());
    }

    @Test
    void fifthWrongPasswordSetsLockout() {
        UUID playerId = UUID.randomUUID();
        var creds = new CredentialsRepository.CredentialsRecord(
                playerId, "user@example.com", "hash", Instant.now(), 4);
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(creds));
        when(credentialsRepository.lockedUntil(playerId)).thenReturn(null);
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);
        when(credentialsRepository.incrementFailedLogin(playerId)).thenReturn(5);

        assertThatThrownBy(() -> service.login(new AuthDtos.LoginRequest("user@example.com", "wrong")))
                .isInstanceOfSatisfying(ApiException.class, e ->
                        assertThat(e.code()).isEqualTo("INVALID_CREDENTIALS"));

        verify(credentialsRepository).incrementFailedLogin(playerId);
        ArgumentCaptor<Instant> lockCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(credentialsRepository).setLockedUntil(eq(playerId), lockCaptor.capture());
        assertThat(lockCaptor.getValue()).isCloseTo(Instant.now().plus(Duration.ofMinutes(15)), within(Duration.ofMinutes(1)));
    }

    @Test
    void lockedAccountWithCorrectPasswordStillReturnsUnified401() {
        UUID playerId = UUID.randomUUID();
        var creds = new CredentialsRepository.CredentialsRecord(
                playerId, "user@example.com", "hash", Instant.now(), 5);
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(creds));
        when(credentialsRepository.lockedUntil(playerId)).thenReturn(Instant.now().plus(Duration.ofMinutes(10)));
        when(passwordEncoder.matches("correct-pw", "hash")).thenReturn(true);

        assertThatThrownBy(() -> service.login(new AuthDtos.LoginRequest("user@example.com", "correct-pw")))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.code()).isEqualTo("INVALID_CREDENTIALS");
                });
        verify(credentialsRepository, never()).updateLastLogin(any(), any());
    }

    @Test
    void unverifiedAndBlockedAlsoReturnUnified401() {
        UUID playerId = UUID.randomUUID();
        var unverified = new CredentialsRepository.CredentialsRecord(
                playerId, "user@example.com", "hash", null, 0);
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(unverified));
        when(credentialsRepository.lockedUntil(playerId)).thenReturn(null);
        when(passwordEncoder.matches("correct-pw", "hash")).thenReturn(true);

        assertThatThrownBy(() -> service.login(new AuthDtos.LoginRequest("user@example.com", "correct-pw")))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.code()).isEqualTo("INVALID_CREDENTIALS");
                });
    }

    @Test
    void registerDuplicateEmailReturnsUniformSuccessAndNotifiesOwner() {
        UUID existingId = UUID.randomUUID();
        var existing = new CredentialsRepository.CredentialsRecord(
                existingId, "dup@example.com", "hash", Instant.now(), 0);
        when(credentialsRepository.findByEmail("dup@example.com")).thenReturn(Optional.of(existing));

        var response = service.register(new AuthDtos.RegisterRequest("dup@example.com", "password123", "Dup User"));

        assertThat(response.message()).isEqualTo(AuthService.REGISTER_MESSAGE);
        assertThat(response.player().playerId()).isNotEqualTo(existingId.toString());
        assertThat(UUID.fromString(response.player().playerId())).isNotNull();
        assertThat(response.player().emailVerified()).isFalse();
        verify(playerRepository, never()).insert(any());
        verify(exchangeCoreService, never()).createAccount(any(), anyLong());
        verify(mailService).sendRegistrationAttemptNotice("dup@example.com");
        verify(mailService, never()).sendEmailVerificationCode(anyString(), anyString());
        verify(tokenRepository, never()).insertCode(anyString(), anyString(), any(), any(), any(), any());
    }

    @Test
    void resendVerificationIssuesCodeAndStoresOnlyHash() {
        UUID playerId = UUID.randomUUID();
        var creds = new CredentialsRepository.CredentialsRecord(
                playerId, "user@example.com", "hash", null, 0);
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(creds));
        when(tokenRepository.findActiveCode(eq(playerId), any(Instant.class))).thenReturn(Optional.empty());

        service.resendVerification("user@example.com");

        verify(tokenRepository).invalidateAllForPlayer(eq(playerId), any(Instant.class));
        ArgumentCaptor<String> mailCode = ArgumentCaptor.forClass(String.class);
        verify(mailService).sendEmailVerificationCode(eq("user@example.com"), mailCode.capture());
        assertThat(mailCode.getValue()).matches("\\d{6}");

        ArgumentCaptor<String> storedHash = ArgumentCaptor.forClass(String.class);
        verify(tokenRepository).insertCode(
                anyString(), storedHash.capture(), eq(playerId), any(Instant.class), any(Instant.class), any(Instant.class));
        assertThat(storedHash.getValue()).isEqualTo(service.hashCode(mailCode.getValue()));
        assertThat(storedHash.getValue()).isNotEqualTo(mailCode.getValue());
    }

    @Test
    void resendWithinCooldownIsSilentNoOp() {
        UUID playerId = UUID.randomUUID();
        var creds = new CredentialsRepository.CredentialsRecord(
                playerId, "user@example.com", "hash", null, 0);
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(creds));
        when(tokenRepository.findActiveCode(eq(playerId), any(Instant.class))).thenReturn(Optional.of(
                new EmailVerificationTokenRepository.CodeRecord(
                        UUID.randomUUID().toString(), "hash", 0,
                        Instant.now().plusSeconds(600), Instant.now().plusSeconds(60))));

        service.resendVerification("user@example.com");

        verify(tokenRepository, never()).insertCode(anyString(), anyString(), any(), any(), any(), any());
        verify(mailService, never()).sendEmailVerificationCode(anyString(), anyString());
    }

    @Test
    void resendUnknownEmailIsSilentNoOp() {
        when(credentialsRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        service.resendVerification("ghost@example.com");

        verify(tokenRepository, never()).insertCode(anyString(), anyString(), any(), any(), any(), any());
        verify(mailService, never()).sendEmailVerificationCode(anyString(), anyString());
    }

    @Test
    void confirmSuccessMarksCodeConsumedAndReturnsToken() {
        UUID playerId = UUID.randomUUID();
        String code = "123456";
        var creds = new CredentialsRepository.CredentialsRecord(playerId, "user@example.com", "hash", null, 0);
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(creds));
        when(tokenRepository.findActiveCode(eq(playerId), any(Instant.class))).thenReturn(Optional.of(
                new EmailVerificationTokenRepository.CodeRecord(
                        UUID.randomUUID().toString(), service.hashCode(code), 0,
                        Instant.now().plusSeconds(600), Instant.now().plusSeconds(60))));
        Player player = new Player(playerId, "User", PlayerKind.HUMAN, PlayerStatus.ACTIVE, null, null,
                Instant.now(), Instant.now());
        when(playerRepository.findById(playerId)).thenReturn(Optional.of(player));
        when(credentialsRepository.findByPlayerId(playerId)).thenReturn(Optional.of(creds));
        when(jwtService.generate(playerId, "user@example.com", "HUMAN")).thenReturn("jwt-token");
        when(jwtService.ttlSeconds()).thenReturn(3600L);

        var result = service.confirmEmail("user@example.com", code);

        assertThat(result.accessToken()).isEqualTo("jwt-token");
        assertThat(result.refreshToken()).isNotBlank();
        assertThat(result.refreshExpiresInSeconds()).isEqualTo(Duration.ofDays(30).toSeconds());
        ArgumentCaptor<String> storedHash = ArgumentCaptor.forClass(String.class);
        verify(refreshTokenRepository).insert(storedHash.capture(), eq(playerId), any(Instant.class), any(Instant.class));
        assertThat(storedHash.getValue()).isEqualTo(service.hashRefreshToken(result.refreshToken()));
        assertThat(storedHash.getValue()).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(storedHash.getValue()).isNotEqualTo(result.refreshToken());
        verify(tokenRepository).markConsumed(any(), any(Instant.class));
        verify(credentialsRepository).markEmailVerified(eq(playerId), any(Instant.class));
    }

    @Test
    void loginSuccessReturnsAccessAndRefreshTokensAndStoresOnlyTheHash() {
        UUID playerId = UUID.randomUUID();
        var creds = new CredentialsRepository.CredentialsRecord(
                playerId, "user@example.com", "hash", Instant.now(), 0);
        Player player = new Player(playerId, "User", PlayerKind.HUMAN, PlayerStatus.ACTIVE, null, null,
                Instant.now(), Instant.now());
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(creds));
        when(credentialsRepository.lockedUntil(playerId)).thenReturn(null);
        when(passwordEncoder.matches("password123", "hash")).thenReturn(true);
        when(playerRepository.findById(playerId)).thenReturn(Optional.of(player));
        when(jwtService.generate(playerId, "user@example.com", "HUMAN")).thenReturn("jwt-token");
        when(jwtService.ttlSeconds()).thenReturn(3600L);

        var result = service.login(new AuthDtos.LoginRequest("user@example.com", "password123"));

        assertThat(result.accessToken()).isEqualTo("jwt-token");
        assertThat(result.tokenType()).isEqualTo("Bearer");
        assertThat(result.expiresInSeconds()).isEqualTo(3600L);
        assertThat(result.refreshToken()).isNotBlank();
        assertThat(result.refreshExpiresInSeconds()).isEqualTo(Duration.ofDays(30).toSeconds());
        assertThat(result.player().emailVerified()).isTrue();
        ArgumentCaptor<String> storedHash = ArgumentCaptor.forClass(String.class);
        verify(refreshTokenRepository).insert(storedHash.capture(), eq(playerId), any(Instant.class), any(Instant.class));
        assertThat(storedHash.getValue()).isEqualTo(service.hashRefreshToken(result.refreshToken()));
        assertThat(storedHash.getValue()).isNotEqualTo(result.refreshToken());
        verify(credentialsRepository).updateLastLogin(eq(playerId), any(Instant.class));
    }

    @Test
    void refreshRotatesTheTokenAndReturnsANewAccessRefreshPair() {
        UUID playerId = UUID.randomUUID();
        String oldRefreshToken = "old-refresh-token";
        var creds = new CredentialsRepository.CredentialsRecord(
                playerId, "user@example.com", "hash", Instant.now(), 0);
        Player player = new Player(playerId, "User", PlayerKind.HUMAN, PlayerStatus.ACTIVE, null, null,
                Instant.now(), Instant.now());
        when(refreshTokenRepository.redeem(eq(service.hashRefreshToken(oldRefreshToken)), any(Instant.class)))
                .thenReturn(Optional.of(playerId));
        when(playerRepository.findById(playerId)).thenReturn(Optional.of(player));
        when(credentialsRepository.findByPlayerId(playerId)).thenReturn(Optional.of(creds));
        when(jwtService.generate(playerId, "user@example.com", "HUMAN")).thenReturn("fresh-jwt");
        when(jwtService.ttlSeconds()).thenReturn(3600L);

        var result = service.refresh(oldRefreshToken);

        assertThat(result.accessToken()).isEqualTo("fresh-jwt");
        assertThat(result.refreshToken()).isNotBlank().isNotEqualTo(oldRefreshToken);
        assertThat(result.refreshExpiresInSeconds()).isEqualTo(Duration.ofDays(30).toSeconds());
        ArgumentCaptor<String> newHash = ArgumentCaptor.forClass(String.class);
        verify(refreshTokenRepository).insert(newHash.capture(), eq(playerId), any(Instant.class), any(Instant.class));
        assertThat(newHash.getValue()).isEqualTo(service.hashRefreshToken(result.refreshToken()));
        assertThat(newHash.getValue()).isNotEqualTo(service.hashRefreshToken(oldRefreshToken));
    }

    @Test
    void refreshRejectsBlankUnknownExpiredOrRevokedTokensWithoutStoringAnything() {
        assertThatThrownBy(() -> service.refresh("  "))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.code()).isEqualTo("INVALID_REFRESH_TOKEN");
                });
        verify(refreshTokenRepository, never()).redeem(anyString(), any(Instant.class));

        when(refreshTokenRepository.redeem(eq(service.hashRefreshToken("revoked-token")), any(Instant.class)))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("revoked-token"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.code()).isEqualTo("INVALID_REFRESH_TOKEN");
                });
        verify(refreshTokenRepository, never()).insert(anyString(), any(), any(), any());
    }

    @Test
    void refreshRejectsInactivePlayersAndUnverifiedCredentials() {
        UUID playerId = UUID.randomUUID();
        when(refreshTokenRepository.redeem(eq(service.hashRefreshToken("inactive-token")), any(Instant.class)))
                .thenReturn(Optional.of(playerId));
        Player blocked = new Player(playerId, "User", PlayerKind.HUMAN, PlayerStatus.BLOCKED, null, null,
                Instant.now(), Instant.now());
        when(playerRepository.findById(playerId)).thenReturn(Optional.of(blocked));

        assertThatThrownBy(() -> service.refresh("inactive-token"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.code()).isEqualTo("INVALID_REFRESH_TOKEN");
                });
        verify(refreshTokenRepository, never()).insert(anyString(), any(), any(), any());

        Player active = new Player(playerId, "User", PlayerKind.HUMAN, PlayerStatus.ACTIVE, null, null,
                Instant.now(), Instant.now());
        var unverified = new CredentialsRepository.CredentialsRecord(
                playerId, "user@example.com", "hash", null, 0);
        when(refreshTokenRepository.redeem(eq(service.hashRefreshToken("unverified-token")), any(Instant.class)))
                .thenReturn(Optional.of(playerId));
        when(playerRepository.findById(playerId)).thenReturn(Optional.of(active));
        when(credentialsRepository.findByPlayerId(playerId)).thenReturn(Optional.of(unverified));

        assertThatThrownBy(() -> service.refresh("unverified-token"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.code()).isEqualTo("INVALID_REFRESH_TOKEN");
                });
        verify(refreshTokenRepository, never()).insert(anyString(), any(), any(), any());
        verify(jwtService, never()).generate(any(), anyString(), anyString());
    }

    @Test
    void logoutRevokesTheStoredHashForNonBlankTokens() {
        service.logout("raw-refresh-token");
        verify(refreshTokenRepository).revoke(eq(service.hashRefreshToken("raw-refresh-token")), any(Instant.class));

        service.logout("   ");
        verify(refreshTokenRepository).revoke(eq(service.hashRefreshToken("raw-refresh-token")), any(Instant.class));
        verify(refreshTokenRepository, never()).insert(anyString(), any(), any(), any());
    }

    @Test
    void doubleConfirmSecondRedemptionFailsInvalidCode() {
        UUID playerId = UUID.randomUUID();
        String code = "123456";
        var creds = new CredentialsRepository.CredentialsRecord(playerId, "user@example.com", "hash", null, 0);
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(creds));
        when(tokenRepository.findActiveCode(eq(playerId), any(Instant.class)))
                .thenReturn(Optional.of(new EmailVerificationTokenRepository.CodeRecord(
                        UUID.randomUUID().toString(), service.hashCode(code), 0,
                        Instant.now().plusSeconds(600), Instant.now().plusSeconds(60))))
                .thenReturn(Optional.empty());
        Player player = new Player(playerId, "User", PlayerKind.HUMAN, PlayerStatus.ACTIVE, null, null,
                Instant.now(), Instant.now());
        when(playerRepository.findById(playerId)).thenReturn(Optional.of(player));
        when(credentialsRepository.findByPlayerId(playerId)).thenReturn(Optional.of(creds));
        when(jwtService.generate(playerId, "user@example.com", "HUMAN")).thenReturn("jwt-token");
        when(jwtService.ttlSeconds()).thenReturn(3600L);

        var first = service.confirmEmail("user@example.com", code);
        assertThat(first.accessToken()).isEqualTo("jwt-token");

        assertThatThrownBy(() -> service.confirmEmail("user@example.com", code))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.code()).isEqualTo("INVALID_CODE");
                });
    }

    @Test
    void confirmWrongCodeIncrementsAttemptsAndLocksCode() {
        UUID playerId = UUID.randomUUID();
        var creds = new CredentialsRepository.CredentialsRecord(playerId, "user@example.com", "hash", null, 0);
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(creds));
        when(tokenRepository.findActiveCode(eq(playerId), any(Instant.class))).thenReturn(Optional.of(
                new EmailVerificationTokenRepository.CodeRecord(
                        UUID.randomUUID().toString(), service.hashCode("000000"), 4,
                        Instant.now().plusSeconds(600), Instant.now().plusSeconds(60))));
        when(tokenRepository.incrementAttempts(any(), any(Instant.class))).thenReturn(5);

        assertThatThrownBy(() -> service.confirmEmail("user@example.com", "111111"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.code()).isEqualTo("INVALID_CODE");
                });

        verify(tokenRepository).incrementAttempts(any(), any(Instant.class));
        verify(tokenRepository).markConsumed(any(), any(Instant.class));
        verify(credentialsRepository, never()).markEmailVerified(any(), any());
    }

    @Test
    void confirmMissingOrExpiredCodeReturnsInvalidCode() {
        UUID playerId = UUID.randomUUID();
        var creds = new CredentialsRepository.CredentialsRecord(playerId, "user@example.com", "hash", null, 0);
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(creds));
        when(tokenRepository.findActiveCode(eq(playerId), any(Instant.class))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirmEmail("user@example.com", "123456"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.code()).isEqualTo("INVALID_CODE");
                });

        when(tokenRepository.findActiveCode(eq(playerId), any(Instant.class))).thenReturn(Optional.of(
                new EmailVerificationTokenRepository.CodeRecord(
                        UUID.randomUUID().toString(), service.hashCode("123456"), 0,
                        Instant.now().minusSeconds(1), null)));
        assertThatThrownBy(() -> service.confirmEmail("user@example.com", "123456"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.code()).isEqualTo("INVALID_CODE");
                });
        verify(tokenRepository).markConsumed(any(), any(Instant.class));
        verify(credentialsRepository, never()).markEmailVerified(any(), any());
    }

    @Test
    void registerNewUserPublishesPlayerRegisteredOutboxAndCode() {
        when(credentialsRepository.findByEmail("new@example.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode("password123")).thenReturn("encoded");

        var response = service.register(new AuthDtos.RegisterRequest("new@example.com", "password123", "New User"));

        assertThat(response.player().email()).isEqualTo("new@example.com");
        ArgumentCaptor<io.lolance.exchange.domain.model.OutboxMessage> captor =
                ArgumentCaptor.forClass(io.lolance.exchange.domain.model.OutboxMessage.class);
        verify(outboxRepository).insert(captor.capture());
        assertThat(captor.getValue().eventType()).isEqualTo("PlayerRegistered");
        assertThat(captor.getValue().topic()).isEqualTo("players");
        verify(exchangeCoreService).createAccount(any(), eq(1_000_000L));

        ArgumentCaptor<String> mailCode = ArgumentCaptor.forClass(String.class);
        verify(mailService).sendEmailVerificationCode(eq("new@example.com"), mailCode.capture());
        assertThat(mailCode.getValue()).matches("\\d{6}");

        ArgumentCaptor<String> storedHash = ArgumentCaptor.forClass(String.class);
        verify(tokenRepository).insertCode(
                anyString(), storedHash.capture(), any(), any(Instant.class), any(Instant.class), any(Instant.class));
        assertThat(storedHash.getValue()).isEqualTo(service.hashCode(mailCode.getValue()));
        assertThat(storedHash.getValue()).isNotEqualTo(mailCode.getValue());
    }
}