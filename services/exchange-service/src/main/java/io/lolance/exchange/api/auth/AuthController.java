package io.lolance.exchange.api.auth;

import io.lolance.exchange.api.dto.AuthDtos;
import io.lolance.exchange.application.auth.AuthService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthDtos.RegisterResponse register(@Valid @RequestBody AuthDtos.RegisterRequest request) {
        return authService.register(request);
    }

    @PostMapping("/login")
    public AuthDtos.AuthResponse login(@Valid @RequestBody AuthDtos.LoginRequest request) {
        return authService.login(request);
    }

    @PostMapping("/confirm")
    public AuthDtos.AuthResponse confirm(@Valid @RequestBody AuthDtos.ConfirmEmailRequest request) {
        return authService.confirmEmail(request.token());
    }

    // Convenience for clicking link from email in local dev.
    @GetMapping("/confirm")
    public AuthDtos.AuthResponse confirmByLink(@RequestParam("token") String token) {
        return authService.confirmEmail(token);
    }

    @PostMapping("/resend-verification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resendVerification(@RequestParam String email) {
        authService.resendVerification(email);
    }
}
