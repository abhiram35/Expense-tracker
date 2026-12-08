package com.expensetracker.security;

import com.expensetracker.dto.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Fixed-window, in-memory rate limiter for {@code /api/auth/**} keyed by client IP
 * (default 10 requests per minute). Excess requests get 429 JSON plus a Retry-After header.
 *
 * <p>Limitations (documented in docs/SECURITY.md): per-instance only (use Redis/Bucket4j when
 * scaling out), and the key is {@code request.getRemoteAddr()} - behind a reverse proxy enable
 * {@code server.forward-headers-strategy} so that value is the real client IP. X-Forwarded-For is
 * deliberately NOT read directly because clients can forge it to bypass the limit.
 *
 * <p>Not a Spring bean on purpose (constructed in SecurityConfig) so it only runs in the security chain.
 */
public class LoginRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(LoginRateLimitFilter.class);
    private static final String AUTH_PATH_PREFIX = "/api/auth/";
    private static final int CLEANUP_THRESHOLD = 10_000;

    private final ObjectMapper objectMapper;
    private final int maxRequests;
    private final long windowMs;
    private final Clock clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public LoginRateLimitFilter(ObjectMapper objectMapper, int maxRequests, long windowMs) {
        this(objectMapper, maxRequests, windowMs, Clock.systemUTC());
    }

    public LoginRateLimitFilter(ObjectMapper objectMapper, int maxRequests, long windowMs, Clock clock) {
        this.objectMapper = objectMapper;
        this.maxRequests = maxRequests;
        this.windowMs = windowMs;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true; // CORS preflight
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith(AUTH_PATH_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long now = clock.millis();
        String clientKey = request.getRemoteAddr();

        if (windows.size() > CLEANUP_THRESHOLD) {
            // Bound memory: drop windows that have already expired.
            windows.entrySet().removeIf(e -> now - e.getValue().start >= windowMs);
        }

        Window window = windows.compute(clientKey,
                (k, existing) -> existing == null || now - existing.start >= windowMs ? new Window(now) : existing);
        int count = window.counter.incrementAndGet();

        if (count > maxRequests) {
            long retryAfterSeconds = Math.max(1, (window.start + windowMs - now + 999) / 1000);
            log.warn("Rate limit exceeded for {} on {}", clientKey, request.getRequestURI());
            writeTooManyRequests(request, response, retryAfterSeconds);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private void writeTooManyRequests(HttpServletRequest request, HttpServletResponse response,
                                      long retryAfterSeconds) throws IOException {
        HttpStatus status = HttpStatus.TOO_MANY_REQUESTS;
        ErrorResponse body = new ErrorResponse(
                Instant.now(),
                status.value(),
                status.getReasonPhrase(),
                "Too many requests, please try again in " + retryAfterSeconds + " seconds",
                request.getRequestURI(),
                null);
        response.setStatus(status.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), body);
    }

    private static final class Window {
        final long start;
        final AtomicInteger counter = new AtomicInteger();

        Window(long start) {
            this.start = start;
        }
    }
}
