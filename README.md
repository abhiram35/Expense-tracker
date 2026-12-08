# Expense Tracker — Spring Boot REST API

A secure personal expense tracker. Users register and log in (JWT), record expenses by category,
set monthly budgets per category, and get monthly/yearly reports built with Java Streams
(`Collectors.groupingBy`). Backend-heavy project: Spring Boot, Spring Security, JPA, Flyway, MySQL.

## Tech stack

| Layer      | Tech |
|------------|------|
| Language   | Java 17 |
| Framework  | Spring Boot 3.3 (Web, Data JPA, Security, Validation) |
| Security   | JWT (jjwt 0.12, HS256), BCrypt(12), account lockout, rate limiting, CORS, CSP |
| Database   | MySQL 8 (default), H2 in MySQL mode (`h2` profile), Flyway migrations |
| Frontend   | Plain HTML / CSS / vanilla JS (served by Spring Boot) |
| Tests      | JUnit 5, Mockito |

## Run it

**Option A — no MySQL needed (H2 in-memory):**
```bash
mvn spring-boot:run -Dspring-boot.run.profiles=h2
```

**Option B — MySQL:**
```bash
# MySQL running on localhost:3306; the database is created automatically
export DB_USERNAME=root DB_PASSWORD=yourpassword
export JWT_SECRET=$(openssl rand -base64 64)   # use a real secret outside dev
mvn spring-boot:run
```

Open http://localhost:8080 for the UI. Run tests with `mvn test`.

## API quick tour

```bash
# Register + login
curl -X POST localhost:8080/api/auth/register -H "Content-Type: application/json" \
  -d '{"username":"ravi","email":"ravi@example.com","password":"Secret123"}'
TOKEN=$(curl -s -X POST localhost:8080/api/auth/login -H "Content-Type: application/json" \
  -d '{"username":"ravi","password":"Secret123"}' | sed 's/.*"token":"\([^"]*\)".*/\1/')

# Set a budget, add an expense, get the monthly report
curl -X POST localhost:8080/api/budgets -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"categoryId":1,"year":2026,"month":12,"limitAmount":5000}'
curl -X POST localhost:8080/api/expenses -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"amount":450.50,"categoryId":1,"description":"Groceries","expenseDate":"2026-12-05"}'
curl "localhost:8080/api/reports/monthly?year=2026&month=12" -H "Authorization: Bearer $TOKEN"
```

Full endpoint table: [docs/BACKEND.md](docs/BACKEND.md).

## Project structure

```
src/main/java/com/expensetracker
├── config/        SecurityConfig (filter chain, CORS, security headers)
├── security/      JWT service + filter, rate limiter, UserDetails, 401/403 handlers
├── controller/    REST controllers (auth, expenses, budgets, reports, categories)
├── service/       Business logic, @Transactional, groupingBy reports, budget checks
├── repository/    Spring Data JPA repositories (+ JOIN FETCH queries)
├── entity/        JPA entities (User, Category, Expense, Budget)
├── dto/           Request/response records with validation
└── exception/     Custom exceptions + global exception handler
src/main/resources
├── db/migration/  Flyway SQL (schema, constraints, indexes, seed categories)
└── static/        Simple frontend
docs/              DATABASE.md, BACKEND.md, SECURITY.md — design notes + interview Q&A
```

## Key design points (talk about these in the interview)

- **Layered architecture:** Controller → Service → Repository, with DTOs so entities are never exposed.
- **Database:** schema owned by Flyway (Hibernate only `validate`s it); FK constraints, CHECK
  constraints, a unique key that powers the budget upsert, composite indexes on `(user_id, expense_date)`;
  money stored as `DECIMAL(12,2)` / `BigDecimal`, never `double`.
- **Security:** stateless JWT auth, BCrypt hashing, lockout after 5 failed logins, rate limit on auth
  endpoints, generic login errors (no username enumeration), every query scoped by the logged-in user's
  id (prevents IDOR — someone else's expense returns 404), CSP and other security headers.
- **Java 8+ features:** streams, `Collectors.groupingBy`, records, `Optional`, `LocalDate`/`YearMonth`.
- **Error handling:** one JSON error format for everything via `@RestControllerAdvice`.

## Possible improvements

Refresh tokens, email verification, CSV export, recurring expenses, Docker Compose with MySQL,
integration tests with Testcontainers, Redis-backed rate limiting for multiple instances.
