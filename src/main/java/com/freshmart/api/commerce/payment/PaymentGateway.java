package com.freshmart.api.commerce.payment;

import java.util.List;
import java.util.Optional;

interface PaymentGateway {
    String publicKey();
    RemoteOrder create(long amount, String currency, String receipt);
    Optional<RemoteOrder> find(String receipt);
    boolean verify(String orderId, String paymentId, String signature);
    RemotePayment payment(String id);
    List<RemotePayment> payments(String orderId);

    boolean confirmedUnpaid(String orderId, String receipt, long amount);
    RemoteRefund refund(String paymentId, long amount, String refundId);
    record RemoteRefund(String id, String status) { }

    record RemoteOrder(String id, long amount, String currency, String receipt) { }

    record RemotePayment(String id, String orderId, long amount, String currency, String status) {
        boolean captured() { return "captured".equals(status); }
        boolean authorized() { return "authorized".equals(status); }
    }
}
