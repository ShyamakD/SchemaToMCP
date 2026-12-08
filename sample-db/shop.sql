CREATE TYPE order_status AS ENUM ('pending', 'paid', 'shipped', 'cancelled');

CREATE TABLE customers (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(120) NOT NULL,
    email       VARCHAR(200) NOT NULL UNIQUE,
    country     VARCHAR(2)   NOT NULL,
    password_hash TEXT       NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_customers_country ON customers(country);
COMMENT ON TABLE customers IS 'People who place orders in the shop.';

CREATE TABLE products (
    id          BIGSERIAL PRIMARY KEY,
    sku         VARCHAR(40) NOT NULL UNIQUE,
    name        VARCHAR(200) NOT NULL,
    price       NUMERIC(10,2) NOT NULL,
    active      BOOLEAN NOT NULL DEFAULT true,
    attributes  JSONB
);

CREATE TABLE orders (
    id          BIGSERIAL PRIMARY KEY,
    customer_id BIGINT NOT NULL REFERENCES customers(id),
    amount      NUMERIC(12,2) NOT NULL,
    status      order_status NOT NULL DEFAULT 'pending',
    placed_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_orders_customer ON orders(customer_id);

CREATE TABLE order_items (
    order_id    BIGINT NOT NULL REFERENCES orders(id),
    product_id  BIGINT NOT NULL REFERENCES products(id),
    quantity    INT NOT NULL CHECK (quantity > 0),
    unit_price  NUMERIC(10,2) NOT NULL,
    PRIMARY KEY (order_id, product_id)
);

INSERT INTO customers (name, email, country, password_hash)
SELECT
    'Customer ' || g,
    'customer' || g || '@example.com',
    (ARRAY['US', 'DE', 'IN', 'JP'])[1 + ((g - 1) % 4)],
    md5('customer-secret-' || g)
FROM generate_series(1, 24) AS g;

INSERT INTO products (sku, name, price, active, attributes)
SELECT
    'SKU-' || lpad(g::text, 4, '0'),
    'Product ' || g,
    round((g * 9.99)::numeric, 2),
    (g % 3) <> 0,
    jsonb_build_object(
        'color', (ARRAY['red', 'green', 'blue', 'black', 'white'])[1 + ((g - 1) % 5)],
        'weight', g
    )
FROM generate_series(1, 10) AS g;

INSERT INTO orders (customer_id, amount, status, placed_at)
SELECT
    1 + ((g - 1) % 24),
    round((g * 13.37 + 5)::numeric, 2),
    (ARRAY['pending', 'paid', 'shipped', 'cancelled']::order_status[])[1 + ((g - 1) % 4)],
    now() - ((g || ' hours')::interval)
FROM generate_series(1, 50) AS g;

INSERT INTO order_items (order_id, product_id, quantity, unit_price)
SELECT
    o.id,
    p.id,
    1 + ((o.id * p.id) % 5),
    p.price
FROM orders o
CROSS JOIN generate_series(1, 2) AS k
JOIN products p ON p.id = 1 + ((o.id + k - 2) % 10);

INSERT INTO order_items (order_id, product_id, quantity, unit_price)
SELECT
    o.id,
    p.id,
    1 + ((o.id * p.id) % 5),
    p.price
FROM orders o
JOIN products p ON p.id = 1 + ((o.id + 1) % 10)
WHERE o.id <= 20;
