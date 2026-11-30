ALTER TABLE orders
    MODIFY mobile VARCHAR(10) NULL,
    MODIFY address_line VARCHAR(300) NULL,
    MODIFY city VARCHAR(100) NULL,
    MODIFY pincode VARCHAR(6) NULL,
    ADD COLUMN checkout_owner BIGINT NULL,
    ADD COLUMN payment_receipt VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN razorpay_order_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN razorpay_payment_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN payment_verified_at TIMESTAMP NULL,
    ADD COLUMN payment_review_reason VARCHAR(80) NULL,
    ADD CONSTRAINT uk_orders_checkout_owner UNIQUE (checkout_owner),
    ADD CONSTRAINT uk_orders_receipt UNIQUE (payment_receipt),
    ADD CONSTRAINT uk_orders_razorpay_order UNIQUE (razorpay_order_id),
    ADD CONSTRAINT uk_orders_razorpay_payment UNIQUE (razorpay_payment_id),
    ADD CONSTRAINT chk_orders_checkout_owner CHECK (checkout_owner IS NULL OR checkout_owner = user_id);

CREATE TABLE checkout_items (
    order_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    source_cart_item_id BIGINT NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0),
    product_name VARCHAR(120) NOT NULL,
    unit VARCHAR(40) NOT NULL,
    unit_price_inr DECIMAL(10,2) NOT NULL CHECK (unit_price_inr >= 0),
    PRIMARY KEY (order_id, product_id),
    CONSTRAINT fk_checkout_item_order FOREIGN KEY (order_id) REFERENCES orders(id),
    CONSTRAINT fk_checkout_item_product FOREIGN KEY (product_id) REFERENCES products(id)
);

ALTER TABLE order_items
    DROP CHECK chk_order_items_quantity,
    ADD CONSTRAINT chk_order_items_positive_quantity CHECK (quantity > 0);
