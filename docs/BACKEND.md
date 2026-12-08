# Backend layer guide

## 1. Layers

```
HTTP request
   |
   v
+-----------------------------+   JWT filter (security/) puts AppUserPrincipal in the SecurityContext
| Controller  (controller/)   |   - binds JSON/params, @Valid / @Validated, picks userId from the principal
+-----------------------------+   - returns DTO records + HTTP status, NO business logic
   |  userId + DTOs
   v
+-----------------------------+
| Service     (service/)      |   - business rules, @Transactional, ownership checks (userId scoping),
+-----------------------------+     BigDecimal math, report aggregation
   |  entities
   v
+-----------------------------+
| Repository  (repository/)   |   - Spring Data JPA interfaces, derived + @Query methods
+-----------------------------+
   |
   v
 MySQL 8 / H2  (schema owned by Flyway)

Cross-cutting: GlobalExceptionHandler (@RestControllerAdvice) turns every exception into ErrorResponse JSON.
```

Rules that hold everywhere:

- Controllers never touch repositories or entities; services never return entities (only DTO records).
- The user id comes from the JWT principal, never from the request body or URL.
- Every expense/budget lookup is `...AndUserId(...)`. Someone else's row is a 404, not a 403, so ids cannot be probed (IDOR).
- Money is `BigDecimal`, always `setScale(2, RoundingMode.HALF_UP)`.

## 2. Endpoints

All endpoints need `Authorization: Bearer <token>` (get one from `POST /api/auth/login`).
`TOKEN` below is a shell variable holding that token.

| Method | Path | Success | Notes |
|--------|------|---------|-------|
| GET | `/api/categories` | 200 `CategoryResponse[]` | global list, ordered by name |
| POST | `/api/expenses` | 201 `ExpenseResponse` + `Location` | `budgetWarning` set when category is over budget |
| GET | `/api/expenses/{id}` | 200 `ExpenseResponse` | 404 if not yours |
| PUT | `/api/expenses/{id}` | 200 `ExpenseResponse` | full replace |
| DELETE | `/api/expenses/{id}` | 204 | 404 if not yours |
| GET | `/api/expenses?from&to&categoryId&page&size` | 200 `PageResponse<ExpenseResponse>` | default current month, size 1..100 (capped), newest first, `from > to` -> 400 |
| POST | `/api/budgets` | 200 `BudgetResponse` | upsert by user+category+year+month |
| GET | `/api/budgets?year&month` | 200 `BudgetResponse[]` | default current month |
| DELETE | `/api/budgets/{id}` | 204 | 404 if not yours |
| GET | `/api/reports/monthly?year&month` | 200 `MonthlyReport` | default current month |
| GET | `/api/reports/yearly?year` | 200 `YearlyReport` | all 12 months present |

### Sample requests

Create an expense:

```bash
curl -s -X POST http://localhost:8080/api/expenses \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"amount": 45.90, "categoryId": 1, "description": "Groceries", "expenseDate": "2026-12-05"}'
```
```json
{ "id": 42, "amount": 45.90, "categoryId": 1, "categoryName": "Food",
  "description": "Groceries", "expenseDate": "2026-12-05",
  "budgetWarning": "Budget exceeded for Food in 2026-12: spent 120.40 of 100.00" }
```
`budgetWarning` is `null` when there is no budget or the category is within it.

List with filters and paging:

```bash
curl -s "http://localhost:8080/api/expenses?from=2026-12-01&to=2026-12-31&categoryId=1&page=0&size=20" \
  -H "Authorization: Bearer $TOKEN"
```
```json
{ "content": [ { "id": 42, "amount": 45.90, "categoryId": 1, "categoryName": "Food",
                 "description": "Groceries", "expenseDate": "2026-12-05", "budgetWarning": null } ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1 }
```

Set a budget (upsert):

```bash
curl -s -X POST http://localhost:8080/api/budgets \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"categoryId": 1, "year": 2026, "month": 12, "limitAmount": 100.00}'
```
```json
{ "id": 7, "categoryId": 1, "categoryName": "Food", "year": 2026, "month": 12,
  "limitAmount": 100.00, "spent": 120.40, "remaining": -20.40, "exceeded": true }
```

