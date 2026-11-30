package com.freshmart.api.commerce.payment;

import com.razorpay.*;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

@Component
class RazorpayGateway implements PaymentGateway {
    private final java.net.http.HttpClient refundClient = java.net.http.HttpClient.newBuilder()
        .connectTimeout(java.time.Duration.ofSeconds(5)).build();
    private final String key;
    private final String secret;

    RazorpayGateway(@Value("${RAZORPAY_KEY_ID:}") String key,
                    @Value("${RAZORPAY_KEY_SECRET:}") String secret) {
        this.key = key.trim();
        this.secret = secret.trim();
    }

    public String publicKey() {
        if (!key.matches("rzp_test_[A-Za-z0-9]+") || secret.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Razorpay Test Mode is not configured. Your basket is unchanged.");
        }
        return key;
    }

    public RemoteOrder create(long amount, String currency, String receipt) {
        return call(client -> order(client.orders.create(new JSONObject().put("amount", amount)
            .put("currency", currency).put("receipt", receipt).put("partial_payment", false))));
    }

    public Optional<RemoteOrder> find(String receipt) {
        return call(client -> {
            var matches = client.orders.fetchAll(new JSONObject().put("receipt", receipt).put("count", 2))
                .stream().map(RazorpayGateway::order).filter(remote -> receipt.equals(remote.receipt())).toList();
            if (matches.size() > 1) throw new IllegalStateException("Ambiguous checkout receipt");
            return matches.stream().findFirst();
        });
    }

    public boolean verify(String orderId, String paymentId, String signature) {
        publicKey();
        try {
            return Utils.verifyPaymentSignature(new JSONObject().put("razorpay_order_id", orderId)
                .put("razorpay_payment_id", paymentId).put("razorpay_signature", signature), secret);
        } catch (RazorpayException e) {
            throw providerError();
        }
    }

    public RemotePayment payment(String id) {
        return call(client -> paymentRow(client.payments.fetch(id)));
    }

    public List<RemotePayment> payments(String orderId) {
        return call(client -> client.orders.fetchPayments(orderId).stream()
            .map(RazorpayGateway::paymentRow).toList());
    }

    public boolean confirmedUnpaid(String orderId, String receipt, long amount) {
        return call(client -> {
            JSONObject row = client.orders.fetch(orderId).toJson();
            return orderId.equals(row.getString("id")) && receipt.equals(row.getString("receipt"))
                && row.getLong("amount") == amount && row.getLong("amount_paid") == 0
                && "INR".equals(row.getString("currency"))
                && List.of("created", "attempted").contains(row.getString("status"));
        });
    }

    public RemoteRefund refund(String paymentId, long amount, String refundId) {
        publicKey();
        if (!paymentId.matches("pay_[A-Za-z0-9]+") || (refundId != null && !refundId.matches("rfnd_[A-Za-z0-9]+")))
            throw providerError();
        String path = "/v1/payments/" + paymentId + "/refund";
        if (refundId != null) path = "/v1/payments/" + paymentId + "/refunds/" + refundId;
        String basic = java.util.Base64.getEncoder().encodeToString(
            (key + ":" + secret).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("https://api.razorpay.com" + path))
            .timeout(java.time.Duration.ofSeconds(10)).header("Authorization", "Basic " + basic);
        if (refundId == null) {
            request.header("Content-Type", "application/json")
                .header("X-Refund-Idempotency", "freshmart-superseded-" + paymentId)
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                    new JSONObject().put("amount", amount).put("speed", "normal").toString()));
        }
        try {
            var response = refundClient.send(request.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) throw providerError();
            var body = new JSONObject(response.body());
            String id = body.getString("id");
            if (!id.matches("rfnd_[A-Za-z0-9]+") || (refundId != null && !refundId.equals(id))
                || !paymentId.equals(body.getString("payment_id")) || body.getLong("amount") != amount
                || !List.of("", "INR").contains(body.optString("currency"))) throw providerError();
            return new RemoteRefund(id, body.getString("status"));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw providerError();
        } catch (java.io.IOException | org.json.JSONException failure) {
            throw providerError();
        }
    }

    private static RemoteOrder order(Entity row) {
        JSONObject json = row.toJson();
        return new RemoteOrder(json.getString("id"), json.getLong("amount"),
            json.getString("currency"), json.getString("receipt"));
    }

    private static RemotePayment paymentRow(Entity row) {
        JSONObject json = row.toJson();
        return new RemotePayment(json.getString("id"), json.getString("order_id"),
            json.getLong("amount"), json.getString("currency"), json.getString("status"));
    }

    private <T> T call(Operation<T> operation) {
        String publicKey = publicKey();
        try {
            return operation.execute(new RazorpayClient(publicKey, secret));
        } catch (RazorpayException | RuntimeException e) {
            throw providerError();
        }
    }

    private static ResponseStatusException providerError() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
            "Razorpay could not confirm this request. Check the existing payment before trying again.");
    }

    @FunctionalInterface
    private interface Operation<T> { T execute(RazorpayClient client) throws RazorpayException; }
}
