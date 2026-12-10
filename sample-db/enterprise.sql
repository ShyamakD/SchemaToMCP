-- Large sample schema for stress-testing SchemaToMCP: 48 tables across HR, auth, catalog,
-- inventory, sales, payments, logistics, support, marketing and audit.
-- Covers: composite keys, self-references, many-to-many joins, a table without a primary key,
-- enums, uuid, jsonb, arrays, inet, bytea, interval, sensitive columns and ~200k seeded rows.

CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TYPE order_status    AS ENUM ('draft', 'placed', 'paid', 'shipped', 'delivered', 'cancelled');
CREATE TYPE ticket_priority AS ENUM ('low', 'normal', 'high', 'urgent');
CREATE TYPE leave_kind      AS ENUM ('vacation', 'sick', 'parental', 'unpaid');
CREATE TYPE shipment_state  AS ENUM ('label_created', 'in_transit', 'out_for_delivery', 'delivered', 'lost');

-- ---------------------------------------------------------------- organisation (6)
CREATE TABLE regions (
    id    SERIAL PRIMARY KEY,
    code  VARCHAR(8)  NOT NULL UNIQUE,
    name  VARCHAR(80) NOT NULL
);
COMMENT ON TABLE regions IS 'Sales regions (EMEA, APAC, ...).';

CREATE TABLE countries (
    iso_code   CHAR(2) PRIMARY KEY,
    name       VARCHAR(80) NOT NULL,
    region_id  INT NOT NULL REFERENCES regions(id),
    currency   CHAR(3) NOT NULL
);

CREATE TABLE offices (
    id           SERIAL PRIMARY KEY,
    name         VARCHAR(100) NOT NULL,
    country_code CHAR(2) NOT NULL REFERENCES countries(iso_code),
    city         VARCHAR(80) NOT NULL,
    opened_on    DATE NOT NULL
);

CREATE TABLE departments (
    id         SERIAL PRIMARY KEY,
    name       VARCHAR(80) NOT NULL UNIQUE,
    cost_code  VARCHAR(12) NOT NULL UNIQUE,
    office_id  INT REFERENCES offices(id)
);

CREATE TABLE job_titles (
    id         SERIAL PRIMARY KEY,
    title      VARCHAR(80) NOT NULL UNIQUE,
    grade      SMALLINT NOT NULL CHECK (grade BETWEEN 1 AND 10)
);

CREATE TABLE employees (
    id             BIGSERIAL PRIMARY KEY,
    employee_no    VARCHAR(12) NOT NULL UNIQUE,
    first_name     VARCHAR(60) NOT NULL,
    last_name      VARCHAR(60) NOT NULL,
    email          VARCHAR(160) NOT NULL UNIQUE,
    department_id  INT NOT NULL REFERENCES departments(id),
    job_title_id   INT NOT NULL REFERENCES job_titles(id),
    manager_id     BIGINT REFERENCES employees(id),
    hired_on       DATE NOT NULL,
    salary         NUMERIC(12,2) NOT NULL,
    ssn            VARCHAR(11),
    is_active      BOOLEAN NOT NULL DEFAULT true
);
CREATE INDEX idx_employees_department ON employees(department_id);
CREATE INDEX idx_employees_manager ON employees(manager_id);
COMMENT ON TABLE employees IS 'Staff; manager_id points at another employee.';

-- ---------------------------------------------------------------- HR (4)
CREATE TABLE payroll_runs (
    id          SERIAL PRIMARY KEY,
    period      DATE NOT NULL UNIQUE,
    run_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    total_gross NUMERIC(14,2) NOT NULL
);

CREATE TABLE payslips (
    payroll_run_id INT NOT NULL REFERENCES payroll_runs(id),
    employee_id    BIGINT NOT NULL REFERENCES employees(id),
    gross          NUMERIC(12,2) NOT NULL,
    tax            NUMERIC(12,2) NOT NULL,
    net            NUMERIC(12,2) NOT NULL,
    PRIMARY KEY (payroll_run_id, employee_id)
);

CREATE TABLE leave_requests (
    id           BIGSERIAL PRIMARY KEY,
    employee_id  BIGINT NOT NULL REFERENCES employees(id),
    kind         leave_kind NOT NULL,
    starts_on    DATE NOT NULL,
    ends_on      DATE NOT NULL,
    approved     BOOLEAN,
    CHECK (ends_on >= starts_on)
);
CREATE INDEX idx_leave_employee ON leave_requests(employee_id);

CREATE TABLE performance_reviews (
    id           BIGSERIAL PRIMARY KEY,
    employee_id  BIGINT NOT NULL REFERENCES employees(id),
    reviewer_id  BIGINT NOT NULL REFERENCES employees(id),
    year         SMALLINT NOT NULL,
    rating       SMALLINT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    notes        TEXT,
    UNIQUE (employee_id, year)
);

