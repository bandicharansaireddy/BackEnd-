ALTER TABLE cart_items
  DROP CHECK chk_cart_items_quantity,
  ADD CONSTRAINT chk_cart_items_positive_quantity CHECK (quantity > 0);

CREATE TABLE cart_imports (
  cart_id BIGINT NOT NULL,
  import_id CHAR(36) CHARACTER SET ascii NOT NULL,
  PRIMARY KEY (cart_id, import_id),
  CONSTRAINT fk_cart_imports_cart FOREIGN KEY (cart_id) REFERENCES carts(id) ON DELETE CASCADE
);
