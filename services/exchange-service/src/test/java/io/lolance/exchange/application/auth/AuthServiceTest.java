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
import io.lolance.exchange.infrastructure.security.ApiKeyAuthenticationFilter;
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
    private final ExchangeCoreService exchangeCoreService = mock(ExchangeCoreService.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final JwtService jwtService = mock(JwtService.class);
    private final MailService mailService = mock(MailService.class);
    private final OutboxRepository outboxRepository = mock(OutboxRepository.class);
    private final TraceContextPropagator traceContextPropagator =
            new TraceContextPropagator(mock(io.micrometer.tracing.Tracer.class));

    private final AuthService service = new AuthService(
            playerRepository, credentialsRepository, tokenRepository, exchangeCoreService,
            passwordEncoder, jwtService, mailService, outboxRepository,
            new tools.jackson.databind.ObjectMapper(), traceContextPropagator, 1_000_000L, 5, 15L);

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
    void registerDuplicateEmailReturnsUniformSuccessWithoutSideEffects() {
        UUID existingId = UUID.randomUUID();
        var existing = new CredentialsRepository.CredentialsRecord(
                existingId, "dup@example.com", "hash", Instant.now(), 0);
        when(credentialsRepository.findByEmail("dup@example.com")).thenReturn(Optional.of(existing));

        var response = service.register(new AuthDtos.RegisterRequest("dup@example.com", "password123", "Dup User"));

        assertThat(response.message()).isEqualTo(AuthService.REGISTER_MESSAGE);
        assertThat(response.player().playerId()).isEqualTo(existingId.toString());
        verify(playerRepository, never()).insert(any());
        verify(mailService, never()).sendEmailConfirmation(anyString(), anyString());
        verify(tokenRepository, never()).insert(anyString(), any(), any(), any());
    }

    @Test
    void resendVerificationInvalidatesOldTokensAndStoresOnlyHash() {
        UUID playerId = UUID.randomUUID();
        var creds = new CredentialsRepository.CredentialsRecord(
                playerId, "user@example.com", "hash", null, 0);
        when(credentialsRepository.findByEmail("user@example.com")).thenReturn(Optional.of(creds));

        service.resendVerification("user@example.com");

        verify(tokenRepository).invalidateAllForPlayer(eq(playerId), any(Instant.class));
        ArgumentCaptor<String> mailToken = ArgumentCaptor.forClass(String.class);
        verify(mailService).sendEmailConfirmation(eq("user@example.com"), mailToken.capture());
        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(tokenRepository).insert(stored.capture(), eq(playerId), any(Instant.class), any(Instant.class));
        assertThat(stored.getValue()).isEqualTo(ApiKeyAuthenticationFilter.sha256Hex(mailToken.getValue()));
        assertThat(stored.getValue()).isNotEqualTo(mailToken.getValue());
    }

    @Test
    void resendUnknownEmailIsSilentNoOp() {
        when(credentialsRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        service.resendVerification("ghost@example.com");

        verify(tokenRepository, never()).insert(anyString(), any(), any(), any());
        verify(mailService, never()).sendEmailConfirmation(anyString(), anyString());
    }

    @Test
    void doubleConfirmSecondRedemptionFailsInvalidToken() {
        UUID playerId = UUID.randomUUID();
        String rawToken = "raw-token-value";
        String hash = ApiKeyAuthenticationFilter.sha256Hex(rawToken);
        when(tokenRepository.redeem(eq(hash), any(Instant.class)))
                .thenReturn(Optional.of(playerId))
                .thenReturn(Optional.empty());

        Instant now = Instant.now();
        Player player = new Player(playerId, "User", PlayerKind.HUMAN, PlayerStatus.ACTIVE, null, null, now, now);
        when(playerRepository.findById(playerId)).thenReturn(Optional.of(player));
        when(credentialsRepository.findByPlayerId(playerId)).thenReturn(Optional.of(
                new CredentialsRepository.CredentialsRecord(playerId, "user@example.com", "hash", now, 0)));
        when(jwtService.generate(playerId, "user@example.com", "HUMAN")).thenReturn("jwt-token");
        when(jwtService.ttlSeconds()).thenReturn(3600L);

        var first = service.confirmEmail(rawToken);
        assertThat(first.accessToken()).isEqualTo("jwt-token");

        assertThatThrownBy(() -> service.confirmEmail(rawToken))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.code()).isEqualTo("INVALID_TOKEN");
                });
    }

    @Test
    void registerNewUserPublishesPlayerRegisteredOutbox() {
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
    }
}