Monthly report:

```bash
curl -s "http://localhost:8080/api/reports/monthly?year=2026&month=12" -H "Authorization: Bearer $TOKEN"
```
```json
{ "year": 2026, "month": 12, "total": 170.40, "expenseCount": 4,
  "byCategory": [
    { "categoryId": 1, "categoryName": "Food", "total": 120.40, "budget": 100.00,
      "remaining": -20.40, "exceeded": true, "count": 3 },
    { "categoryId": 2, "categoryName": "Transport", "total": 50.00, "budget": null,
      "remaining": null, "exceeded": false, "count": 1 } ] }
```

Yearly report:

```bash
curl -s "http://localhost:8080/api/reports/yearly?year=2026" -H "Authorization: Bearer $TOKEN"
```
```json
{ "year": 2026, "total": 170.40,
  "monthlyTotals": { "1": 0.00, "2": 0.00, "3": 0.00, "4": 0.00, "5": 0.00, "6": 0.00,
                     "7": 0.00, "8": 0.00, "9": 0.00, "10": 0.00, "11": 0.00, "12": 170.40 } }
```

### Errors (one format everywhere)

```bash
curl -s -X POST http://localhost:8080/api/expenses -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" -d '{"amount": 0, "categoryId": 1, "expenseDate": "2026-12-05"}'
```
```json
{ "timestamp": "2026-12-08T10:00:00Z", "status": 400, "error": "Bad Request",
  "message": "Validation failed", "path": "/api/expenses",
  "fieldErrors": { "amount": "must be greater than or equal to 0.01" } }
```

| Situation | Status |
|-----------|--------|
| Bean validation on body (`MethodArgumentNotValidException`), param constraints (`ConstraintViolationException`), bad JSON / bad param type, `BadRequestException` (e.g. `from > to`) | 400 |
| Resource missing or owned by someone else, unknown category id | 404 |
| `DuplicateResourceException`, `DataIntegrityViolationException` | 409 |
| Anything unexpected (real cause logged, generic message returned) | 500 |

## 3. How the report aggregation works

`ReportService.monthly` runs **one** query (`findAllForUserBetween`, which `JOIN FETCH`es the category, so
there is no N+1) and aggregates in memory:

```java
Map<CategoryKey, CategoryTotals> totalsByCategory = expenses.stream().collect(
    Collectors.groupingBy(
        e -> new CategoryKey(e.getCategory().getId(), e.getCategory().getName()),   // 1. classifier
        LinkedHashMap::new,                                                          // 2. map factory
        Collectors.teeing(                                                           // 3. downstream
            Collectors.mapping(Expense::getAmount,                                   //    a) amounts ...
                Collectors.reducing(BigDecimal.ZERO, BigDecimal::add)),              //       ... summed
            Collectors.counting(),                                                   //    b) how many
            (sum, n) -> new CategoryTotals(sum, n))));
```

1. The classifier maps each expense to a key. `CategoryKey` is a private record, so equals/hashCode are
   value based and two expenses of the same category land in the same bucket (entity identity would not be reliable).
2. `LinkedHashMap::new` is just the map implementation.
3. The downstream collector is applied to the expenses of each bucket: `mapping` extracts the amount,
   `reducing(ZERO, add)` sums it (identity + associative operator, safe for `BigDecimal`), and `teeing`
   runs that and `counting()` in the same pass and merges the two results.

Then budgets of the month are turned into `Map<categoryId, Budget>` with `Collectors.toMap`, each bucket is
turned into a `CategorySummary` (`remaining = budget - total`, `exceeded = total > budget`), and the list is
sorted by total descending. Budgeted categories with no spending are added with a zero total so the dashboard
can still draw their budget bar. `yearly` uses the same idea with `groupingBy(e -> e.getExpenseDate().getMonthValue(), mapping + reducing)`
and then fills the missing months with `0.00`.

Why in Java and not SQL `GROUP BY`? The data set per user per period is small, the code is easy to unit-test
with plain objects (no database), and both reports share one query. For millions of rows per user you would
push the aggregation into a `GROUP BY` query instead.

## 4. Interview Q&A

