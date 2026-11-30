package com.freshmart.api.admin.business;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Repository
class BusinessReportRepository {
    private static final String ELIGIBLE = " WHERE o.status = 'SUCCESS' AND o.payment_status = 'PAID'";
    private static final String WINDOW = " AND UNIX_TIMESTAMP(o.payment_verified_at) >= ? AND UNIX_TIMESTAMP(o.payment_verified_at) < ?";
    private final JdbcTemplate db;

    BusinessReportRepository(JdbcTemplate db) {
        this.db = db;
    }

    Totals totals(Instant start, Instant end) {
        return db.queryForObject("""
            SELECT COALESCE(SUM(o.total_inr), 0.00), COUNT(*),
                   COUNT(*) - COUNT(o.payment_verified_at)
            FROM orders o
            """ + ELIGIBLE + (start == null ? "" : WINDOW),
            (row, index) -> new Totals(row.getBigDecimal(1), row.getLong(2), row.getLong(3)),
            parameters(start, end));
    }

    List<BusinessReportService.CategorySales> categories(Instant start, Instant end) {
        return db.query("""
            SELECT c.id, c.name, SUM(i.quantity)
            FROM orders o
            JOIN order_items i ON i.order_id = o.id
            JOIN products p ON p.id = i.product_id
            JOIN categories c ON c.id = p.category_id
            """ + ELIGIBLE + (start == null ? "" : WINDOW) + " GROUP BY c.id, c.name ORDER BY c.name, c.id",
            (row, index) -> new BusinessReportService.CategorySales(row.getLong(1), row.getString(2), row.getLong(3)),
            parameters(start, end));
    }

    private static Object[] parameters(Instant start, Instant end) {
        return start == null ? new Object[0] : new Object[]{start.getEpochSecond(), end.getEpochSecond()};
    }

    record Totals(BigDecimal revenue, long orderCount, long undatedOrderCount) {}
}
