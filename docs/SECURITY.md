# Security Design – Expense Tracker

This document explains how the API is protected, why each decision was made, and how it maps to
the OWASP Top 10. Code lives in `com.expensetracker.security`, `config/SecurityConfig`,
`controller/AuthController` and `service/AuthService`.

---

## 1. Request flow

```
 Client (browser SPA / curl)
   │  Authorization: Bearer <jwt>         (no cookies, no server session)
   ▼
 ┌─────────────────────────────────────────────────────────────────────────┐
 │ Spring Security filter chain (SecurityFilterChain in SecurityConfig)    │
 │                                                                         │
 │  HeaderWriterFilter ── adds CSP, X-Frame-Options: DENY, HSTS (HTTPS),    │
 │                         X-Content-Type-Options, Referrer-Policy, ...    │
 │  CorsFilter ────────── answers preflight; only app.cors.allowed-origins │
 │  LoginRateLimitFilter  /api/auth/** only: 10 req/min per IP             │
 │        │ over limit ──────────────────────────────► 429 JSON + Retry-After
 │        ▼                                                                │
 │  JwtAuthenticationFilter                                                │
 │        │ no/invalid/expired token ─► continue as anonymous              │
 │        │ valid token ─► load user from DB ─► enabled & not locked &     │
 │        │                uid matches? ─► SecurityContext = principal     │
 │        ▼                                                                │
 │  AuthorizationFilter (authorizeHttpRequests rules)                      │
 │        │ anonymous on protected URL ───────► RestAuthenticationEntryPoint → 401 JSON
 │        │ authenticated but wrong role ─────► RestAccessDeniedHandler   → 403 JSON
 │        ▼                                                                │
 └────────┼────────────────────────────────────────────────────────────────┘
          ▼
 DispatcherServlet → Controller (@AuthenticationPrincipal AppUserPrincipal)
          ▼
 Service (every query scoped by principal.getId()) → Repository → DB
```

Login itself (`POST /api/auth/login`):

```
AuthController → AuthService.login
   → AuthenticationManager (ProviderManager)
       → DaoAuthenticationProvider
           1. CustomUserDetailsService.loadUserByUsername  (unknown user → dummy BCrypt check)
           2. pre-checks: locked? disabled?                (LockedException / DisabledException)
           3. BCrypt.matches(password, hash)               (BadCredentialsException)
   success → reset failed counter → JwtService.generateToken → 200 {token, tokenType, expiresIn, username}
   bad pwd → failedLoginAttempts++ (lock at max)          → 401 "Invalid username or password"
   locked  →                                              → 423 "Account locked, try again later"
```

## 2. Mechanisms

### Password storage – BCrypt (cost 12)
* `BCryptPasswordEncoder(12)`: 2^12 key-expansion rounds, roughly 250 ms per hash on a modern
  server CPU. Slow on purpose – an attacker with a stolen DB can only test a few guesses per
  second per core instead of billions with a fast hash like SHA-256.
* Each hash embeds a random 16-byte salt, so identical passwords produce different hashes and
  rainbow tables are useless.
* BCrypt only reads the first 72 bytes of input, which is why `RegisterRequest` caps passwords at 72.
* Password policy: 8–72 chars, at least one upper-case, lower-case letter and digit.

### JWT (jjwt 0.12, HS256)
* Claims: `sub` = username, `uid` = user id, `role`, `iss` = `expense-tracker`, `iat`, `exp`, random `jti`.
* Key: `Keys.hmacShaKeyFor(app.jwt.secret bytes)`. **Startup fails** if the secret is shorter
  than 32 bytes (256 bits) – a short HMAC secret can be brute-forced offline from any token.
  In production supply it via the `JWT_SECRET` environment variable, never commit it.
* Verification: `Jwts.parser().verifyWith(key).requireIssuer(..).build().parseSignedClaims(token)`
  checks signature and expiry; we additionally pin the algorithm to HS256. Unsigned (`alg: none`)
  tokens are rejected by `parseSignedClaims`.
* Expiry: `app.jwt.expiration-ms` (default 1 h). Tokens are not stored server-side.
* The filter re-loads the user from the DB on every request, so a disabled, locked or deleted
  account loses access immediately even though its token has not expired. It also checks that the
  token's `uid` matches the DB id (protects against a deleted username being re-registered).
* Invalid tokens are never answered by the filter itself – the request continues anonymously
  and the entry point produces a uniform 401. Public endpoints therefore keep working even if
  the client sends a stale token.

### Account lockout
* `failedLoginAttempts` is incremented on every wrong password for an existing user.
* When it reaches `app.security.max-failed-logins` (5), `lockedUntil = now + lock-duration-minutes` (15).
* `AppUserPrincipal.isAccountNonLocked()` is true when `lockedUntil` is null or in the past, so
  the lock expires automatically; the counter restarts after an expired lock and resets on success.
