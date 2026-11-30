package com.freshmart.api.commerce.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;

@RestController
@ConditionalOnProperty(name = "freshmart.payment.test-webhook-enabled", havingValue = "true")
class RazorpayTestWebhook {
    private static final int MAX_BODY = 131_072;
    private static final Set<String> PAYMENT_EVENTS =
        Set.of("payment.authorized", "payment.captured", "payment.failed");
    private static final Set<String> REFUND_EVENTS =
        Set.of("refund.created", "refund.processed", "refund.failed");

    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final byte[] secret;

    RazorpayTestWebhook(JdbcTemplate db, ObjectMapper mapper,
                        @Value("${freshmart.payment.test-webhook-secret:}") String secret,
                        @Value("${RAZORPAY_KEY_ID:}") String key) {
        if (!key.matches("rzp_test_[A-Za-z0-9]+") || secret.isBlank())
            throw new IllegalStateException("A dedicated Test Mode webhook secret and Test Mode key are required");
        this.db = db;
        this.mapper = mapper;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/api/payment/webhooks/razorpay-test")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.NO_CONTENT)
    void accept(HttpServletRequest request) throws IOException, GeneralSecurityException {
        byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        if (!validSignature(body, request.getHeader("X-Razorpay-Signature"), secret))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        String eventId = request.getHeader("X-Razorpay-Event-Id");
        if (eventId == null || !eventId.matches("[A-Za-z0-9_-]{1,128}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook event ID");

        JsonNode event;
        try {
            event = mapper.readTree(body);
        } catch (IOException ignored) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook event");
        }
        if (event == null || !event.isObject())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook event");

        String type = event.path("event").asText();
        String paymentId;
        if (PAYMENT_EVENTS.contains(type)) {
            paymentId = event.at("/payload/payment/entity/id").asText();
        } else if (REFUND_EVENTS.contains(type)) {
            paymentId = event.at("/payload/refund/entity/payment_id").asText();
        } else {
            return;
        }
        if (!paymentId.matches("pay_[A-Za-z0-9]{1,60}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook payment ID");

        byte[] digest = MessageDigest.getInstance("SHA-256").digest(body);
        try {
            db.update("""
                INSERT INTO razorpay_test_event_inbox(event_id, event_type, payment_id, payload_sha256)
                VALUES (?, ?, ?, ?)
                """, eventId, type, paymentId, digest);
        } catch (DuplicateKeyException duplicate) {
            byte[] existing = db.queryForObject("""
                SELECT payload_sha256 FROM razorpay_test_event_inbox WHERE event_id=?
                """, byte[].class, eventId);
            if (existing == null || !MessageDigest.isEqual(existing, digest))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Webhook event ID collision");
        }
    }

    static boolean validSignature(byte[] body, String signature, byte[] secret)
        throws GeneralSecurityException {
        if (signature == null || !signature.matches("[A-Fa-f0-9]{64}")) return false;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret, "HmacSHA256"));
        return MessageDigest.isEqual(mac.doFinal(body), HexFormat.of().parseHex(signature));
    }
}
