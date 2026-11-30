package com.freshmart.api.commerce.payment;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;

@Repository
class PaymentStore {
    private final JdbcTemplate db;

    PaymentStore(JdbcTemplate db) { this.db = db; }

    Customer lockCustomer(long owner) {
        return db.query("SELECT full_name,email FROM users WHERE id=? AND active=true FOR UPDATE",
            (r, i) -> new Customer(r.getString(1), r.getString(2)), owner).stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
    }

    List<Line> basket(long owner) {
        return db.query("""
            SELECT i.id,i.product_id,i.quantity,p.name,p.unit,p.price_inr
            FROM carts c JOIN cart_items i ON i.cart_id=c.id JOIN products p ON p.id=i.product_id
            WHERE c.user_id=? ORDER BY i.product_id
            """, (r, i) -> line(r), owner);
    }

    List<Line> snapshot(long order) {
        return db.query("""
            SELECT source_cart_item_id,product_id,quantity,product_name,unit,unit_price_inr
            FROM checkout_items WHERE order_id=? ORDER BY product_id
            """, (r, i) -> line(r), order);
    }

    private static Line line(java.sql.ResultSet r) throws java.sql.SQLException {
        return new Line(r.getLong(1), r.getLong(2), r.getInt(3), r.getString(4), r.getString(5), r.getBigDecimal(6));
    }

    boolean lockAvailable(Line line) {
        return Boolean.TRUE.equals(db.queryForObject(
            "SELECT active AND stock_quantity >= ? FROM products WHERE id=? FOR UPDATE",
            Boolean.class, line.quantity(), line.productId()));
    }

    Pending insert(long owner, Customer customer, String receipt, BigDecimal subtotal, BigDecimal shipping,
                   List<Line> lines) {
        var keys = new GeneratedKeyHolder();
        db.update(connection -> {
            var sql = connection.prepareStatement("""
                INSERT INTO orders(user_id,checkout_owner,status,payment_status,payment_receipt,
                subtotal_inr,delivery_fee_inr,total_inr,full_name)
                VALUES (?,?,'PENDING','CREATING',?,?,?,?,?)
                """, Statement.RETURN_GENERATED_KEYS);
            sql.setLong(1, owner);
            sql.setLong(2, owner);
            sql.setString(3, receipt);
            sql.setBigDecimal(4, subtotal);
            sql.setBigDecimal(5, shipping);
            sql.setBigDecimal(6, subtotal.add(shipping));
            sql.setString(7, customer.name());
            return sql;
        }, keys);
        long order = java.util.Objects.requireNonNull(keys.getKey()).longValue();
        for (Line line : lines) {
            db.update("""
                INSERT INTO checkout_items(order_id,product_id,source_cart_item_id,quantity,product_name,unit,unit_price_inr)
                VALUES (?,?,?,?,?,?,?)
                """, order, line.productId(), line.cartItemId(), line.quantity(), line.name(), line.unit(), line.price());
        }
        return slot(owner).orElseThrow();
    }

    Optional<Pending> slot(long owner) { return find("checkout_owner=?", owner); }
    Optional<Pending> byProvider(long owner, String provider) {
        return find("user_id=? AND razorpay_order_id=?", owner, provider);
    }
    Pending byId(long owner, long id) { return find("user_id=? AND id=? AND payment_receipt IS NOT NULL", owner, id).orElseThrow(() ->
        new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment order not found.")); }

    private Optional<Pending> find(String filter, Object... args) {
        return db.query("""
            SELECT id,status,payment_status,payment_receipt,razorpay_order_id,razorpay_payment_id,total_inr
            FROM orders WHERE
            """ + " " + filter, (r, i) -> new Pending(r.getLong(1), r.getString(2), r.getString(3),
                r.getString(4), r.getString(5), r.getString(6), r.getBigDecimal(7)), args).stream().findFirst();
    }

    void supersede(long owner, long id) {
        int changed = db.update("""
            UPDATE orders SET status='CANCELLED', payment_status='SUPERSEDED', checkout_owner=NULL
            WHERE id=? AND checkout_owner=? AND status='PENDING' AND payment_status='CHECKOUT_READY'
            """, id, owner);
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Checkout changed. Please try again.");
        db.update("INSERT INTO razorpay_superseded_checks(order_id) VALUES (?)", id);
    }

    void queueRefund(long order, PaymentGateway.RemotePayment payment) {
        db.update("""
            INSERT INTO razorpay_superseded_refunds(payment_id, order_id, amount_paise)
            VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE payment_id=payment_id
            """, payment.id(), order, payment.amount());
    }

    void attach(long id, String provider) {
        db.update("UPDATE orders SET razorpay_order_id=?, payment_status='CHECKOUT_READY' WHERE id=?",
            provider, id);
    }

    void badSignature(long id) {
        db.update("""
            UPDATE orders SET status='FAILED',payment_status='SIGNATURE_FAILED'
            WHERE id=? AND status='PENDING' AND payment_status='CHECKOUT_READY'
            """, id);
    }

    void review(long id, String payment, String reason) {
        db.update("""
            UPDATE orders SET razorpay_payment_id=?,payment_status='REVIEW',
              payment_verified_at=CURRENT_TIMESTAMP,payment_review_reason=? WHERE id=?
            """, payment, reason, id);
    }

    void finish(long owner, long id, String payment, List<Line> lines) {
        for (Line line : lines) {
            db.update("""
                INSERT INTO order_items(order_id,product_id,product_name,unit,unit_price_inr,quantity)
                VALUES (?,?,?,?,?,?)
                """, id, line.productId(), line.name(), line.unit(), line.price(), line.quantity());
            db.update("UPDATE products SET stock_quantity=stock_quantity-? WHERE id=?", line.quantity(), line.productId());
            db.update("""
                DELETE i FROM cart_items i JOIN carts c ON i.cart_id=c.id
                WHERE c.user_id=? AND i.id=? AND i.product_id=? AND i.quantity<=?
                """, owner, line.cartItemId(), line.productId(), line.quantity());
            db.update("""
                UPDATE cart_items i JOIN carts c ON i.cart_id=c.id SET i.quantity=i.quantity-?
                WHERE c.user_id=? AND i.id=? AND i.product_id=? AND i.quantity>?
                """, line.quantity(), owner, line.cartItemId(), line.productId(), line.quantity());
        }
        db.update("""
            UPDATE orders SET status='SUCCESS',payment_status='PAID',razorpay_payment_id=?,
              payment_verified_at=CURRENT_TIMESTAMP,checkout_owner=NULL,payment_review_reason=NULL WHERE id=?
            """, payment, id);
    }

    record Customer(String name, String email) { }
    record Line(long cartItemId, long productId, int quantity, String name, String unit, BigDecimal price) {
        BigDecimal total() { return price.multiply(BigDecimal.valueOf(quantity)); }
    }
    record Pending(long id, String status, String paymentStatus, String receipt, String providerOrder,
                   String paymentId, BigDecimal total) {
        long paise() { return total.movePointRight(2).longValueExact(); }
    }
}
