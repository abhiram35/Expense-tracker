# Expense Tracker – Shared Contract (all agents MUST follow this exactly)

Stack: Java 17, Spring Boot 3.3.5, Spring Data JPA (Hibernate 6), Spring Security 6, jjwt 0.12.6,
Flyway, MySQL 8 (default) / H2 in MySQL mode (profile `h2`), Jakarta Validation.
Base package: `com.expensetracker`. Project root: `/home/claude/expense-tracker`.
NOTE: Maven Central is NOT reachable in this workspace, so code cannot be compiled here.
Write carefully against the real Spring Boot 3.3 / jjwt 0.12 APIs (jakarta.* imports, no javax.*).
Do NOT use Lombok (not in pom). Write plain getters/setters/constructors.

Already exists (do not rewrite): `pom.xml`, `application.yml`, `application-h2.yml`,
`ExpenseTrackerApplication.java`, `exception/ResourceNotFoundException` (404),
`exception/BadRequestException` (400), `exception/DuplicateResourceException` (409) –
each has a single `(String message)` constructor.

## 1. Database (owner: DATABASE agent)

Flyway migrations in `src/main/resources/db/migration/` (`V1__init_schema.sql`, `V2__seed_categories.sql`, ...).
SQL must run on BOTH MySQL 8 and H2 (MODE=MySQL): use BIGINT AUTO_INCREMENT, VARCHAR, DECIMAL(12,2),
DATE, TIMESTAMP, INT, BOOLEAN; no MySQL-only syntax like ENGINE=, unsigned, ON UPDATE CURRENT_TIMESTAMP.

Tables (snake_case columns):
- `users`: id, username VARCHAR(50) UNIQUE NOT NULL, email VARCHAR(100) UNIQUE NOT NULL,
  password_hash VARCHAR(100) NOT NULL, role VARCHAR(20) NOT NULL DEFAULT 'USER',
  enabled BOOLEAN NOT NULL DEFAULT TRUE, failed_login_attempts INT NOT NULL DEFAULT 0,
  locked_until TIMESTAMP NULL, created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL
- `categories`: id, name VARCHAR(50) UNIQUE NOT NULL, description VARCHAR(255) NULL
  (global list, seeded: Food, Transport, Rent, Utilities, Shopping, Entertainment, Health, Education, Travel, Other)
- `expenses`: id, user_id FK→users ON DELETE CASCADE, category_id FK→categories, amount DECIMAL(12,2) NOT NULL
  CHECK (amount > 0), description VARCHAR(255) NULL, expense_date DATE NOT NULL, created_at, updated_at
  Indexes: (user_id, expense_date), (user_id, category_id, expense_date)
- `budgets`: id, user_id FK→users ON DELETE CASCADE, category_id FK→categories, budget_year INT NOT NULL,
  budget_month INT NOT NULL CHECK (budget_month BETWEEN 1 AND 12), limit_amount DECIMAL(12,2) NOT NULL CHECK (limit_amount > 0),
  created_at, updated_at. UNIQUE (user_id, category_id, budget_year, budget_month)

JPA entities in `com.expensetracker.entity` (Long ids, `@GeneratedValue(strategy = IDENTITY)`):
- `Role` enum: `USER, ADMIN` (stored with `@Enumerated(EnumType.STRING)`)
- `User`: id, username, email, passwordHash, role, enabled, failedLoginAttempts (int), lockedUntil (Instant),
  createdAt (Instant), updatedAt (Instant). Timestamps set in `@PrePersist`/`@PreUpdate`.
- `Category`: id, name, description
- `Expense`: id, user (`@ManyToOne(fetch = LAZY)`), category (`@ManyToOne(fetch = LAZY)`), amount (BigDecimal),
  description, expenseDate (LocalDate), createdAt, updatedAt (Instant)
- `Budget`: id, user (LAZY), category (LAZY), budgetYear (int, column budget_year), budgetMonth (int, column budget_month),
  limitAmount (BigDecimal), createdAt, updatedAt
All entities: public no-arg constructor + standard getters/setters.

