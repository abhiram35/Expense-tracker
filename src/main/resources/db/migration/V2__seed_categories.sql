-- V2: global category list (reference data). Runs exactly once under Flyway.
INSERT INTO categories (name, description) VALUES ('Food', 'Groceries, restaurants and coffee');
INSERT INTO categories (name, description) VALUES ('Transport', 'Public transport, fuel, taxi and parking');
INSERT INTO categories (name, description) VALUES ('Rent', 'Rent, mortgage and housing fees');
INSERT INTO categories (name, description) VALUES ('Utilities', 'Electricity, water, internet and phone');
INSERT INTO categories (name, description) VALUES ('Shopping', 'Clothes, electronics and household items');
INSERT INTO categories (name, description) VALUES ('Entertainment', 'Movies, games, subscriptions and events');
INSERT INTO categories (name, description) VALUES ('Health', 'Doctor, pharmacy and fitness');
INSERT INTO categories (name, description) VALUES ('Education', 'Courses, books and tuition');
INSERT INTO categories (name, description) VALUES ('Travel', 'Flights, hotels and holidays');
INSERT INTO categories (name, description) VALUES ('Other', 'Everything that does not fit elsewhere');
