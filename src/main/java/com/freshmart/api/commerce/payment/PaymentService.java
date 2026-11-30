package com.freshmart.api.commerce.payment;

import com.freshmart.api.commerce.cart.CartPricing;
import com.freshmart.api.commerce.payment.PaymentGateway.RemoteOrder;
import com.freshmart.api.commerce.payment.PaymentGateway.RemotePayment;
import com.freshmart.api.commerce.payment.PaymentStore.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
class PaymentService {
    private static final String INR = "INR";
    private static final BigDecimal MAX_TOTAL = new BigDecimal("99999999.99");
    private final PaymentStore store;
    private final PaymentGateway gateway;
    private final TransactionTemplate transaction;
    @org.springframework.beans.factory.annotation.Value("${freshmart.payment.supersession-enabled:false}")
    private boolean supersessionEnabled;

    PaymentService(PaymentStore store, PaymentGateway gateway, TransactionTemplate transaction) {
        this.store = store;
        this.gateway = gateway;
        this.transaction = transaction;
    }

    Checkout create(long owner) {
        String key = gateway.publicKey();
        Reservation reservation = Objects.requireNonNull(transaction.execute(tx -> reserve(owner)));
        Pending order = resolveProvider(owner, reservation.order(), reservation.fresh());
        if (!reservation.fresh()) {
            var payments = gateway.payments(order.providerOrder());
            for (var payment : payments) {
                if (payment.captured()) {
                    Result result = complete(owner, order, payment);
                    return checkout(key, order, reservation.customer(), result.status());
                }
            }
            if (payments.stream().anyMatch(payment -> !"failed".equals(payment.status())))
                throw conflict("Your earlier payment is still being checked. Please try again shortly.");

            boolean unpaid = supersessionEnabled &&
                gateway.confirmedUnpaid(order.providerOrder(), order.receipt(), order.paise());
            Reservation replacement = transaction.execute(tx -> {
                Customer customer = store.lockCustomer(owner);
                Pending current = store.slot(owner).orElseThrow(() ->
                    conflict("Checkout changed. Please try again."));
                if (current.id() != order.id() || !"CHECKOUT_READY".equals(current.paymentStatus()))
                    throw conflict("Checkout changed or is under review. Check payment status.");
                List<Line> snapshot = store.snapshot(order.id());
                List<Line> basket = store.basket(owner);
                if (sameBasket(basket, snapshot)) {
                    if (!available(snapshot))
                        throw conflict("A basket item is unavailable or exceeds available stock.");
                    return null;
                }
                if (!supersessionEnabled)
                    throw conflict("Your basket changed during checkout. Restore the quoted basket or contact support about the existing checkout.");
                if (!unpaid) throw conflict("Your earlier payment is still being checked. Please try again shortly.");
                store.supersede(owner, order.id());
                return reserveNew(owner, customer, basket);
            });
            if (replacement != null) {
                Pending newOrder = resolveProvider(owner, replacement.order(), true);
                return checkout(key, newOrder, replacement.customer(), "PENDING");
            }
        }
        return checkout(key, order, reservation.customer(), "PENDING");
    }

    private Reservation reserve(long owner) {
        Customer customer = store.lockCustomer(owner);
        var existing = store.slot(owner);
        if (existing.isPresent()) return new Reservation(existing.get(), customer, false);
        return reserveNew(owner, customer, store.basket(owner));
    }

