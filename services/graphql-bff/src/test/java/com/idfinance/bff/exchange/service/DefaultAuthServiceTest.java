package com.idfinance.bff.exchange.service;

import com.idfinance.bff.exchange.client.AuthClient;
import com.idfinance.bff.exchange.dto.auth.AuthResponse;
import com.idfinance.bff.exchange.dto.auth.ConfirmEmailRequest;
import com.idfinance.bff.exchange.service.impl.DefaultAuthService;
import com.idfinance.bff.core.validator.ExchangeRequestValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultAuthServiceTest {

    @Mock
    private AuthClient authClient;

    private DefaultAuthService service;

    @BeforeEach
    void setUp() {
        service = new DefaultAuthService(authClient, new ExchangeRequestValidator());
    }

    @Test
    void confirmEmailForwardsEmailAndCode() {
        AuthResponse response = new AuthResponse("token", "Bearer", 3600, null);
        when(authClient.confirmEmail(new ConfirmEmailRequest("a@b.com", "123456")))
                .thenReturn(response);

        assertThat(service.confirmEmail("a@b.com", "123456")).isSameAs(response);
        verify(authClient).confirmEmail(new ConfirmEmailRequest("a@b.com", "123456"));
    }

    @Test
    void confirmEmailRejectsBlankCodeWithoutCallingClient() {
        assertThatThrownBy(() -> service.confirmEmail("a@b.com", "  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("code");
        verifyNoInteractions(authClient);
    }

    @Test
    void resendVerificationForwardsEmailAndReturnsTrue() {
        when(authClient.resendVerification("a@b.com")).thenReturn(ResponseEntity.ok().build());

        assertThat(service.resendVerification("a@b.com")).isTrue();
        verify(authClient).resendVerification("a@b.com");
    }
}