* While locked, `DaoAuthenticationProvider` rejects the login **before** checking the password, so
  guessing during the lock window is impossible.
* Error messages: always `"Invalid username or password"` (unknown user, wrong password, disabled
  account) – the only distinct message is `423 "Account locked, try again later"`.

### No user-enumeration via timing
`DaoAuthenticationProvider` (with `hideUserNotFoundExceptions=true`) converts "user not found"
into `BadCredentialsException` and still runs a BCrypt comparison against a dummy hash, so the
response time for "no such user" matches "wrong password".

### Rate limiting
`LoginRateLimitFilter` – a fixed-window counter in a `ConcurrentHashMap<clientIp, window>`,
10 requests/minute on `/api/auth/**`, returning `429` in the standard error format plus a
`Retry-After` header. It runs before the JWT filter and before any BCrypt work, so it also protects
the CPU from hash-flooding. Limitations: in-memory per instance (use Redis/Bucket4j when scaling
out); keyed on `getRemoteAddr()` – behind a reverse proxy set `server.forward-headers-strategy=native`
rather than trusting a client-supplied `X-Forwarded-For`.

### IDOR protection (Broken Object Level Authorization)
Controllers never accept a user id from the client. They take `@AuthenticationPrincipal
AppUserPrincipal principal` and pass `principal.getId()` to services, and every repository lookup is
scoped (`findByIdAndUserId`, `findByUserId...`). Requesting someone else's expense returns **404**,
not 403, so attackers cannot even confirm that the id exists.
Registration always sets `role = USER`; the role is never bound from the request (no mass assignment).

### CORS
Only origins listed in `app.cors.allowed-origins` (comma-separated, env `CORS_ORIGINS`) may call
`/api/**` from a browser. Methods GET/POST/PUT/DELETE/OPTIONS, headers `Authorization` and
`Content-Type`, `allowCredentials=false` (no cookies). Never `*` with credentials.

### Security headers / CSP
```
Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:;
                         font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self';
                         form-action 'self'; frame-ancestors 'none'
X-Frame-Options: DENY                      (clickjacking)
X-Content-Type-Options: nosniff
Strict-Transport-Security: max-age=31536000; includeSubDomains   (sent on HTTPS only)
Referrer-Policy: strict-origin-when-cross-origin
Permissions-Policy: geolocation=(), camera=(), microphone=(), payment=()
```
`script-src 'self'` without `'unsafe-inline'` means an injected `<script>` or `onclick=` attribute
will not execute. The frontend therefore has no inline scripts, and renders user data with
`textContent`, never `innerHTML`.

### CSRF disabled – why that is safe here
CSRF works because browsers automatically attach cookies to cross-site requests. This API
authenticates with a token that the SPA explicitly puts in the `Authorization` header; a
malicious site cannot read it (same-origin policy) or make the browser send it. No session
cookie exists (`SessionCreationPolicy.STATELESS`), so there is nothing to forge.
If the token ever moves into a cookie, CSRF protection must be turned back on.

### Errors
401/403/429 and login failures use the shared `ErrorResponse` JSON. Stack traces are never
returned (`server.error.include-stacktrace: never`, generic 500 handler). Passwords are never logged
(`toString()` of request DTOs masks them; `User`/`AppUserPrincipal` omit the hash).

## 3. OWASP Top 10 (2021) mapping

| # | Risk | Mitigation in this project |
|---|------|----------------------------|
| A01 | Broken Access Control | JWT required on all `/api/**`; `/api/admin/**` needs `ROLE_ADMIN`; every query scoped by `userId` (IDOR → 404); `anyRequest().denyAll()` default; role never set from request body |
| A02 | Cryptographic Failures | BCrypt(12) password hashes; HS256 JWT with ≥256-bit secret enforced at startup; HSTS; secrets from env vars |
| A03 | Injection | Spring Data JPA / parameterized JPQL only (no string-concatenated SQL); Bean Validation on all DTOs; strict CSP + `textContent` against XSS |
| A04 | Insecure Design | Account lockout, rate limiting, generic auth errors, short-lived tokens, 404 for foreign resources |
| A05 | Security Misconfiguration | Stateless config, form login/basic auth disabled, explicit CORS allow-list, security headers, no stack traces, H2 console disabled, `open-in-view: false` |
| A06 | Vulnerable & Outdated Components | Spring Boot 3.3.x managed BOM, jjwt 0.12.6; run `mvn versions:display-dependency-updates` / OWASP Dependency-Check in CI |
| A07 | Identification & Authentication Failures | Password policy, BCrypt, lockout after 5 failures, rate limit 10/min/IP, no user enumeration (message + timing), token expiry, disabled/locked users rejected on every request |
| A08 | Software & Data Integrity Failures | JWT signature + algorithm pinning + issuer check; tampered tokens rejected (see `JwtServiceTest`); Flyway-versioned schema |
| A09 | Security Logging & Monitoring Failures | Failed logins, lockouts and rate-limit hits logged at INFO/WARN with user id / IP (never passwords or tokens) |
| A10 | SSRF | The application makes no outbound requests based on user input |

