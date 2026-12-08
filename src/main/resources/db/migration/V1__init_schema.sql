-- V1: initial schema. Portable across MySQL 8 and H2 (MODE=MySQL).
-- Rules: no ENGINE=, no UNSIGNED, no ON UPDATE CURRENT_TIMESTAMP, no inline INDEX clauses.
-- (MySQL 8 creates InnoDB tables by default, so ENGINE= is unnecessary.)

CREATE TABLE users (
    id                    BIGINT       NOT NULL AUTO_INCREMENT,
    username              VARCHAR(50)  NOT NULL,
    email                 VARCHAR(100) NOT NULL,
    password_hash         VARCHAR(100) NOT NULL,
    role                  VARCHAR(20)  NOT NULL DEFAULT 'USER',
    enabled               BOOLEAN      NOT NULL DEFAULT TRUE,
    failed_login_attempts INT          NOT NULL DEFAULT 0,
    locked_until          TIMESTAMP    NULL,
    created_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_users          PRIMARY KEY (id),
    CONSTRAINT uk_users_username UNIQUE (username),
    CONSTRAINT uk_users_email    UNIQUE (email),
    CONSTRAINT ck_users_role     CHECK (role IN ('USER', 'ADMIN')),
    CONSTRAINT ck_users_failed   CHECK (failed_login_attempts >= 0)
);

CREATE TABLE categories (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    name        VARCHAR(50)  NOT NULL,
    description VARCHAR(255) NULL,
    CONSTRAINT pk_categories      PRIMARY KEY (id),
    CONSTRAINT uk_categories_name UNIQUE (name)
);

CREATE TABLE expenses (
    id           BIGINT        NOT NULL AUTO_INCREMENT,
    user_id      BIGINT        NOT NULL,
    category_id  BIGINT        NOT NULL,
    amount       DECIMAL(12,2) NOT NULL,
    description  VARCHAR(255)  NULL,
    expense_date DATE          NOT NULL,
    created_at   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_expenses          PRIMARY KEY (id),
    CONSTRAINT fk_expenses_user     FOREIGN KEY (user_id)     REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_expenses_category FOREIGN KEY (category_id) REFERENCES categories (id),
    CONSTRAINT ck_expenses_amount   CHECK (amount > 0)
);

-- list/filter by date range, newest first (user_id equality, expense_date range + ordering)
CREATE INDEX idx_expenses_user_date ON expenses (user_id, expense_date);
-- category filter + per-category SUM for budget checks and reports
CREATE INDEX idx_expenses_user_category_date ON expenses (user_id, category_id, expense_date);
-- supports the FK to categories (RESTRICT check on category delete); user_id side is covered by the indexes above
CREATE INDEX idx_expenses_category ON expenses (category_id);

CREATE TABLE budgets (
    id           BIGINT        NOT NULL AUTO_INCREMENT,
    user_id      BIGINT        NOT NULL,
    category_id  BIGINT        NOT NULL,
    budget_year  INT           NOT NULL,
    budget_month INT           NOT NULL,
    limit_amount DECIMAL(12,2) NOT NULL,
    created_at   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_budgets          PRIMARY KEY (id),
    CONSTRAINT fk_budgets_user     FOREIGN KEY (user_id)     REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_budgets_category FOREIGN KEY (category_id) REFERENCES categories (id),
    CONSTRAINT uk_budgets_user_category_period UNIQUE (user_id, category_id, budget_year, budget_month),
    CONSTRAINT ck_budgets_month    CHECK (budget_month BETWEEN 1 AND 12),
    CONSTRAINT ck_budgets_limit    CHECK (limit_amount > 0)
);

-- supports the FK to categories; the unique key above already serves user_id-leading lookups
CREATE INDEX idx_budgets_category ON budgets (category_id);
