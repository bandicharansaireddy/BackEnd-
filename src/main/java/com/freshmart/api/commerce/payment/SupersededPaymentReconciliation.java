package com.freshmart.api.commerce.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "freshmart.payment.supersession-enabled", havingValue = "true")
class SupersededPaymentReconciliation {
    private static final Logger log = LoggerFactory.getLogger(SupersededPaymentReconciliation.class);
    private final JdbcTemplate db;
    private final PaymentStore store;
    private final PaymentGateway gateway;

    SupersededPaymentReconciliation(JdbcTemplate db, PaymentStore store, PaymentGateway gateway) {
        this.db = db;
        this.store = store;
        this.gateway = gateway;
    }

    @Scheduled(initialDelayString = "${freshmart.payment.reconcile-delay-ms:15000}", fixedDelay = 15000)
    void reconcile() {
        var checks = db.query("""
            SELECT o.id,o.razorpay_order_id,o.total_inr FROM razorpay_superseded_checks c
            JOIN orders o ON o.id=c.order_id
            WHERE c.next_check_at <= CURRENT_TIMESTAMP AND o.payment_status='SUPERSEDED'
            ORDER BY c.next_check_at,c.order_id LIMIT 20
            """, (rs, i) -> new Check(rs.getLong(1), rs.getString(2),
                rs.getBigDecimal(3).movePointRight(2).longValueExact()));
        for (Check check : checks) {
            db.update("""
                UPDATE razorpay_superseded_checks SET next_check_at=DATE_ADD(CURRENT_TIMESTAMP, INTERVAL 2 MINUTE)
                WHERE order_id=?
                """, check.id());
            try {
                for (var payment : gateway.payments(check.providerOrder())) {
                    if (!payment.captured()) continue;
                    if (check.providerOrder().equals(payment.orderId()) && payment.amount() == check.amount()
                        && "INR".equals(payment.currency()) && payment.id().matches("pay_[A-Za-z0-9]+")) {
                        store.queueRefund(check.id(), payment);
                    } else {
                        log.error("Superseded checkout {} has a captured payment requiring manual review", check.id());
                    }
                }
            } catch (RuntimeException failure) {
                log.warn("Deferred provider reconciliation for superseded checkout {}", check.id());
            }
        }
        var refunds = db.query("""
            SELECT r.payment_id,r.order_id,r.amount_paise,r.provider_refund_id,o.razorpay_order_id
            FROM razorpay_superseded_refunds r JOIN orders o ON o.id=r.order_id
            WHERE r.status IN ('QUEUED','PENDING') AND r.next_check_at <= CURRENT_TIMESTAMP
              AND o.payment_status='SUPERSEDED'
            ORDER BY r.next_check_at,r.payment_id LIMIT 20
            """, (rs, i) -> new RefundJob(rs.getString(1), rs.getLong(2), rs.getLong(3),
                rs.getString(4), rs.getString(5)));
        for (RefundJob job : refunds) refund(job);
    }

    private void refund(RefundJob job) {
        int claimed = db.update("""
            UPDATE razorpay_superseded_refunds SET attempt_count=attempt_count+1,
              next_check_at=DATE_ADD(CURRENT_TIMESTAMP, INTERVAL 2 MINUTE)
            WHERE payment_id=? AND status IN ('QUEUED','PENDING') AND next_check_at <= CURRENT_TIMESTAMP
            """, job.paymentId());
        if (claimed == 0) return;
        try {
            var payment = gateway.payment(job.paymentId());
            if (!job.paymentId().equals(payment.id()) || !job.providerOrder().equals(payment.orderId())
                || payment.amount() != job.amount() || !"INR".equals(payment.currency())) {
                needsReview(job);
                return;
            }
            if (job.refundId() == null && "refunded".equals(payment.status())) {
                setStatus(job, null, "REFUNDED");
                return;
            }
            if (job.refundId() == null && !payment.captured()) {
                needsReview(job);
                return;
            }
            var result = gateway.refund(job.paymentId(), job.amount(), job.refundId());
            String state = switch (result.status()) {
                case "processed" -> "REFUNDED";
                case "pending" -> "PENDING";
                default -> "REVIEW";
            };
            setStatus(job, result.id(), state);
            if ("REVIEW".equals(state)) log.error("Refund failed for superseded checkout {}", job.order());
        } catch (RuntimeException failure) {
            log.warn("Deferred refund reconciliation for superseded checkout {}", job.order());
        }
    }

    private void needsReview(RefundJob job) {
        setStatus(job, job.refundId(), "REVIEW");
        log.error("Refund needs manual review for superseded checkout {}", job.order());
    }

    private void setStatus(RefundJob job, String refundId, String status) {
        db.update("""
            UPDATE razorpay_superseded_refunds SET provider_refund_id=?, status=? WHERE payment_id=?
            AND status IN ('QUEUED','PENDING')
            """, refundId, status, job.paymentId());
    }

    private record Check(long id, String providerOrder, long amount) { }
    private record RefundJob(String paymentId, long order, long amount, String refundId, String providerOrder) { }
}
