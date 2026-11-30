CREATE TABLE product_images (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  product_id BIGINT NOT NULL,
  image_url VARCHAR(500) NOT NULL,
  position INT NOT NULL,
  CONSTRAINT fk_product_images_product FOREIGN KEY (product_id) REFERENCES products(id),
  CONSTRAINT uk_product_images_position UNIQUE (product_id, position),
  CONSTRAINT chk_product_images_position CHECK (position >= 0)
);

SET @freshmart_empty_catalog = NOT EXISTS (SELECT 1 FROM categories);
INSERT INTO categories (name, slug)
SELECT name, slug FROM (
 SELECT 'Fruit' AS name, 'fruit' AS slug UNION ALL
 SELECT 'Vegetables', 'vegetables' UNION ALL SELECT 'Greens', 'greens'
) seeds WHERE @freshmart_empty_catalog;

INSERT INTO products (category_id, name, description, price_inr, unit, stock_quantity, image_url)
SELECT (SELECT id FROM categories WHERE slug='fruit'), 'Sunshine mangoes', 'Golden, juicy mangoes picked at peak ripeness.', 149.00, '2 pcs', 45, 'https://images.unsplash.com/photo-1553279768-865429fa0078?auto=format&fit=crop&w=900&q=85' WHERE @freshmart_empty_catalog
UNION ALL
SELECT (SELECT id FROM categories WHERE slug='greens'), 'Baby spinach', 'Tender baby spinach from nearby growers.', 49.00, 'bunch', 60, 'https://images.unsplash.com/photo-1576045057995-568f588f82fb?auto=format&fit=crop&w=900&q=85' WHERE @freshmart_empty_catalog
UNION ALL
SELECT (SELECT id FROM categories WHERE slug='vegetables'), 'Heirloom tomatoes', 'Deep red tomatoes bursting with garden-fresh flavour.', 79.00, '500 g', 35, 'https://images.unsplash.com/photo-1546094096-0df4bcaaa337?auto=format&fit=crop&w=900&q=85' WHERE @freshmart_empty_catalog
UNION ALL
SELECT (SELECT id FROM categories WHERE slug='fruit'), 'Avocado duo', 'Creamy avocados for toast, dips, and more.', 129.00, '2 pcs', 25, 'https://images.unsplash.com/photo-1523049673857-eb18f1d7b578?auto=format&fit=crop&w=900&q=85' WHERE @freshmart_empty_catalog
UNION ALL
SELECT (SELECT id FROM categories WHERE slug='vegetables'), 'Rainbow carrots', 'Sweet, colourful carrots grown in rich soil.', 69.00, '500 g', 40, 'https://images.unsplash.com/photo-1445282768818-728615cc910a?auto=format&fit=crop&w=900&q=85' WHERE @freshmart_empty_catalog
UNION ALL
SELECT (SELECT id FROM categories WHERE slug='fruit'), 'Strawberry crush', 'Small-batch strawberries, sweet and fragrant.', 119.00, '250 g', 22, 'https://images.unsplash.com/photo-1464965911861-746a04b4bca6?auto=format&fit=crop&w=900&q=85' WHERE @freshmart_empty_catalog;

INSERT INTO product_images (product_id, image_url, position)
SELECT id, image_url, 0 FROM products WHERE image_url IS NOT NULL AND CHAR_LENGTH(TRIM(image_url)) > 0;
