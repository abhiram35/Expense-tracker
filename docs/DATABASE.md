# Database design

Schema is owned by Flyway (`src/main/resources/db/migration`). Hibernate runs with `ddl-auto=validate`,
so it only checks that entities match the migrated schema and never changes it.
The SQL is portable: it runs on MySQL 8 (default) and H2 in `MODE=MySQL` (profile `h2`).

## ER diagram

```
+----------------+        1       N  +--------------------+  N       1  +----------------+
|     users      |-------------------|      expenses      |-------------|   categories   |
+----------------+  ON DELETE CASCADE+--------------------+  RESTRICT   +----------------+
| PK id          |                   | PK id              |             | PK id          |
| UK username    |                   | FK user_id         |             | UK name        |
| UK email       |                   | FK category_id     |             |    description |
|    password_hash|                  |    amount DEC(12,2)|             +----------------+
|    role        |                   |    description     |                     | 1
|    enabled     |                   |    expense_date    |                     |
|    failed_login_attempts           |    created_at      |                     | N
|    locked_until|                   |    updated_at      |             +--------------------+
|    created_at  |        1       N  +--------------------+             |      budgets       |
|    updated_at  |-------------------+  (same shape)  ................>| PK id              |
+----------------+  ON DELETE CASCADE                                  | FK user_id         |
                                                                       | FK category_id     |
                                                                       |    budget_year     |
                                                                       |    budget_month    |
                                                                       |    limit_amount    |
                                                                       |    created_at/updated_at
                                                                       | UK (user_id, category_id,
                                                                       |     budget_year, budget_month)
                                                                       +--------------------+
```

Cardinalities: a user has many expenses and many budgets; a category has many expenses and many budgets;
a budget is one limit per (user, category, month). Categories are a global, seeded reference list (V2).

## Constraints

| Constraint | Purpose |
|---|---|
| `uk_users_username`, `uk_users_email` | Duplicate registration is rejected by the DB even under a race (app maps it to 409). |
| `ck_users_role`, `ck_users_failed` | Role limited to the enum values; counter cannot go negative. |
| `ck_expenses_amount` (`amount > 0`) | Last line of defence behind bean validation. |
| `ck_budgets_month` (1..12), `ck_budgets_limit` (> 0) | Same idea for budgets. |
| `fk_expenses_user`, `fk_budgets_user` ON DELETE CASCADE | Deleting a user removes their private data (no orphans, GDPR-friendly). |
| `fk_expenses_category`, `fk_budgets_category` (RESTRICT) | A category in use cannot be deleted; history stays intact. |
| `uk_budgets_user_category_period` | One budget per user/category/month; enables race-safe upsert. |

CHECK constraints are enforced from MySQL 8.0.16 and by H2.

## Indexes and why they exist

| Index | Serves | Reason |
|---|---|---|
| `idx_expenses_user_date (user_id, expense_date)` | `findByUserIdAndExpenseDateBetween`, `findAllForUserBetween`, monthly/yearly reports | Equality on `user_id` then a range on `expense_date`. InnoDB appends the PK to every secondary index, so the index is effectively `(user_id, expense_date, id)` and `ORDER BY expense_date DESC, id DESC` is satisfied by a backward index scan, with no filesort. |
| `idx_expenses_user_category_date (user_id, category_id, expense_date)` | `findByUserIdAndCategoryIdAndExpenseDateBetween`, `sumForUserCategoryBetween` (budget check on every insert) | Equality, equality, range: the ideal column order. The SUM touches only the matching index range plus row lookups for `amount`. |
| `idx_expenses_category (category_id)` | FK `fk_expenses_category` | Without it, deleting or checking a category would scan all expenses. Also required by MySQL for FK enforcement (otherwise MySQL creates one implicitly). |
| `uk_budgets_user_category_period` | `findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth`, `findAllForUserMonth` | The unique key doubles as the lookup index; its `user_id` prefix serves the FK on `user_id`. |
| `idx_budgets_category (category_id)` | FK `fk_budgets_category` | Same reasoning as for expenses. |
| PK / unique on `users.username`, `categories.name` | login lookup, category lookup | Unique constraints create indexes automatically. |

Deliberately not indexed: `description`, `amount`, `created_at` (no query filters on them). Every extra index slows writes
and costs storage. `(user_id, expense_date)` is not a left prefix of the three-column index (category sits in between), so both are kept:
the two-column one serves the common unfiltered list/report path.
Possible future step if SUM becomes hot: extend the three-column index with `amount` to make it covering.

## Normalization notes

- 3NF: category data lives once in `categories`; expenses and budgets reference it by id. Totals and "spent" are NOT stored;
  they are computed from `expenses`, so they cannot drift out of sync.