## 4. Interview Q&A

**Q1. Why stateless (JWT) instead of server-side sessions?**
No session store is needed, so any instance can serve any request – horizontal scaling and
load balancing need no sticky sessions or shared Redis. The trade-off is that a token cannot be
"logged out" server-side before it expires; we reduce that with short expiry and a per-request DB
check of `enabled`/`lockedUntil`.

**Q2. JWT vs session – when would you pick sessions?**
Sessions (opaque id in an `HttpOnly` cookie) give instant revocation and keep nothing sensitive
on the client – great for a classic server-rendered web app. JWTs suit SPAs, mobile clients and
service-to-service calls where self-contained, verifiable claims avoid a lookup. A JWT is not
encrypted, only signed: never put secrets in it.

**Q3. Why is CSRF protection disabled?**
CSRF exploits ambient credentials – cookies the browser attaches automatically. Our token is
sent manually in the `Authorization` header and there is no session cookie, so a cross-site
form or image tag cannot carry it. If we switched to cookie-based tokens we would re-enable CSRF
(e.g. `CookieCsrfTokenRepository`) and set `SameSite`.

**Q4. Where should the browser store the JWT?**
Here: `sessionStorage` – cleared when the tab closes and not sent automatically (no CSRF), but
readable by JavaScript, so XSS would expose it; that's why the strict CSP and `textContent`
matter. `localStorage` is similar but persists. The most robust option is an `HttpOnly; Secure;
SameSite=Strict` cookie (invisible to JS) combined with CSRF protection, or an in-memory access
token plus a refresh token in an `HttpOnly` cookie.

**Q5. Why BCrypt, and why cost 12?**
BCrypt is salted and deliberately slow with a tunable work factor; each +1 doubles the time.
Cost 12 (~250 ms) is slow enough to make offline cracking expensive but fast enough for login
UX. Tune it so one hash takes ~100–500 ms on production hardware. Argon2id is the modern
alternative (memory-hard, resists GPUs better).

**Q6. 401 vs 403?**
401 Unauthorized = "I don't know who you are" (missing/invalid/expired token) – re-authenticate.
403 Forbidden = "I know who you are, but you may not do this" (USER calling an admin endpoint).
For other users' data we return 404 instead of 403 so we don't confirm the resource exists.

**Q7. How do you prevent username enumeration and brute force?**
Same message for unknown user and wrong password, plus a dummy BCrypt check so timing matches
(built into `DaoAuthenticationProvider`). Brute force is limited per account (lockout after 5
failures for 15 min) and per IP (10 auth requests/min). Trade-off: lockout can be abused to lock
someone out (DoS); rate limiting and CAPTCHA/exponential back-off soften that. Registration still
reports "username taken" – accepted for usability, mitigated by the rate limiter.

**Q8. What happens if a token is tampered with or the user is disabled?**
Changing any byte of header or payload invalidates the HMAC signature, so `parseSignedClaims`
throws and the filter leaves the request unauthenticated → 401. If the token is valid but the user
was disabled, locked or deleted, the DB lookup in the filter rejects it on the very next request.

**Q9. How would you add refresh tokens / logout? (future improvement)**
Issue a short-lived access token (5–15 min) and a long-lived, random, single-use refresh token
stored hashed in a `refresh_tokens` table and sent as an `HttpOnly` cookie restricted to
`/api/auth/refresh`. On refresh, rotate it (invalidate the old one; reuse of an old one revokes
the whole family – theft detection). Logout deletes the refresh token; for immediate access-token
revocation keep a small `jti` deny-list until expiry, or a per-user `tokenVersion` claim.

**Q10. How does the JWT filter fit in the chain, and why not throw from it?**
It is an `OncePerRequestFilter` registered before `UsernamePasswordAuthenticationFilter` (with
the rate limiter before it). It only *populates* the `SecurityContext`; authorization decisions
stay in `authorizeHttpRequests`, and the entry point is the single place that formats 401s. That
keeps public endpoints usable with stale tokens and avoids duplicated error handling.

**Q11. How would you scale the rate limiter?**
The in-memory map is per JVM. With several instances use a shared store (Redis + Bucket4j, or
the API gateway/ingress rate limiting) and make sure the client IP comes from a trusted proxy
header, not one the client can set.