Repositories in `com.expensetracker.repository` (extend `JpaRepository<X, Long>`), exact signatures:
- `UserRepository`: `Optional<User> findByUsername(String)`, `boolean existsByUsername(String)`, `boolean existsByEmail(String)`
- `CategoryRepository`: `List<Category> findAllByOrderByNameAsc()`, `Optional<Category> findByNameIgnoreCase(String)`
- `ExpenseRepository`:
  - `Optional<Expense> findByIdAndUserId(Long id, Long userId)`
  - `Page<Expense> findByUserIdAndExpenseDateBetween(Long userId, LocalDate from, LocalDate to, Pageable p)`
  - `Page<Expense> findByUserIdAndCategoryIdAndExpenseDateBetween(Long userId, Long categoryId, LocalDate from, LocalDate to, Pageable p)`
  - `List<Expense> findAllForUserBetween(Long userId, LocalDate from, LocalDate to)` – `@Query` with
    `JOIN FETCH e.category` (avoid N+1), ordered by expenseDate
  - `BigDecimal sumForUserCategoryBetween(Long userId, Long categoryId, LocalDate from, LocalDate to)` –
    `@Query` with `COALESCE(SUM(e.amount), 0)`
- `BudgetRepository`:
  - `Optional<Budget> findByIdAndUserId(Long id, Long userId)`
  - `Optional<Budget> findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(Long userId, Long categoryId, int year, int month)`
  - `List<Budget> findAllForUserMonth(Long userId, int year, int month)` – `@Query` with `JOIN FETCH b.category`

## 2. Security (owner: SECURITY agent) – package `com.expensetracker.security` (+ `config` for SecurityConfig)

- `AppUserPrincipal implements UserDetails`: wraps id, username, passwordHash, role, enabled, lockedUntil;
  method `Long getId()`. `isAccountNonLocked()` = lockedUntil null or in the past.
- `CustomUserDetailsService implements UserDetailsService`.
- `JwtService`: generate/validate HS256 tokens with jjwt 0.12 API (`Jwts.builder().subject()...signWith(key)`,
  `Jwts.parser().verifyWith(key).build().parseSignedClaims(token)`), secret from `app.jwt.secret`, expiry `app.jwt.expiration-ms`.
  Claims: sub=username, uid=userId, role.
- `JwtAuthenticationFilter extends OncePerRequestFilter`.
- JSON 401/403 handlers (`AuthenticationEntryPoint`, `AccessDeniedHandler`) using the error format in §4.
- `config/SecurityConfig`: stateless, CSRF disabled (JWT in header, no cookies), BCrypt (strength 12),
  CORS from `app.cors.allowed-origins`, security headers (CSP, frame-options DENY, HSTS, referrer policy).
  Public: `POST /api/auth/register`, `POST /api/auth/login`, static frontend (`/`, `/index.html`, `/css/**`, `/js/**`, `/favicon.ico`), `/error`.
  Everything under `/api/**` else requires authentication. `/api/admin/**` requires role ADMIN.
- Login protection: increment `failedLoginAttempts` on bad password; after `app.security.max-failed-logins`
  set `lockedUntil = now + lock-duration-minutes`; reset on success. Generic error message
  ("Invalid username or password") – never reveal whether the username exists.
- Simple in-memory rate limiter on `/api/auth/**` (e.g. 10 requests/minute per IP) → 429 JSON.
- `controller/AuthController` + `service/AuthService` (security agent owns these two files):
  - `POST /api/auth/register` body `RegisterRequest{username (3–50, ^[a-zA-Z0-9_]+$), email (@Email), password (8–72, must contain upper, lower, digit)}`
    → 201 `UserResponse{id, username, email, role, createdAt}`; duplicate → `DuplicateResourceException`
  - `POST /api/auth/login` body `LoginRequest{username, password}` → 200 `AuthResponse{token, tokenType:"Bearer", expiresIn (seconds), username}`
  - `GET /api/users/me` → `UserResponse`
  Security agent writes these DTOs in `com.expensetracker.dto.auth`.

Controllers get the current user with `@AuthenticationPrincipal AppUserPrincipal principal` and pass
`principal.getId()` to services. EVERY expense/budget lookup must be scoped by userId (prevents IDOR):
a resource owned by someone else returns 404, not 403.

## 3. Backend (owner: BACKEND agent)