- No premature denormalization: no cached monthly totals table. Revisit only if report queries show up in slow-query logs.
- `budget_year` / `budget_month` are two INT columns instead of a DATE: the natural key is "calendar month", and
  the unique key and the `BETWEEN 1 AND 12` check stay simple. Names avoid the reserved words `year`/`month`.
- Table is called `users` because `user` is reserved in several SQL dialects.
- `TIMESTAMP` columns are UTC (`hibernate.jdbc.time_zone=UTC`) mapped to `Instant`. Note MySQL `TIMESTAMP` range ends in 2038;
  switch to `DATETIME` in a later migration if far-future values (e.g. `locked_until`) are ever needed.
- Money: `DECIMAL(12,2)`, up to 9,999,999,999.99.

## Interview Q&A

**1. Why did you choose these two composite indexes on `expenses`, and why in that column order?**
Every query is scoped by `user_id` (equality), then filters a date range and optionally a category. Equality columns go first,
the range column last, so the whole predicate becomes one contiguous index range. For the category case
`(user_id, category_id, expense_date)` is used because category is also an equality. Sorting by `expense_date DESC, id DESC`
is free because the PK is appended to the index, so MySQL scans it backwards. Single-column indexes on `user_id` or
`expense_date` would be far less selective. The two indexes are not redundant: without a category filter, the two-column one avoids
skipping over category groups.

**2. What does ON DELETE CASCADE do here, and why not cascade from categories?**
Deleting a user deletes their expenses and budgets at the DB level, in one statement, with no orphan rows and no need to load
entities. Categories are shared reference data, so the FK is RESTRICT: deleting a category that has expenses fails
(`DataIntegrityViolationException` -> 409) instead of silently destroying other users' history. I did not use JPA
`CascadeType.REMOVE` for this because it would load every child row and delete them one by one.

**3. Why DECIMAL(12,2) and BigDecimal instead of DOUBLE for money?**
DOUBLE is binary floating point: 0.1 + 0.2 != 0.3, and errors accumulate in SUMs, which are exactly what reports and budget
checks do. DECIMAL is exact. `(12,2)` gives 10 integer digits, matching `@Digits(integer=10, fraction=2)` in the request DTO.
In Java I compare with `compareTo`, not `equals` (`2.0` vs `2.00`), and sum in the DB with `COALESCE(SUM(...), 0)`.

**4. What is the N+1 problem here and how is it avoided?**
Loading 100 expenses and then reading `expense.getCategory().getName()` on lazy associations issues 1 + 100 queries.
`findAllForUserBetween` and `findAllForUserMonth` use `JOIN FETCH` for the category; the paged finders use
`@EntityGraph(attributePaths = "category")`, which produces the same join while keeping `LIMIT` pagination in SQL.
Fetching a to-one association is safe with paging; fetching a collection would force in-memory pagination
(HHH000104), which is why the model avoids collections on the entities. `open-in-view=false` additionally makes
accidental lazy loading in the web layer fail fast.

**5. Why Flyway with `ddl-auto=validate` instead of `ddl-auto=update`?**
`update` never drops or renames, cannot do data migrations, differs per environment, and is not reviewable or repeatable.
Flyway gives versioned, immutable, code-reviewed SQL history that is the same in dev, CI and prod, and a checksum guards against
edits of applied scripts. `validate` then fails startup if an entity and the schema drift apart. Zero-downtime changes use
expand/contract: add nullable column, deploy, backfill in batches, enforce, remove the old one in a later version.

**6. How does the unique constraint on budgets support the upsert endpoint?**
`POST /api/budgets` means "set the limit for this user/category/month". The service looks up
`findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth` and updates or inserts. Two concurrent first-time requests could both see
"not found"; the unique key makes the second INSERT fail, so there are never two budgets for one month. The service catches the
`DataIntegrityViolationException` and retries as an update (or returns 409). A check-then-insert in application code alone would not be safe.

**7. How do you prevent one user reading another user's expenses?**
Ownership is part of the query: `findByIdAndUserId(id, userId)` returns empty for foreign rows, so the API answers 404 and does
not reveal that the id exists. Because `user_id` leads both expense indexes, the ownership predicate costs nothing extra.

**8. Why store `role` as a string, and why a CHECK instead of a MySQL ENUM?**
`@Enumerated(STRING)` survives reordering of enum constants (ORDINAL would silently remap roles). A VARCHAR plus
`CHECK (role IN (...))` is portable between MySQL and H2 and easy to extend with a migration, whereas native ENUM
requires an ALTER TABLE. The entity pins the JDBC type to VARCHAR so Hibernate 6 schema validation matches.
