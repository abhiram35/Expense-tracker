package com.expensetracker.controller;

import com.expensetracker.dto.ErrorResponse;
import com.expensetracker.dto.auth.AuthResponse;
import com.expensetracker.dto.auth.LoginRequest;
import com.expensetracker.dto.auth.RegisterRequest;
import com.expensetracker.dto.auth.UserResponse;
import com.expensetracker.security.AppUserPrincipal;
import com.expensetracker.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Registration, login and current-user endpoints.
 * Validation errors and duplicates are mapped by the global exception handler;
 * authentication failures are mapped locally (see {@link #handleAuthenticationFailure}).
 */
@RestController
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/api/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    @PostMapping("/api/auth/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @GetMapping("/api/users/me")
    public UserResponse me(@AuthenticationPrincipal AppUserPrincipal principal) {
        return authService.getCurrentUser(principal.getId());
    }

    /**
     * Controller-local handler (takes precedence over @RestControllerAdvice) so login failures
     * never fall through to a generic 500.
     * Locked -> 423 "Account locked, try again later"; everything else -> 401 generic message.
     */
    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ErrorResponse> handleAuthenticationFailure(AuthenticationException ex,
                                                                     HttpServletRequest request) {
        boolean locked = ex instanceof LockedException;
        HttpStatus status = locked ? HttpStatus.LOCKED : HttpStatus.UNAUTHORIZED;
        String message = locked ? AuthService.ACCOUNT_LOCKED : AuthService.INVALID_CREDENTIALS;
        ErrorResponse body = new ErrorResponse(
                Instant.now(), status.value(), status.getReasonPhrase(), message, request.getRequestURI(), null);
        return ResponseEntity.status(status).body(body);
    }
}
