package com.expensetracker.service;

import com.expensetracker.dto.auth.AuthResponse;
import com.expensetracker.dto.auth.LoginRequest;
import com.expensetracker.dto.auth.RegisterRequest;
import com.expensetracker.dto.auth.UserResponse;
import com.expensetracker.entity.Role;
import com.expensetracker.entity.User;
import com.expensetracker.exception.DuplicateResourceException;
import com.expensetracker.exception.ResourceNotFoundException;
import com.expensetracker.repository.UserRepository;
import com.expensetracker.security.AppUserPrincipal;
import com.expensetracker.security.JwtService;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    public static final String INVALID_CREDENTIALS = "Invalid username or password";
    public static final String ACCOUNT_LOCKED = "Account locked, try again later";

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final int maxFailedLogins;
    private final Duration lockDuration;

    public AuthService(UserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       AuthenticationManager authenticationManager,
                       JwtService jwtService,
                       @Value("${app.security.max-failed-logins:5}") int maxFailedLogins,
                       @Value("${app.security.lock-duration-minutes:15}") long lockDurationMinutes) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
        this.maxFailedLogins = maxFailedLogins;
        this.lockDuration = Duration.ofMinutes(lockDurationMinutes);
    }

    @Transactional
    public UserResponse register(RegisterRequest request) {
        String username = normalizeUsername(request.username());
        String email = normalizeEmail(request.email());

        if (userRepository.existsByUsername(username)) {
            throw new DuplicateResourceException("Username is already taken");
        }
        if (userRepository.existsByEmail(email)) {
            throw new DuplicateResourceException("Email is already registered");
        }

        User user = new User();
        user.setUsername(username);
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(Role.USER); // never taken from the request: prevents mass-assignment privilege escalation
        user.setEnabled(true);
        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);

        // A concurrent duplicate insert still fails on the UNIQUE constraint
        // (DataIntegrityViolationException -> 409 in GlobalExceptionHandler).
        User saved = userRepository.saveAndFlush(user);
        log.info("Registered new user id={}", saved.getId());
        return UserResponse.from(saved);
    }

    /**
     * Not @Transactional on purpose: the lockout counter update must be committed even though
     * authentication fails (each repository.save runs in its own transaction).
     *
     * @throws BadCredentialsException with the generic message for wrong username/password or disabled account
     * @throws LockedException         when the account is (or just became) temporarily locked
     */
    public AuthResponse login(LoginRequest request) {
        String username = normalizeUsername(request.username());
        Authentication authentication;
        try {
            // DaoAuthenticationProvider: loads the user, checks locked/disabled, then BCrypt-matches.
            // For unknown usernames it still performs a dummy BCrypt match (no timing oracle).
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(username, request.password()));
        } catch (LockedException e) {
            throw new LockedException(ACCOUNT_LOCKED);
        } catch (BadCredentialsException e) {
            if (recordFailedLogin(username)) {
                throw new LockedException(ACCOUNT_LOCKED);
            }
            throw new BadCredentialsException(INVALID_CREDENTIALS);
        } catch (InternalAuthenticationServiceException e) {
            // Infrastructure failure (e.g. database down), not a credential failure: must surface as 500,
            // not as a misleading 401. Not an AuthenticationException, so GlobalExceptionHandler logs it and
            // returns the generic 500 body.
            throw new IllegalStateException("Login failed due to an internal error", e);
        } catch (AuthenticationException e) {
            // Disabled / expired / anything else: same generic message, reveal nothing.
            throw new BadCredentialsException(INVALID_CREDENTIALS);
        }

        AppUserPrincipal principal = (AppUserPrincipal) authentication.getPrincipal();
        resetFailedLogins(principal.getId());
        String token = jwtService.generateToken(principal);
        return AuthResponse.bearer(token, jwtService.getExpirationSeconds(), principal.getUsername());
    }

    @Transactional(readOnly = true)
    public UserResponse getCurrentUser(Long userId) {
        return userRepository.findById(userId)
                .map(UserResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
    }

    /**
     * Increments the counter for an existing user and locks the account once the maximum is reached.
     * Unknown usernames are ignored (the lookup still happens, keeping both paths similar).
     *
     * @return true if this failure locked the account
     */
    private boolean recordFailedLogin(String username) {
        return userRepository.findByUsername(username).map(user -> {
            Instant now = Instant.now();
            // A previous lock has expired: start counting from zero again.
            if (user.getLockedUntil() != null && !user.getLockedUntil().isAfter(now)) {
                user.setLockedUntil(null);
                user.setFailedLoginAttempts(0);
            }
            int attempts = user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);
            boolean locked = attempts >= maxFailedLogins;
            if (locked) {
                user.setLockedUntil(now.plus(lockDuration));
                log.warn("Account id={} locked for {} after {} failed logins", user.getId(), lockDuration, attempts);
            } else {
                log.info("Failed login for account id={} ({}/{})", user.getId(), attempts, maxFailedLogins);
            }
            userRepository.save(user);
            return locked;
        }).orElse(false);
    }

    private void resetFailedLogins(Long userId) {
        userRepository.findById(userId).ifPresent(user -> {
            if (user.getFailedLoginAttempts() != 0 || user.getLockedUntil() != null) {
                user.setFailedLoginAttempts(0);
                user.setLockedUntil(null);
                userRepository.save(user);
            }
        });
    }

    private static String normalizeUsername(String username) {
        return username == null ? "" : username.trim();
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