-- ---------------------------------------------------------------- auth (4)
CREATE TABLE users (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    username       VARCHAR(60) NOT NULL UNIQUE,
    email          VARCHAR(160) NOT NULL UNIQUE,
    password_hash  TEXT NOT NULL,
    password_salt  TEXT NOT NULL,
    last_login_ip  INET,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE roles (
    id          SERIAL PRIMARY KEY,
    name        VARCHAR(40) NOT NULL UNIQUE,
    permissions TEXT[] NOT NULL DEFAULT '{}'
);

CREATE TABLE user_roles (
    user_id    UUID NOT NULL REFERENCES users(id),
    role_id    INT NOT NULL REFERENCES roles(id),
    granted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE api_keys (
    id          BIGSERIAL PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users(id),
    label       VARCHAR(60) NOT NULL,
    api_key     TEXT NOT NULL UNIQUE,
    expires_at  TIMESTAMPTZ
);

-- ---------------------------------------------------------------- catalog (6)
CREATE TABLE brands (
    id       SERIAL PRIMARY KEY,
    name     VARCHAR(80) NOT NULL UNIQUE,
    website  VARCHAR(200)
);

CREATE TABLE categories (
    id         SERIAL PRIMARY KEY,
    parent_id  INT REFERENCES categories(id),
    slug       VARCHAR(80) NOT NULL UNIQUE,
    name       VARCHAR(80) NOT NULL
);
CREATE INDEX idx_categories_parent ON categories(parent_id);

CREATE TABLE products (
    id          BIGSERIAL PRIMARY KEY,
    sku         VARCHAR(40) NOT NULL UNIQUE,
    name        VARCHAR(200) NOT NULL,
    brand_id    INT REFERENCES brands(id),
    price       NUMERIC(10,2) NOT NULL,
    weight_kg   REAL,
    tags        TEXT[],
    attributes  JSONB,
    active      BOOLEAN NOT NULL DEFAULT true,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_products_brand ON products(brand_id);

CREATE TABLE product_categories (
    product_id   BIGINT NOT NULL REFERENCES products(id),
    category_id  INT NOT NULL REFERENCES categories(id),
    PRIMARY KEY (product_id, category_id)
);

CREATE TABLE product_images (
    id          BIGSERIAL PRIMARY KEY,
    product_id  BIGINT NOT NULL REFERENCES products(id),
    url         VARCHAR(300) NOT NULL,
    position    SMALLINT NOT NULL DEFAULT 0,
    thumbnail   BYTEA
);
CREATE INDEX idx_product_images_product ON product_images(product_id);

CREATE TABLE product_reviews (
    id           BIGSERIAL PRIMARY KEY,
    product_id   BIGINT NOT NULL REFERENCES products(id),
    customer_id  BIGINT NOT NULL,
    rating       SMALLINT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    body         TEXT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_reviews_product ON product_reviews(product_id);

-- ---------------------------------------------------------------- inventory (5)
CREATE TABLE warehouses (
    id         SERIAL PRIMARY KEY,
    code       VARCHAR(10) NOT NULL UNIQUE,
    office_id  INT REFERENCES offices(id),
    capacity   INT NOT NULL
);

CREATE TABLE stock_levels (
    warehouse_id  INT NOT NULL REFERENCES warehouses(id),
    product_id    BIGINT NOT NULL REFERENCES products(id),
    on_hand       INT NOT NULL DEFAULT 0,
    reserved      INT NOT NULL DEFAULT 0,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (warehouse_id, product_id)
);

CREATE TABLE suppliers (
    id            SERIAL PRIMARY KEY,
    name          VARCHAR(120) NOT NULL UNIQUE,
    country_code  CHAR(2) REFERENCES countries(iso_code),
    contact_email VARCHAR(160),
    lead_time     INTERVAL
);

CREATE TABLE purchase_orders (
    id            BIGSERIAL PRIMARY KEY,
    supplier_id   INT NOT NULL REFERENCES suppliers(id),
    warehouse_id  INT NOT NULL REFERENCES warehouses(id),
    ordered_on    DATE NOT NULL,
    received_on   DATE
);
CREATE INDEX idx_po_supplier ON purchase_orders(supplier_id);

CREATE TABLE purchase_order_lines (
    purchase_order_id  BIGINT NOT NULL REFERENCES purchase_orders(id),
    product_id         BIGINT NOT NULL REFERENCES products(id),
    quantity           INT NOT NULL CHECK (quantity > 0),
    unit_cost          NUMERIC(10,2) NOT NULL,
    PRIMARY KEY (purchase_order_id, product_id)
);

-- ---------------------------------------------------------------- sales (7)
CREATE TABLE customers (
    id            BIGSERIAL PRIMARY KEY,
    email         VARCHAR(160) NOT NULL UNIQUE,
    full_name     VARCHAR(120) NOT NULL,
    country_code  CHAR(2) NOT NULL REFERENCES countries(iso_code),
    phone         VARCHAR(30),
    birth_date    DATE,
    loyalty_points INT NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_customers_country ON customers(country_code);
ALTER TABLE product_reviews ADD FOREIGN KEY (customer_id) REFERENCES customers(id);

CREATE TABLE customer_addresses (
    id           BIGSERIAL PRIMARY KEY,
    customer_id  BIGINT NOT NULL REFERENCES customers(id),
    label        VARCHAR(30) NOT NULL,
    line1        VARCHAR(160) NOT NULL,
    city         VARCHAR(80) NOT NULL,
    postal_code  VARCHAR(12) NOT NULL,
    country_code CHAR(2) NOT NULL REFERENCES countries(iso_code),
    is_default   BOOLEAN NOT NULL DEFAULT false
);
CREATE INDEX idx_addresses_customer ON customer_addresses(customer_id);

CREATE TABLE coupons (
    id            SERIAL PRIMARY KEY,
    code          VARCHAR(20) NOT NULL UNIQUE,
    percent_off   SMALLINT CHECK (percent_off BETWEEN 1 AND 90),
    valid_until   DATE
);

CREATE TABLE carts (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id  BIGINT REFERENCES customers(id),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE cart_items (
    cart_id     UUID NOT NULL REFERENCES carts(id),
    product_id  BIGINT NOT NULL REFERENCES products(id),
    quantity    INT NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (cart_id, product_id)
);

CREATE TABLE orders (
    id                  BIGSERIAL PRIMARY KEY,
    order_no            VARCHAR(16) NOT NULL UNIQUE,
    customer_id         BIGINT NOT NULL REFERENCES customers(id),
    shipping_address_id BIGINT REFERENCES customer_addresses(id),
    coupon_id           INT REFERENCES coupons(id),
    status              order_status NOT NULL DEFAULT 'placed',
    total               NUMERIC(12,2) NOT NULL,
    placed_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_orders_customer ON orders(customer_id);
CREATE INDEX idx_orders_status ON orders(status);
COMMENT ON TABLE orders IS 'Customer orders; total includes discounts.';

CREATE TABLE order_lines (
    order_id    BIGINT NOT NULL REFERENCES orders(id),
    line_no     SMALLINT NOT NULL,
    product_id  BIGINT NOT NULL REFERENCES products(id),
    quantity    INT NOT NULL CHECK (quantity > 0),
    unit_price  NUMERIC(10,2) NOT NULL,
    PRIMARY KEY (order_id, line_no)
);
CREATE INDEX idx_order_lines_product ON order_lines(product_id);

-- ---------------------------------------------------------------- payments (4)
CREATE TABLE payment_methods (
    id           BIGSERIAL PRIMARY KEY,
    customer_id  BIGINT NOT NULL REFERENCES customers(id),
    type         VARCHAR(20) NOT NULL,
    last4        CHAR(4),
    card_token   TEXT,
    expires      CHAR(5)
);

CREATE TABLE invoices (
    id          BIGSERIAL PRIMARY KEY,
    invoice_no  VARCHAR(20) NOT NULL UNIQUE,
    order_id    BIGINT NOT NULL UNIQUE REFERENCES orders(id),
    issued_on   DATE NOT NULL,
    due_on      DATE NOT NULL,
    amount      NUMERIC(12,2) NOT NULL
);

CREATE TABLE payments (
    id                 BIGSERIAL PRIMARY KEY,
    invoice_id         BIGINT NOT NULL REFERENCES invoices(id),
    payment_method_id  BIGINT REFERENCES payment_methods(id),
    amount             NUMERIC(12,2) NOT NULL,
    paid_at            TIMESTAMPTZ NOT NULL,
    provider_ref       VARCHAR(60)
);
CREATE INDEX idx_payments_invoice ON payments(invoice_id);

CREATE TABLE refunds (
    id          BIGSERIAL PRIMARY KEY,
    payment_id  BIGINT NOT NULL REFERENCES payments(id),
    amount      NUMERIC(12,2) NOT NULL,
    reason      TEXT,
    refunded_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- ---------------------------------------------------------------- logistics (4)
CREATE TABLE carriers (
    id            SERIAL PRIMARY KEY,
    name          VARCHAR(60) NOT NULL UNIQUE,
    tracking_url  VARCHAR(200)
);

CREATE TABLE shipments (
    id             BIGSERIAL PRIMARY KEY,
    order_id       BIGINT NOT NULL REFERENCES orders(id),
    carrier_id     INT NOT NULL REFERENCES carriers(id),
    warehouse_id   INT NOT NULL REFERENCES warehouses(id),
    tracking_no    VARCHAR(40) UNIQUE,
    state          shipment_state NOT NULL DEFAULT 'label_created',
    shipped_at     TIMESTAMPTZ
);
CREATE INDEX idx_shipments_order ON shipments(order_id);

CREATE TABLE shipment_events (
    id           BIGSERIAL PRIMARY KEY,
    shipment_id  BIGINT NOT NULL REFERENCES shipments(id),
    state        shipment_state NOT NULL,
    location     VARCHAR(80),
    happened_at  TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_shipment_events_shipment ON shipment_events(shipment_id);

CREATE TABLE returns (
    id           BIGSERIAL PRIMARY KEY,
    order_id     BIGINT NOT NULL REFERENCES orders(id),
    product_id   BIGINT NOT NULL REFERENCES products(id),
    quantity     INT NOT NULL,
    reason       TEXT,
    received_on  DATE
);

-- ---------------------------------------------------------------- support (3)
CREATE TABLE sla_policies (
    id               SERIAL PRIMARY KEY,
    priority         ticket_priority NOT NULL UNIQUE,
    first_response   INTERVAL NOT NULL,
    resolution       INTERVAL NOT NULL
);

CREATE TABLE support_tickets (
    id            BIGSERIAL PRIMARY KEY,
    customer_id   BIGINT NOT NULL REFERENCES customers(id),
    order_id      BIGINT REFERENCES orders(id),
    assignee_id   BIGINT REFERENCES employees(id),
    priority      ticket_priority NOT NULL DEFAULT 'normal',
    subject       VARCHAR(200) NOT NULL,
    opened_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    closed_at     TIMESTAMPTZ
);
CREATE INDEX idx_tickets_customer ON support_tickets(customer_id);
CREATE INDEX idx_tickets_assignee ON support_tickets(assignee_id);

CREATE TABLE ticket_messages (
    id          BIGSERIAL PRIMARY KEY,
    ticket_id   BIGINT NOT NULL REFERENCES support_tickets(id),
    from_staff  BOOLEAN NOT NULL,
    body        TEXT NOT NULL,
    sent_at     TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_ticket_messages_ticket ON ticket_messages(ticket_id);

-- ---------------------------------------------------------------- marketing (3)
CREATE TABLE campaigns (
    id          SERIAL PRIMARY KEY,
    name        VARCHAR(100) NOT NULL UNIQUE,
    channel     VARCHAR(20) NOT NULL,
    budget      NUMERIC(12,2),
    starts_on   DATE NOT NULL,
    ends_on     DATE
);

CREATE TABLE newsletter_subscribers (
    id               BIGSERIAL PRIMARY KEY,
    email            VARCHAR(160) NOT NULL UNIQUE,
    customer_id      BIGINT REFERENCES customers(id),
    confirm_token    TEXT,
    subscribed_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    unsubscribed_at  TIMESTAMPTZ
);

CREATE TABLE email_events (
    id             BIGSERIAL PRIMARY KEY,
    campaign_id    INT NOT NULL REFERENCES campaigns(id),
    subscriber_id  BIGINT NOT NULL REFERENCES newsletter_subscribers(id),
    event          VARCHAR(12) NOT NULL,
    happened_at    TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_email_events_campaign ON email_events(campaign_id);

-- ---------------------------------------------------------------- integration & audit (2)
CREATE TABLE webhooks (
    id             SERIAL PRIMARY KEY,
    url            VARCHAR(300) NOT NULL,
    signing_secret TEXT NOT NULL,
    events         TEXT[] NOT NULL,
    active         BOOLEAN NOT NULL DEFAULT true
);

-- Deliberately no primary key: SchemaToMCP should still offer list/search tools.
CREATE TABLE audit_log (
    happened_at  TIMESTAMPTZ NOT NULL,
    actor        VARCHAR(60) NOT NULL,
    action       VARCHAR(40) NOT NULL,
    entity       VARCHAR(40) NOT NULL,
    entity_id    TEXT,
    details      JSONB
);
CREATE INDEX idx_audit_log_entity ON audit_log(entity, entity_id);

-- ================================================================ seed data
SELECT setseed(0.42);

INSERT INTO regions (code, name) VALUES
    ('NA', 'North America'), ('EMEA', 'Europe, Middle East & Africa'),
    ('APAC', 'Asia Pacific'), ('LATAM', 'Latin America');

INSERT INTO countries (iso_code, name, region_id, currency) VALUES
    ('US', 'United States', 1, 'USD'), ('CA', 'Canada', 1, 'CAD'),
    ('GB', 'United Kingdom', 2, 'GBP'), ('DE', 'Germany', 2, 'EUR'),
    ('FR', 'France', 2, 'EUR'), ('IN', 'India', 3, 'INR'),
    ('JP', 'Japan', 3, 'JPY'), ('AU', 'Australia', 3, 'AUD'),
    ('BR', 'Brazil', 4, 'BRL'), ('MX', 'Mexico', 4, 'MXN');

INSERT INTO offices (name, country_code, city, opened_on) VALUES
    ('HQ', 'US', 'New York', '2010-03-01'), ('Toronto', 'CA', 'Toronto', '2014-06-15'),
    ('London', 'GB', 'London', '2012-01-10'), ('Berlin', 'DE', 'Berlin', '2016-09-01'),
    ('Bangalore', 'IN', 'Bengaluru', '2015-02-20'), ('Tokyo', 'JP', 'Tokyo', '2018-04-01'),
    ('Sydney', 'AU', 'Sydney', '2019-07-07'), ('Sao Paulo', 'BR', 'Sao Paulo', '2020-11-11');

INSERT INTO departments (name, cost_code, office_id)
SELECT d, 'CC-' || lpad(i::text, 3, '0'), 1 + (i % 8)
FROM unnest(ARRAY['Engineering','Sales','Marketing','Support','Finance','HR','Logistics',
                  'Procurement','Legal','Product','Design','Data']) WITH ORDINALITY AS t(d, i);

INSERT INTO job_titles (title, grade)
SELECT t, g FROM (VALUES ('Intern',1),('Associate',2),('Specialist',3),('Senior Specialist',4),
    ('Lead',5),('Manager',6),('Senior Manager',7),('Director',8),('VP',9),('Chief',10)) v(t, g);

INSERT INTO employees (employee_no, first_name, last_name, email, department_id, job_title_id,
                       manager_id, hired_on, salary, ssn)
SELECT 'E' || lpad(i::text, 6, '0'),
       (ARRAY['Ava','Liam','Mia','Noah','Zoe','Ethan','Aria','Kai','Ivy','Omar'])[1 + i % 10],
       (ARRAY['Smith','Patel','Garcia','Kim','Müller','Rossi','Tanaka','Silva','Nguyen','Brown'])[1 + (i / 10) % 10],
       'employee' || i || '@example.com',
       1 + i % 12,
       CASE WHEN i <= 12 THEN 8 ELSE 1 + i % 7 END,
       CASE WHEN i <= 12 THEN NULL ELSE 1 + (i % 12) END,
       DATE '2012-01-01' + (i * 7 % 4000),
       round((40000 + random() * 160000)::numeric, 2),
       lpad((i * 7919 % 1000)::text, 3, '0') || '-' || lpad((i % 100)::text, 2, '0') || '-' || lpad(i::text, 4, '0')
FROM generate_series(1, 600) i;

INSERT INTO payroll_runs (period, total_gross)
SELECT (DATE '2026-01-01' + (m || ' month')::interval)::date, 0 FROM generate_series(0, 10) m;

INSERT INTO payslips (payroll_run_id, employee_id, gross, tax, net)
SELECT r.id, e.id, round(e.salary / 12, 2), round(e.salary / 12 * 0.28, 2), round(e.salary / 12 * 0.72, 2)
FROM payroll_runs r CROSS JOIN employees e;
UPDATE payroll_runs r SET total_gross = s.total
FROM (SELECT payroll_run_id, sum(gross) total FROM payslips GROUP BY 1) s WHERE s.payroll_run_id = r.id;

INSERT INTO leave_requests (employee_id, kind, starts_on, ends_on, approved)
SELECT 1 + (i * 37) % 600, (ARRAY['vacation','sick','parental','unpaid']::leave_kind[])[1 + i % 4],
       DATE '2026-01-05' + (i % 330), DATE '2026-01-05' + (i % 330) + (1 + i % 10),
       CASE WHEN i % 5 = 0 THEN NULL ELSE i % 7 <> 0 END
FROM generate_series(1, 1500) i;

INSERT INTO performance_reviews (employee_id, reviewer_id, year, rating, notes)
SELECT e.id, coalesce(e.manager_id, 1), y, 1 + (e.id + y) % 5, 'Review for ' || y
FROM employees e CROSS JOIN generate_series(2023, 2025) y WHERE e.id > 1;

INSERT INTO users (username, email, password_hash, password_salt, last_login_ip)
SELECT 'user' || i, 'user' || i || '@example.com',
       encode(digest('pw' || i, 'sha256'), 'hex'), md5(i::text),
       ('10.' || (i % 250) || '.' || (i / 250 % 250) || '.' || (1 + i % 200))::inet
FROM generate_series(1, 2000) i;

INSERT INTO roles (name, permissions) VALUES
    ('admin', '{read,write,delete,admin}'), ('editor', '{read,write}'),
    ('viewer', '{read}'), ('support', '{read,tickets}'), ('finance', '{read,invoices}');

INSERT INTO user_roles (user_id, role_id)
SELECT id, 1 + (row_number() OVER (ORDER BY username))::int % 5 FROM users;

INSERT INTO api_keys (user_id, label, api_key, expires_at)
SELECT id, 'default', 'sk_test_' || md5(username), now() + interval '1 year'
FROM users WHERE username LIKE 'user1%';

INSERT INTO brands (name, website)
SELECT 'Brand ' || i, 'https://brand' || i || '.example.com' FROM generate_series(1, 60) i;

INSERT INTO categories (parent_id, slug, name)
SELECT NULL, 'root-' || i, 'Department ' || i FROM generate_series(1, 10) i;
INSERT INTO categories (parent_id, slug, name)
SELECT 1 + i % 10, 'sub-' || i, 'Category ' || i FROM generate_series(1, 70) i;

INSERT INTO products (sku, name, brand_id, price, weight_kg, tags, attributes, active)
SELECT 'SKU-' || lpad(i::text, 6, '0'),
       (ARRAY['Widget','Gadget','Gizmo','Doohickey','Sprocket','Module','Kit','Adapter'])[1 + i % 8]
           || ' ' || i,
       1 + i % 60,
       round((2 + random() * 998)::numeric, 2),
       round((0.05 + random() * 20)::numeric, 2),
       ARRAY[(ARRAY['new','sale','eco','pro','mini'])[1 + i % 5]],
       jsonb_build_object('color', (ARRAY['red','blue','green','black'])[1 + i % 4], 'size', 1 + i % 5),
       i % 17 <> 0
FROM generate_series(1, 3000) i;

INSERT INTO product_categories (product_id, category_id)
SELECT p.id, 11 + (p.id % 70) FROM products p
UNION
SELECT p.id, 11 + ((p.id * 7) % 70) FROM products p WHERE p.id % 3 = 0;

INSERT INTO product_images (product_id, url, position)
SELECT p.id, 'https://cdn.example.com/p/' || p.id || '/' || n || '.jpg', n
FROM products p CROSS JOIN generate_series(0, 1) n;

INSERT INTO warehouses (code, office_id, capacity)
SELECT 'WH-' || i, 1 + i % 8, 10000 * i FROM generate_series(1, 8) i;

INSERT INTO stock_levels (warehouse_id, product_id, on_hand, reserved)
SELECT w.id, p.id, (random() * 500)::int, (random() * 20)::int
FROM warehouses w CROSS JOIN products p WHERE (p.id + w.id) % 3 = 0;

INSERT INTO suppliers (name, country_code, contact_email, lead_time)
SELECT 'Supplier ' || i, (ARRAY['US','DE','IN','JP','BR','MX','GB','CA'])[1 + i % 8],
       'orders@supplier' || i || '.example.com', (3 + i % 25) * interval '1 day'
FROM generate_series(1, 80) i;

INSERT INTO purchase_orders (supplier_id, warehouse_id, ordered_on, received_on)
SELECT 1 + i % 80, 1 + i % 8, DATE '2025-01-01' + (i % 700),
       CASE WHEN i % 6 = 0 THEN NULL ELSE DATE '2025-01-01' + (i % 700) + 10 END
FROM generate_series(1, 1200) i;

INSERT INTO purchase_order_lines (purchase_order_id, product_id, quantity, unit_cost)
SELECT po.id, 1 + (po.id * 13 + n * 101) % 3000, 10 + n * 5, round((1 + random() * 400)::numeric, 2)
FROM purchase_orders po CROSS JOIN generate_series(1, 4) n;

INSERT INTO customers (email, full_name, country_code, phone, birth_date, loyalty_points, created_at)
SELECT 'customer' || i || '@example.com',
       (ARRAY['Ana','Ben','Chen','Dara','Eli','Fay','Gus','Hana','Ivan','Jia'])[1 + i % 10] || ' '
           || (ARRAY['Lopez','Okafor','Wang','Haddad','Cohen','Dubois','Sato','Novak'])[1 + (i / 10) % 8],
       (ARRAY['US','CA','GB','DE','FR','IN','JP','AU','BR','MX'])[1 + i % 10],
       '+1-555-' || lpad((i % 10000)::text, 4, '0'),
       DATE '1950-01-01' + (i * 13 % 20000),
       (random() * 5000)::int,
       now() - (i % 1500) * interval '1 day'
FROM generate_series(1, 8000) i;

INSERT INTO customer_addresses (customer_id, label, line1, city, postal_code, country_code, is_default)
SELECT c.id, 'home', (c.id % 900 + 1) || ' Main Street', 'City ' || (c.id % 300),
       lpad((c.id % 99999)::text, 5, '0'), c.country_code, true
FROM customers c;
INSERT INTO customer_addresses (customer_id, label, line1, city, postal_code, country_code)
SELECT c.id, 'work', (c.id % 500 + 1) || ' Office Park', 'City ' || (c.id % 200),
       lpad((c.id * 3 % 99999)::text, 5, '0'), c.country_code
FROM customers c WHERE c.id % 4 = 0;

INSERT INTO coupons (code, percent_off, valid_until)
SELECT 'SAVE' || i, 5 + i % 40, DATE '2027-01-01' + i FROM generate_series(1, 50) i;

INSERT INTO carts (customer_id)
SELECT CASE WHEN i % 10 = 0 THEN NULL ELSE 1 + i % 8000 END FROM generate_series(1, 3000) i;

INSERT INTO cart_items (cart_id, product_id, quantity)
SELECT c.id, 1 + (abs(hashtext(c.id::text)) + n * 97) % 3000, 1 + n
FROM carts c CROSS JOIN generate_series(1, 3) n
ON CONFLICT DO NOTHING;

INSERT INTO orders (order_no, customer_id, shipping_address_id, coupon_id, status, total, placed_at)
SELECT 'ORD-' || lpad(i::text, 8, '0'),
       1 + i % 8000,
       1 + i % 8000,
       CASE WHEN i % 9 = 0 THEN 1 + i % 50 END,
       (ARRAY['placed','paid','shipped','delivered','delivered','delivered','cancelled']::order_status[])[1 + i % 7],
       0,
       now() - (i % 900) * interval '1 day' - (i % 24) * interval '1 hour'
FROM generate_series(1, 30000) i;

INSERT INTO order_lines (order_id, line_no, product_id, quantity, unit_price)
SELECT o.id, n, 1 + (o.id * 31 + n * 997) % 3000, 1 + (o.id + n) % 4, p.price
FROM orders o CROSS JOIN generate_series(1, 3) n
JOIN products p ON p.id = 1 + (o.id * 31 + n * 997) % 3000
WHERE n <= 1 + o.id % 3;
UPDATE orders o SET total = s.total
FROM (SELECT order_id, sum(quantity * unit_price) total FROM order_lines GROUP BY 1) s
WHERE s.order_id = o.id;

INSERT INTO product_reviews (product_id, customer_id, rating, body, created_at)
SELECT 1 + i % 3000, 1 + (i * 7) % 8000, 1 + i % 5,
       (ARRAY['Great value.','Broke after a week.','Exactly as described.','Would buy again.','Meh.'])[1 + i % 5],
       now() - (i % 700) * interval '1 day'
FROM generate_series(1, 12000) i;

INSERT INTO payment_methods (customer_id, type, last4, card_token, expires)
SELECT c.id, (ARRAY['card','card','paypal','bank'])[1 + c.id % 4],
       lpad((c.id % 10000)::text, 4, '0'), 'tok_' || md5(c.id::text),
       lpad((1 + c.id % 12)::text, 2, '0') || '/' || (27 + c.id % 5)
FROM customers c;

INSERT INTO invoices (invoice_no, order_id, issued_on, due_on, amount)
SELECT 'INV-' || lpad(o.id::text, 8, '0'), o.id, o.placed_at::date, o.placed_at::date + 30, o.total
FROM orders o WHERE o.status <> 'placed' AND o.status <> 'cancelled';

INSERT INTO payments (invoice_id, payment_method_id, amount, paid_at, provider_ref)
SELECT i.id, o.customer_id, i.amount, i.issued_on + interval '2 days', 'pay_' || md5(i.id::text)
FROM invoices i JOIN orders o ON o.id = i.order_id;

INSERT INTO refunds (payment_id, amount, reason)
SELECT id, round(amount / 2, 2), 'Partial refund' FROM payments WHERE id % 40 = 0;

INSERT INTO carriers (name, tracking_url) VALUES
    ('UPS', 'https://ups.example.com/t/'), ('FedEx', 'https://fedex.example.com/t/'),
    ('DHL', 'https://dhl.example.com/t/'), ('USPS', 'https://usps.example.com/t/'),
    ('Royal Mail', 'https://rm.example.com/t/'), ('Japan Post', 'https://jp.example.com/t/');

INSERT INTO shipments (order_id, carrier_id, warehouse_id, tracking_no, state, shipped_at)
SELECT o.id, 1 + o.id % 6, 1 + o.id % 8, 'TRK' || lpad(o.id::text, 10, '0'),
       CASE o.status WHEN 'delivered' THEN 'delivered'::shipment_state ELSE 'in_transit' END,
       o.placed_at + interval '1 day'
FROM orders o WHERE o.status IN ('shipped', 'delivered');

INSERT INTO shipment_events (shipment_id, state, location, happened_at)
SELECT s.id, e.state, 'Hub ' || (s.id % 40), s.shipped_at + e.offs
FROM shipments s
CROSS JOIN (VALUES ('label_created'::shipment_state, interval '0'),
                   ('in_transit', interval '1 day'),
                   ('out_for_delivery', interval '3 days')) e(state, offs);

INSERT INTO returns (order_id, product_id, quantity, reason, received_on)
SELECT ol.order_id, ol.product_id, 1, 'Not as expected', now()::date - (ol.order_id % 100)::int
FROM order_lines ol WHERE ol.order_id % 50 = 0 AND ol.line_no = 1;

INSERT INTO sla_policies (priority, first_response, resolution) VALUES
    ('low', '2 days', '10 days'), ('normal', '1 day', '5 days'),
    ('high', '4 hours', '2 days'), ('urgent', '1 hour', '8 hours');

INSERT INTO support_tickets (customer_id, order_id, assignee_id, priority, subject, opened_at, closed_at)
SELECT 1 + i % 8000, CASE WHEN i % 3 = 0 THEN 1 + i % 30000 END,
       CASE WHEN i % 8 = 0 THEN NULL ELSE 1 + i % 600 END,
       (ARRAY['low','normal','normal','high','urgent']::ticket_priority[])[1 + i % 5],
       (ARRAY['Where is my order?','Refund request','Damaged item','Login problem','Billing question'])[1 + i % 5],
       now() - (i % 400) * interval '1 day',
       CASE WHEN i % 4 = 0 THEN NULL ELSE now() - (i % 400) * interval '1 day' + interval '2 days' END
FROM generate_series(1, 6000) i;

INSERT INTO ticket_messages (ticket_id, from_staff, body, sent_at)
SELECT t.id, n % 2 = 0, CASE WHEN n % 2 = 0 THEN 'Thanks, looking into it.' ELSE 'Any update?' END,
       t.opened_at + n * interval '3 hours'
FROM support_tickets t CROSS JOIN generate_series(1, 3) n;

INSERT INTO campaigns (name, channel, budget, starts_on, ends_on)
SELECT 'Campaign ' || i, (ARRAY['email','social','search','display'])[1 + i % 4],
       round((1000 + random() * 50000)::numeric, 2), DATE '2025-01-01' + i * 14, DATE '2025-01-01' + i * 14 + 30
FROM generate_series(1, 40) i;

INSERT INTO newsletter_subscribers (email, customer_id, confirm_token, unsubscribed_at)
SELECT 'subscriber' || i || '@example.com', CASE WHEN i % 2 = 0 THEN i END, md5('c' || i),
       CASE WHEN i % 11 = 0 THEN now() END
FROM generate_series(1, 7000) i;

INSERT INTO email_events (campaign_id, subscriber_id, event, happened_at)
SELECT 1 + i % 40, 1 + (i * 17) % 7000, (ARRAY['sent','opened','clicked','bounced'])[1 + i % 4],
       now() - (i % 300) * interval '1 day'
FROM generate_series(1, 25000) i;

INSERT INTO webhooks (url, signing_secret, events) VALUES
    ('https://hooks.example.com/orders', 'whsec_' || md5('orders'), '{order.placed,order.paid}'),
    ('https://hooks.example.com/shipping', 'whsec_' || md5('ship'), '{shipment.updated}'),
    ('https://hooks.example.com/support', 'whsec_' || md5('support'), '{ticket.opened}');

INSERT INTO audit_log (happened_at, actor, action, entity, entity_id, details)
SELECT now() - i * interval '7 minutes', 'user' || (1 + i % 2000),
       (ARRAY['create','update','delete','login'])[1 + i % 4],
       (ARRAY['order','customer','product','ticket'])[1 + i % 4], (1 + i % 5000)::text,
       jsonb_build_object('ip', '10.0.' || (i % 250) || '.' || (i % 200), 'ok', i % 13 <> 0)
FROM generate_series(1, 40000) i;

ANALYZE;