DTOs (`com.expensetracker.dto`) – Java records with Jakarta validation:
- `ExpenseRequest(@NotNull @DecimalMin("0.01") @Digits(integer=10,fraction=2) BigDecimal amount, @NotNull Long categoryId,
   @Size(max=255) String description, @NotNull @PastOrPresent LocalDate expenseDate)`
- `ExpenseResponse(Long id, BigDecimal amount, Long categoryId, String categoryName, String description, LocalDate expenseDate, String budgetWarning)`
  (`budgetWarning` null unless this expense pushed the category over its budget for that month)
- `BudgetRequest(@NotNull Long categoryId, @Min(2000) @Max(2100) int year, @Min(1) @Max(12) int month, @NotNull @DecimalMin("0.01") BigDecimal limitAmount)`
- `BudgetResponse(Long id, Long categoryId, String categoryName, int year, int month, BigDecimal limitAmount, BigDecimal spent, BigDecimal remaining, boolean exceeded)`
- `CategoryResponse(Long id, String name, String description)`
- `CategorySummary(Long categoryId, String categoryName, BigDecimal total, BigDecimal budget, BigDecimal remaining, boolean exceeded, long count)` (budget/remaining null when no budget)
- `MonthlyReport(int year, int month, BigDecimal total, long expenseCount, List<CategorySummary> byCategory)`
- `YearlyReport(int year, BigDecimal total, Map<Integer, BigDecimal> monthlyTotals)` (all 12 months present, 0 when none)
- `PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages)`
- `ErrorResponse` – see §4.

Services (`com.expensetracker.service`): `CategoryService`, `ExpenseService`, `BudgetService`, `ReportService`.
`@Transactional` on writes, `@Transactional(readOnly = true)` on reads. Report aggregation MUST use Java streams
with `Collectors.groupingBy` (+ `Collectors.reducing`/`mapping`) on `findAllForUserBetween` results, and
`YearMonth`/`LocalDate` for date ranges.

Endpoints (all JSON, all require JWT):
- `GET /api/categories`
- `POST /api/expenses` → 201; `GET /api/expenses/{id}`; `PUT /api/expenses/{id}`; `DELETE /api/expenses/{id}` → 204
- `GET /api/expenses?from=yyyy-MM-dd&to=yyyy-MM-dd&categoryId=&page=0&size=20` (defaults: current month; size max 100;
  sorted expenseDate desc, id desc; from > to → 400) → `PageResponse<ExpenseResponse>`
- `POST /api/budgets` (upsert by user+category+year+month) → 200 `BudgetResponse`; `GET /api/budgets?year=&month=` (default current);
  `DELETE /api/budgets/{id}` → 204
- `GET /api/reports/monthly?year=&month=` → `MonthlyReport` (default current month)
- `GET /api/reports/yearly?year=` → `YearlyReport`

`exception/GlobalExceptionHandler` (`@RestControllerAdvice`): ResourceNotFound→404, BadRequest→400,
DuplicateResource→409, `MethodArgumentNotValidException`→400 with fieldErrors, `ConstraintViolationException`→400,
`MethodArgumentTypeMismatchException`/`HttpMessageNotReadableException`→400, `DataIntegrityViolationException`→409,
anything else→500 with generic message (log the real one, never leak stack traces).

## 4. Error format (everyone)
```json
{ "timestamp": "2026-12-08T10:00:00Z", "status": 400, "error": "Bad Request",
  "message": "Validation failed", "path": "/api/expenses", "fieldErrors": { "amount": "must be greater than or equal to 0.01" } }
```
Class: `com.expensetracker.dto.ErrorResponse` record `(Instant timestamp, int status, String error, String message, String path, Map<String,String> fieldErrors)`
— BACKEND agent creates it; SECURITY agent uses it (same constructor) for 401/403/429.

## 5. Frontend (owner: FRONTEND agent) – plain HTML/CSS/JS, no build step
`src/main/resources/static/index.html`, `static/css/style.css`, `static/js/app.js`. No inline scripts/handlers
(CSP: `script-src 'self'`). Store token in `sessionStorage`. Use `textContent` (never `innerHTML` with user data).
Screens: login/register, dashboard (month picker, total, per-category table with budget bars), add/edit expense form,
expense list with filters + pagination, budgets form. Simple, clean, responsive; no frameworks.