**Q1. Why are DTOs Java records and not classes?**
Records are immutable, final, and generate constructor, accessors, `equals`, `hashCode`, `toString`. A DTO is
just data, so this removes boilerplate (no Lombok needed) and prevents accidental mutation. Jackson 2.12+ and
Hibernate Validator both support records (constraints on components, `@Valid` on the parameter). Entities stay
classes because JPA needs a no-arg constructor, mutability and proxies.

**Q2. What does `@Transactional(readOnly = true)` do?**
It marks the transaction as read-only: Hibernate skips dirty checking/flush on the session (less CPU and
memory), and some drivers/pools can route it to a replica or apply optimisations. It also documents intent
and guards against accidental writes. Writes get plain `@Transactional` so the whole use-case (e.g. save the
expense and then read the sum for the budget warning) is atomic and sees its own changes. Because
`spring.jpa.open-in-view=false`, lazy associations (like `expense.category`) can only be read inside the
service transaction, which is why DTO mapping happens in the service.

**Q3. Why `BigDecimal` for money, and what is the scale/rounding rule?**
`double` cannot represent 0.1 exactly, so sums drift. `BigDecimal` is exact decimal arithmetic. The DB column is
`DECIMAL(12,2)`, so every value is normalised with `setScale(2, RoundingMode.HALF_UP)`. Compare with
`compareTo`, never `equals` (`2.0` and `2.00` are not `equals`). Always build from a `String` or use
`valueOf`, never `new BigDecimal(double)`.

**Q4. How is pagination done and why cap the size?**
The controller accepts `page` and `size`; the service builds a `PageRequest` with a fixed sort
(`expenseDate desc, id desc`, the id makes ordering deterministic when dates tie) and clamps the size to
1..100. Without the cap a client could request `size=1000000` and load the whole table into memory (DoS).
Spring Data runs a `LIMIT/OFFSET` query plus a `COUNT`. The result is mapped into our own `PageResponse`
record so the JSON shape does not depend on Spring's `PageImpl` internals. For very deep paging, keyset
pagination is faster than OFFSET.

**Q5. How does validation work, and where?**
Two levels. Request bodies: Jakarta annotations on the record components (`@NotNull`, `@DecimalMin`,
`@Digits`, `@PastOrPresent`, `@Size`) plus `@Valid @RequestBody` give a `MethodArgumentNotValidException`
before the controller body runs. Query/path parameters: `@Validated` on the controller class + constraints on
parameters (`@Min`, `@Max`) give a `ConstraintViolationException`. Rules that need the database or several
fields (category exists, `from <= to`) live in the service and throw `ResourceNotFoundException` /
`BadRequestException`. Never trust only client-side validation.

**Q6. How does global exception handling work?**
One `@RestControllerAdvice` maps exceptions to the shared `ErrorResponse` record (timestamp, status, error,
message, path, optional fieldErrors). Domain exceptions map to 404/400/409; validation errors list each
field; `DataIntegrityViolationException` becomes 409 without leaking SQL; the catch-all returns a generic 500
and logs the real exception with stack trace (never to the client). It extends
`ResponseEntityExceptionHandler` so framework errors (405, 415, missing parameter, unknown path) keep their
correct status and use the same JSON format. Security exceptions are re-thrown so Spring Security's
handlers return 401/403.

**Q7. How do you prevent IDOR (insecure direct object reference)?**
The user id is taken from the authenticated principal, and every query includes it
(`findByIdAndUserId`). A foreign id is simply "not found", so the response is the same as for an id that does
not exist and an attacker learns nothing. There is no code path that loads an expense by id alone. Unit tests
assert that update/delete on another user's id throw `ResourceNotFoundException` and never call `save`/`delete`.

**Q8. Why constructor injection and why `@Transactional` on the service, not the controller?**
Constructor injection makes dependencies explicit and final, lets you instantiate the class in a plain unit
test with mocks (`new ExpenseService(...)`), and fails fast when something is missing. The transaction
boundary belongs to the use-case, i.e. the service, so it is independent of how it is called (HTTP, test,
scheduler) and so the controller stays thin. Note that `@Transactional` works through a proxy, so a call from
one method to another method of the same class (self-invocation) does not start a new transaction.