    private Reservation reserveNew(long owner, Customer customer, List<Line> lines) {
        if (lines.isEmpty()) throw error(HttpStatus.BAD_REQUEST, "Your cart is empty.");
        if (!available(lines)) throw conflict("A basket item is unavailable or exceeds available stock.");
        BigDecimal subtotal = lines.stream().map(Line::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal shipping = CartPricing.shipping(subtotal, lines.stream().mapToLong(Line::quantity).sum());
        BigDecimal total = subtotal.add(shipping);
        if (total.compareTo(new BigDecimal("1.00")) < 0 || total.compareTo(MAX_TOTAL) > 0)
            throw error(HttpStatus.BAD_REQUEST, "The basket total is outside the supported payment range.");
        String receipt = "fm-" + UUID.randomUUID();
        return new Reservation(store.insert(owner, customer, receipt, subtotal, shipping, lines), customer, true);
    }

    private Pending resolveProvider(long owner, Pending order, boolean fresh) {
        if (order.providerOrder() != null) return order;
        RemoteOrder provider = fresh ? gateway.create(order.paise(), INR, order.receipt())
            : gateway.find(order.receipt()).orElseThrow(() -> conflict(
                "An earlier checkout is still being confirmed. Check payment status or contact support with receipt " + order.receipt()));
        if (!order.receipt().equals(provider.receipt()) || provider.amount() != order.paise()
            || !INR.equals(provider.currency()) || !provider.id().matches("order_[A-Za-z0-9]+"))
            throw conflict("The provider order does not match the saved checkout.");
        return Objects.requireNonNull(transaction.execute(tx -> {
            store.lockCustomer(owner);
            Pending current = store.byId(owner, order.id());
            if (current.providerOrder() == null) store.attach(order.id(), provider.id());
            else if (!current.providerOrder().equals(provider.id())) throw conflict("Conflicting provider order.");
            return store.byId(owner, order.id());
        }));
    }

    Result verify(long owner, String providerOrder, String paymentId, String signature) {
        Pending order = store.byProvider(owner, providerOrder)
            .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Payment order not found."));
        if (!gateway.verify(order.providerOrder(), paymentId, signature)) {
            transaction.executeWithoutResult(tx -> {
                store.lockCustomer(owner);
                store.badSignature(order.id());
            });
            throw error(HttpStatus.BAD_REQUEST, "Payment signature is invalid.");
        }
        if ("SUCCESS".equals(order.status())) return completed(order, paymentId);
        RemotePayment payment = gateway.payment(paymentId);
        if (!paymentId.equals(payment.id())) throw conflict("Razorpay returned an unexpected payment.");
        return complete(owner, order, payment);
    }

    boolean hasPending(long owner) { return store.slot(owner).isPresent(); }

    Result recover(long owner, Long id) {
        gateway.publicKey();
        Pending order = id == null ? store.slot(owner).orElseThrow(() -> conflict("No payment is awaiting recovery."))
            : store.byId(owner, id);
        if ("SUCCESS".equals(order.status())) return completed(order, order.paymentId());
        Pending ready = resolveProvider(owner, order, false);
        return gateway.payments(ready.providerOrder()).stream().filter(RemotePayment::captured)
            .findFirst().map(payment -> complete(owner, ready, payment))
            .orElseThrow(() -> conflict("No captured payment is confirmed yet. Check status again before paying twice."));
    }

    private Result complete(long owner, Pending order, RemotePayment payment) {
        if (!order.providerOrder().equals(payment.orderId()) || !payment.id().matches("pay_[A-Za-z0-9]+"))
            throw conflict("Payment is not associated with this checkout.");
        if (!payment.captured()) throw conflict("Payment is not captured yet. Check payment status again.");

        Result result = Objects.requireNonNull(transaction.execute(tx -> {
            store.lockCustomer(owner);
            Pending current = store.byId(owner, order.id());
            if ("SUCCESS".equals(current.status())) return completed(current, payment.id());
            if ("SUPERSEDED".equals(current.paymentStatus())) {
                if (payment.amount() != current.paise() || !INR.equals(payment.currency()))
                    throw conflict("The earlier payment needs manual review.");
                store.queueRefund(current.id(), payment);
                return new Result(order.id(), "REFUND_PENDING");
            }
            if (current.paymentId() != null && !current.paymentId().equals(payment.id()))
                throw conflict("Another payment is already recorded for this checkout.");
            List<Line> lines = store.snapshot(order.id());
            String reason = null;
            if (payment.amount() != current.paise() || !INR.equals(payment.currency())) reason = "AMOUNT_OR_CURRENCY";
            else if (!"PENDING".equals(current.status())) reason = "CONFLICTING_ORDER_STATE";
            else if (lines.isEmpty() || !available(lines)) reason = "STOCK_UNAVAILABLE";
            if (reason != null) {
                store.review(order.id(), payment.id(), reason);
                return new Result(order.id(), "REVIEW");
            }
            store.finish(owner, order.id(), payment.id(), lines);
            return new Result(order.id(), "SUCCESS");
        }));
        if ("REFUND_PENDING".equals(result.status()))
            throw conflict("A payment reached an earlier checkout. Its refund is being checked.");
        if ("REVIEW".equals(result.status())) throw conflict("Payment was captured and is under review. Do not pay again.");
        return result;
    }

    private static Result completed(Pending order, String paymentId) {
        if (!Objects.equals(order.paymentId(), paymentId)) throw conflict("Checkout already completed with another payment.");
        return new Result(order.id(), "SUCCESS");
    }

    private boolean available(List<Line> lines) {
        for (Line line : lines) if (!store.lockAvailable(line)) return false;
        return true;
    }

    private static boolean sameBasket(List<Line> basket, List<Line> snapshot) {
        if (basket.size() != snapshot.size()) return false;
        for (int i = 0; i < basket.size(); i++) {
            var live = basket.get(i);
            var saved = snapshot.get(i);
            if (live.productId() != saved.productId() || live.quantity() != saved.quantity()
                || live.price().compareTo(saved.price()) != 0) return false;
        }
        return true;
    }

    private static Checkout checkout(String key, Pending order, Customer customer, String status) {
        return new Checkout(order.id(), order.providerOrder(), order.paise(), INR, key,
            customer.name(), customer.email(), status);
    }

    private static ResponseStatusException conflict(String message) { return error(HttpStatus.CONFLICT, message); }
    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    private record Reservation(Pending order, Customer customer, boolean fresh) { }
    record Checkout(long orderId, String razorpayOrderId, long amount, String currency, String keyId,
                    String name, String email, String status) { }
    record Result(long orderId, String status) { }
}
