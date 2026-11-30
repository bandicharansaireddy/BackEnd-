package com.freshmart.api.commerce.payment;

import com.freshmart.api.commerce.payment.PaymentGateway.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "freshmart.payment.test-webhook-enabled=true",
    "freshmart.payment.test-webhook-secret=isolated-webhook-fixture",
    "RAZORPAY_KEY_ID=rzp_test_Fixture"
})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "FRESHMART_PAYMENT_DB_TEST", matches = "true")
class PaymentDatabaseTest {
    @Autowired PaymentService service;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired jakarta.persistence.EntityManagerFactory entityManagerFactory;
    @Autowired com.freshmart.api.auth.JwtTokenService jwtTokenService;
    @MockitoBean PaymentGateway gateway;
    private String provider;

    @org.springframework.test.context.DynamicPropertySource
    static void isolate(org.springframework.test.context.DynamicPropertyRegistry registry) {
        String url = System.getenv("DB_URL");
        if (url == null || !url.matches("jdbc:mysql://(?:127[.]0[.]0[.]1|localhost):[0-9]+/freshmart_payment_[a-z0-9_]+(?:[?].*)?")) {
            throw new IllegalStateException("Use a dedicated loopback freshmart_payment_* test schema.");
        }
        registry.add("spring.datasource.url", () -> url);
    }

    @BeforeEach
    void providerFixtures() {
        provider = "order_" + UUID.randomUUID().toString().replace("-", "");
        when(gateway.publicKey()).thenReturn("rzp_test_Fixture");
        when(gateway.create(anyLong(), eq("INR"), anyString())).thenAnswer(call ->
            new RemoteOrder(provider, call.getArgument(0), "INR", call.getArgument(2)));
    }

    @Test
    void replacementUsesCurrentTotalAndRefundsLateCaptureWithoutFulfillingOldQuote() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "supersessionEnabled", true);
        try {
            long owner = buyer();
            long item = product("149.00", 10);
            long source = add(owner, item, 1);
            var old = service.create(owner);
            String oldProvider = provider;
            when(gateway.confirmedUnpaid(eq(oldProvider), anyString(), eq(old.amount()))).thenReturn(true);
            db.update("UPDATE cart_items SET quantity=3 WHERE id=?", source);
            when(gateway.payments(oldProvider)).thenReturn(List.of(
                new RemotePayment(payment("failed"), oldProvider, old.amount(), "INR", "failed")));
            provider = "order_replacement" + UUID.randomUUID().toString().replace("-", "");
            var replacement = service.create(owner);
            assertEquals(48700, replacement.amount());
            assertNotEquals(old.orderId(), replacement.orderId());
            assertEquals("SUPERSEDED", string("SELECT payment_status FROM orders WHERE id=?", old.orderId()));
            assertEquals(1, number("SELECT quantity FROM checkout_items WHERE order_id=?", old.orderId()));
            assertEquals(replacement, service.create(owner));

            String lateId = payment("late");
            var late = new RemotePayment(lateId, oldProvider, old.amount(), "INR", "captured");
            when(gateway.payments(oldProvider)).thenReturn(List.of(late));
            when(gateway.payment(lateId)).thenReturn(late);
            when(gateway.refund(lateId, old.amount(), null))
                .thenThrow(new IllegalStateException("Lost response"))
                .thenReturn(new RemoteRefund("rfnd_fixture", "processed"));
            var worker = new SupersededPaymentReconciliation(db, new PaymentStore(db), gateway);
            worker.reconcile();
            assertEquals(0, count("order_items", "order_id", old.orderId()));
            assertEquals(10, number("SELECT stock_quantity FROM products WHERE id=?", item));
            assertEquals(3, number("SELECT quantity FROM cart_items WHERE id=?", source));
            db.update("UPDATE razorpay_superseded_refunds SET next_check_at=CURRENT_TIMESTAMP WHERE payment_id=?", lateId);
            worker.reconcile();
            worker.reconcile();
            verify(gateway, times(2)).refund(lateId, old.amount(), null);
            assertEquals("REFUNDED", db.queryForObject(
                "SELECT status FROM razorpay_superseded_refunds WHERE payment_id=?", String.class, lateId));
            assertEquals("SUCCESS", completeReplacement(owner, replacement));
            assertEquals(7, number("SELECT stock_quantity FROM products WHERE id=?", item));
            assertEquals(0, count("cart_items", "id", source));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(service, "supersessionEnabled", false);
        }
    }

    private String completeReplacement(long owner, PaymentService.Checkout quote) {
        String id = payment("replacement");
        captured(quote, id);
        String completed = service.verify(owner, quote.razorpayOrderId(), id, "proof").status();
        assertEquals(completed, service.verify(owner, quote.razorpayOrderId(), id, "proof").status());
        return completed;
    }


    @Test
    void onlySignedWebhookEventsAreDurablyAcceptedAndDeduplicated() throws Exception {
        String eventId = "evt_" + UUID.randomUUID();
        String body = """
            {"event":"payment.captured","payload":{"payment":{"entity":{"id":"pay_Fixture"}}}}
            """;
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(
            "isolated-webhook-fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = java.util.HexFormat.of().formatHex(
            mac.doFinal(body.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        String path = "/api/payment/webhooks/razorpay-test";

        mvc.perform(post(path).header("X-Razorpay-Event-Id", eventId)
            .header("X-Razorpay-Signature", signature).content(body + " "))
            .andExpect(status().isUnauthorized());
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM razorpay_test_event_inbox WHERE event_id=?", Integer.class, eventId));

        for (int delivery = 0; delivery < 2; delivery++) {
            mvc.perform(post(path).header("X-Razorpay-Event-Id", eventId)
                .header("X-Razorpay-Signature", signature).content(body))
                .andExpect(status().isNoContent());
        }
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM razorpay_test_event_inbox WHERE event_id=?", Integer.class, eventId));
        assertEquals("pay_Fixture", db.queryForObject("SELECT payment_id FROM razorpay_test_event_inbox WHERE event_id=?", String.class, eventId));
        assertEquals(1, db.queryForObject("""
            SELECT COUNT(*) FROM razorpay_test_event_inbox WHERE event_id=? AND processed_at IS NULL
            """, Integer.class, eventId));
    }


    @Test
    void changedBasketAfterDismissalAndFailedAttemptKeepsOriginalQuoteRecoverable() {
        long owner = buyer();
        long item = product("149.00", 10);
        long source = add(owner, item, 1);
        var quote = service.create(owner);
        assertEquals(18900, quote.amount());

        db.update("UPDATE cart_items SET quantity=2 WHERE id=?", source);
        when(gateway.payments(provider)).thenReturn(List.of());
        assertStatus(409, () -> service.create(owner));
        when(gateway.payments(provider)).thenReturn(List.of(
            new RemotePayment(payment("failed"), provider, quote.amount(), "INR", "failed")));
        assertStatus(409, () -> service.create(owner));
        assertEquals(1, number("SELECT quantity FROM checkout_items WHERE order_id=?", quote.orderId()));
        assertEquals(2, number("SELECT quantity FROM cart_items WHERE id=?", source));
        assertEquals(10, number("SELECT stock_quantity FROM products WHERE id=?", item));
        assertEquals(0, count("order_items", "order_id", quote.orderId()));
        verify(gateway, times(1)).create(anyLong(), eq("INR"), anyString());

        when(gateway.payments(provider)).thenReturn(List.of(
            new RemotePayment(payment("late"), provider, quote.amount(), "INR", "captured")));
        assertEquals("SUCCESS", service.recover(owner, quote.orderId()).status());
        assertEquals("SUCCESS", service.recover(owner, quote.orderId()).status());
        assertEquals(9, number("SELECT stock_quantity FROM products WHERE id=?", item));
        assertEquals(1, number("SELECT quantity FROM cart_items WHERE id=?", source));
        assertEquals(1, count("order_items", "order_id", quote.orderId()));
    }

    @Test
    void anonymousPaymentRoutesAreProtected() throws Exception {
        mvc.perform(post("/api/payment/create")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/payment/verify")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/payment/recover")).andExpect(status().isUnauthorized());
    }

    @Test
    void quotesExactBoundaryAndReusesThePendingCheckout() {
        for (String[] example : List.of(new String[]{"498.99","53899"}, new String[]{"499.00","49900"}, new String[]{"499.01","49901"})) {
            provider = "order_" + UUID.randomUUID().toString().replace("-", "");
            long owner = buyer();
            add(owner, product(example[0], 2), 1);
            var quote = service.create(owner);
            assertEquals(Long.parseLong(example[1]), quote.amount());
            assertEquals("PENDING", quote.status());
            assertEquals("INR", quote.currency());
            assertEquals("rzp_test_Fixture", quote.keyId());
            assertEquals(provider, quote.razorpayOrderId());
            assertEquals(1, count("checkout_items","order_id", quote.orderId()));
            assertEquals(0, count("order_items","order_id", quote.orderId()));
            assertEquals(quote, service.create(owner));
        }
        verify(gateway, times(3)).create(anyLong(), eq("INR"), anyString());
    }

    @Test
    void rejectsEmptyAndUnavailableCartBeforeMakingAnOrder() {
        long owner = buyer();
        assertStatus(400, () -> service.create(owner));
        add(owner, product("499.00", 0), 1);
        assertStatus(409, () -> service.create(owner));
        verify(gateway, never()).create(anyLong(), anyString(), anyString());
    }

    @Test
    void verificationUsesSnapshotAndPreservesAdditionalCartUnits() {
        long owner = buyer();
        long item = product("149.37", 10);
        long addedLater = product("499.00", 8);
        long source = add(owner, item, 2);
        var quote = service.create(owner);
        assertEquals(33874, quote.amount());
        assertStatus(404, () -> service.verify(buyer(), provider, payment("valid"), "proof"));
        assertStatus(404, () -> service.verify(owner, "order_unknown", payment("valid"), "proof"));
        db.update("UPDATE products SET price_inr=188.00 WHERE id=?", item);
        db.update("UPDATE cart_items SET quantity=3 WHERE id=?", source);
        add(owner, addedLater, 1);
        captured(quote, payment("valid"));
        assertEquals("SUCCESS", service.verify(owner, provider, payment("valid"), "proof").status());
        assertEquals(new BigDecimal("149.37"), db.queryForObject(
            "SELECT unit_price_inr FROM order_items WHERE order_id=?", BigDecimal.class, quote.orderId()));
        assertEquals(2, number("SELECT quantity FROM order_items WHERE order_id=?", quote.orderId()));
        assertEquals(new BigDecimal("338.74"), db.queryForObject(
            "SELECT total_inr FROM orders WHERE id=?", BigDecimal.class, quote.orderId()));
        assertEquals(8, number("SELECT stock_quantity FROM products WHERE id=?", item));
        assertEquals(1, number("SELECT quantity FROM cart_items WHERE id=?", source));
        assertEquals(2, number("SELECT COUNT(*) FROM cart_items i JOIN carts c ON i.cart_id=c.id WHERE c.user_id=?", owner));
        assertEquals("SUCCESS", service.verify(owner, provider, payment("valid"), "proof").status());
        assertStatus(400, () -> service.verify(owner, provider, payment("valid"), "fake"));
        assertEquals(1, count("order_items","order_id", quote.orderId()));
        assertEquals(8, number("SELECT stock_quantity FROM products WHERE id=?", item));
        assertEquals(1, number("SELECT quantity FROM cart_items WHERE id=?", source));
    }

    @Test
    void invalidSignatureCannotCompleteAndLaterCaptureIsRetainedForReview() {
        long owner = buyer();
        long source = add(owner, product("10.25", 5), 1);
        var quote = service.create(owner);
        assertStatus(400, () -> service.verify(owner, provider, payment("conflict"), "fake"));
        assertEquals("FAILED", string("SELECT status FROM orders WHERE id=?", quote.orderId()));
        assertEquals(1, count("cart_items","id",source));
        captured(quote, payment("conflict"));
        assertStatus(409, () -> service.verify(owner, provider, payment("conflict"), "proof"));
        assertEquals("REVIEW", string("SELECT payment_status FROM orders WHERE id=?", quote.orderId()));
        assertEquals(payment("conflict"), string("SELECT razorpay_payment_id FROM orders WHERE id=?", quote.orderId()));
        assertEquals(0, count("order_items","order_id",quote.orderId()));
    }

    @Test
    void checksAssociationAmountCurrencyAndCaptureBeforeCompleting() {
        long owner = buyer();
        long source = add(owner, product("499.00", 3), 1);
        var quote = service.create(owner);
        when(gateway.verify(provider, payment("checks"), "proof")).thenReturn(true);
        for (RemotePayment data : List.of(
            new RemotePayment(payment("checks"), "order_other", quote.amount(), "INR", "captured"),
            new RemotePayment(payment("checks"), provider, quote.amount(), "INR", "authorized"),
            new RemotePayment(payment("checks"), provider, quote.amount() - 1, "INR", "captured"),
            new RemotePayment(payment("checks"), provider, quote.amount(), "USD", "captured"))) {
            when(gateway.payment(payment("checks"))).thenReturn(data);
            assertStatus(409, () -> service.verify(owner, provider, payment("checks"), "proof"));
            assertEquals("PENDING", string("SELECT status FROM orders WHERE id=?", quote.orderId()));
            assertEquals(1, count("cart_items","id",source));
            assertEquals(0, count("order_items","order_id",quote.orderId()));
        }
    }

    @Test
    void receiptRecoveryDoesNotCreateAnotherProviderOrderAndClearsPurchasedCart() {
        long owner = buyer();
        long source = add(owner, product("499.00", 2), 1);
        when(gateway.create(anyLong(), eq("INR"), anyString())).thenThrow(new IllegalStateException("Fixture lost response"));
        assertThrows(IllegalStateException.class, () -> service.create(owner));
        String receipt = string("SELECT payment_receipt FROM orders WHERE checkout_owner=?", owner);
        when(gateway.find(receipt)).thenReturn(java.util.Optional.of(new RemoteOrder(provider, 49900, "INR", receipt)));
        when(gateway.payments(provider)).thenReturn(List.of(new RemotePayment(payment("recovered"),provider,49900,"INR","captured")));
        assertEquals("SUCCESS", service.recover(owner, null).status());
        verify(gateway, times(1)).create(anyLong(), eq("INR"), eq(receipt));
        assertEquals(0, count("cart_items","id",source));
    }

    @Test
    void laterStockConflictRetainsEvidenceAndCanBeRetriedAfterStockRestoration() {
        long owner = buyer();
        long product = product("499.00", 2);
        long source = add(owner, product, 1);
        var quote = service.create(owner);
        db.update("UPDATE products SET stock_quantity=0 WHERE id=?", product);
        captured(quote,payment("stock"));
        assertStatus(409, () -> service.verify(owner,provider,payment("stock"),"proof"));
        assertEquals(payment("stock"), string("SELECT razorpay_payment_id FROM orders WHERE id=?", quote.orderId()));
        assertEquals(1, count("cart_items","id",source));
        db.update("UPDATE products SET stock_quantity=2 WHERE id=?", product);
        assertEquals("SUCCESS", service.verify(owner,provider,payment("stock"),"proof").status());
    }

    @Test
    void failedLocalCommitRollsBackItemsStockAndCartMutation() {
        long owner = buyer();
        long item = product("499.00", 3);
        long source = add(owner, item, 1);
        var quote = service.create(owner);
        long other = buyer();
        db.update("""
            INSERT INTO orders(user_id,subtotal_inr,delivery_fee_inr,total_inr,full_name,razorpay_payment_id)
            VALUES (?,0,0,0,'Fixture',?)
            """, other, payment("collision"));
        captured(quote,payment("collision"));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
            () -> service.verify(owner,provider,payment("collision"),"proof"));
        assertEquals(0, count("order_items","order_id",quote.orderId()));
        assertEquals(3, number("SELECT stock_quantity FROM products WHERE id=?", item));
        assertEquals(1, count("cart_items","id",source));
        assertEquals("PENDING", string("SELECT status FROM orders WHERE id=?", quote.orderId()));
    }

    @Test
    void concurrentCreationDoesNotCallProviderTwice() throws Exception {
        long owner = buyer();
        add(owner, product("499.00", 2), 1);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        when(gateway.create(anyLong(), eq("INR"), anyString())).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                throw new IllegalStateException("Fixture was not released");
            return new RemoteOrder(provider, call.getArgument(0), "INR", call.getArgument(2));
        });
        var started = java.util.concurrent.CompletableFuture.supplyAsync(() -> service.create(owner));
        try {
            assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS));
            assertStatus(409, () -> service.create(owner));
        } finally {
            release.countDown();
        }
        assertEquals("PENDING", started.get(10, java.util.concurrent.TimeUnit.SECONDS).status());
        verify(gateway, times(1)).create(anyLong(), eq("INR"), anyString());
        assertEquals(1, count("orders", "checkout_owner", owner));
    }

    @Test
    void concurrentVerificationFinalizesEachPurchasedLineOnce() throws Exception {
        long owner = buyer();
        long product = product("149.00", 8);
        long cartItem = add(owner, product, 2);
        var checkout = service.create(owner);
        String paymentId = payment("concurrent");
        when(gateway.verify(provider, paymentId, "proof")).thenReturn(true);
        var requests = new java.util.concurrent.CyclicBarrier(2);
        when(gateway.payment(paymentId)).thenAnswer(call -> {
            requests.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return new RemotePayment(paymentId, provider, checkout.amount(), "INR", "captured");
        });
        var workers = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> service.verify(owner, provider, paymentId, "proof"));
            var second = workers.submit(() -> service.verify(owner, provider, paymentId, "proof"));
            assertEquals(new PaymentService.Result(checkout.orderId(), "SUCCESS"),
                first.get(15, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(new PaymentService.Result(checkout.orderId(), "SUCCESS"),
                second.get(15, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            workers.shutdownNow();
        }
        assertEquals(1, count("order_items", "order_id", checkout.orderId()));
        assertEquals(6, number("SELECT stock_quantity FROM products WHERE id=?", product));
        assertEquals(0, count("cart_items", "id", cartItem));
        assertEquals(1, count("orders", "user_id", owner));
    }

    @Test
    void pendingQuoteCannotBeReopenedAfterStockFallsOrPriceChanges() {
        long owner = buyer();
        long product = product("499.00", 2);
        add(owner, product, 1);
        var quote = service.create(owner);
        db.update("UPDATE products SET stock_quantity=0 WHERE id=?", product);
        assertStatus(409, () -> service.create(owner));
        db.update("UPDATE products SET stock_quantity=2,price_inr=600 WHERE id=?", product);
        assertStatus(409, () -> service.create(owner));
        assertEquals("PENDING", string("SELECT status FROM orders WHERE id=?", quote.orderId()));
        verify(gateway, times(1)).create(anyLong(), eq("INR"), anyString());
    }

    @Test
    void authenticatedHttpCheckoutIgnoresClientOwnerAndTotals() throws Exception {
        long buyer = buyer();
        long other = buyer();
        add(buyer, product("499.00", 2), 1);
        mvc.perform(post("/api/payment/create")
            .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(Long.toString(buyer)))
            .contentType("application/json")
            .content("{\"userId\":" + other + ",\"amount\":1,\"shipping\":-99,\"status\":\"SUCCESS\"}"))
            .andExpect(status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.amount").value(49900))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("PENDING"));
        assertEquals(1, count("orders", "checkout_owner", buyer));
        assertEquals(0, count("orders", "checkout_owner", other));
    }

    @Test
    void orderHistoryPreservesPriceAndEnforcesOwnership() throws Exception {
        long owner = buyer();
        long other = buyer();
        long item = product("149.00", 10);
        add(owner, item, 2);
        var quote = service.create(owner);
        var paid = payment("history");
        captured(quote, paid);
        service.verify(owner, provider, paid, "proof");
        db.update("UPDATE products SET price_inr=199.00 WHERE id=?", item);
        db.update("INSERT INTO product_images(product_id,image_url,position) VALUES (?, ?, 1), (?, ?, 0)",
            item, "https://example.test/later.png", item, "https://example.test/first.png");
        db.update("""
            INSERT INTO orders(user_id,status,payment_status,subtotal_inr,delivery_fee_inr,total_inr,full_name)
            VALUES (?, 'PLACED', 'DEMO_UNPAID', 1, 0, 1, 'Fixture buyer'),
                   (?, 'FAILED', 'FAILED', 1, 0, 1, 'Fixture buyer'),
                   (?, 'PENDING', 'REVIEW', 1, 0, 1, 'Fixture buyer')
            """, owner, owner, owner);
        var auth = user(Long.toString(owner));
        mvc.perform(get("/api/orders")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/orders").with(auth).param("userId", Long.toString(other)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.username").isNotEmpty())
            .andExpect(jsonPath("$.orders.length()").value(1))
            .andExpect(jsonPath("$.orders[0].id").value(quote.orderId()))
            .andExpect(jsonPath("$.orders[0].items[0].quantity").value(2))
            .andExpect(jsonPath("$.orders[0].items[0].unitPriceInr").value(149.0))
            .andExpect(jsonPath("$.orders[0].items[0].lineTotalInr").value(298.0))
            .andExpect(jsonPath("$.orders[0].totalInr").value(338.0))
            .andExpect(jsonPath("$.orders[0].items[0].imageUrl").value("https://example.test/first.png"))
            .andExpect(jsonPath("$.orders[0].fullName").doesNotExist());
        var otherAuth = user(Long.toString(other));
        mvc.perform(get("/api/orders").with(otherAuth).param("userId", Long.toString(owner)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.orders").isEmpty());
        mvc.perform(get("/api/orders/{id}", quote.orderId()).with(otherAuth)).andExpect(status().isNotFound());
        mvc.perform(get("/api/orders/{id}", quote.orderId()).with(auth)).andExpect(status().isOk());
        var withoutImage = product("10.25", 4);
        add(owner, withoutImage, 2);
        add(owner, item, 1);
        providerFixtures();
        var second = service.create(owner);
        var secondPayment = payment("history2");
        captured(second, secondPayment);
        service.verify(owner, provider, secondPayment, "proof");
        db.update("UPDATE orders SET created_at='2026-11-27 00:00:00' WHERE id IN (?,?)",
            quote.orderId(), second.orderId());
        mvc.perform(get("/api/orders").with(auth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.orders[0].id").value(second.orderId()))
            .andExpect(jsonPath("$.orders[1].id").value(quote.orderId()))
            .andExpect(jsonPath("$.orders[0].items.length()").value(2))
            .andExpect(jsonPath("$.orders[0].items[?(@.productId == " + withoutImage + ")].imageUrl[0]").doesNotExist());
        var statistics = entityManagerFactory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        boolean previousStatistics = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            statistics.clear();
            mvc.perform(get("/api/orders").with(auth).param("size", "1")
                    .contentType("application/json").content("{\"userId\":" + other + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orders[0].id").value(second.orderId()))
                .andExpect(jsonPath("$.totalElements").value(2));
            assertTrue(statistics.getPrepareStatementCount() <= 5, "Order history must batch related reads");
        } finally {
            statistics.setStatisticsEnabled(previousStatistics);
        }


    }

    @Test
    void orderHistoryRejectsInvalidExpiredAndRevokedSessions() throws Exception {
        String username = "history-" + UUID.randomUUID().toString().substring(0, 12);
        String password = "Fixture-Password56!";
        mvc.perform(post("/api/users/register").contentType("application/json")
                .content("{\"username\":\"" + username + "\",\"email\":\"" + username +
                    "@example.test\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isCreated());
        var login = mvc.perform(post("/api/auth/login").contentType("application/json")
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isOk()).andReturn();
        var cookie = login.getResponse().getCookie("authToken");
        assertNotNull(cookie);
        mvc.perform(get("/api/orders").cookie(cookie)).andExpect(status().isOk())
            .andExpect(jsonPath("$.username").value(username));
        mvc.perform(get("/api/orders").header("Authorization", "Bearer invalid-jwt"))
            .andExpect(status().isUnauthorized());
        var jwt = jwtTokenService.parse(cookie.getValue());
        String expired = jwtTokenService.issueSession(Long.valueOf(jwt.getSubject()), username, "CUSTOMER",
            jwt.getId(), java.time.Instant.now().minusSeconds(90), 15);
        mvc.perform(get("/api/orders").header("Authorization", "Bearer " + expired))
            .andExpect(status().isUnauthorized());
        db.update("UPDATE refresh_sessions SET revoked_at=NOW() WHERE id=(SELECT refresh_session_id FROM tokens WHERE id=?)", jwt.getId());
        mvc.perform(get("/api/orders").cookie(cookie)).andExpect(status().isUnauthorized());
    }

    private void captured(PaymentService.Checkout quote, String paymentId) {
        when(gateway.verify(provider, paymentId, "proof")).thenReturn(true);
        when(gateway.payment(paymentId)).thenReturn(new RemotePayment(paymentId, provider, quote.amount(), "INR", "captured"));
    }

    private String payment(String scenario) { return "pay_" + provider.substring(6) + scenario; }

    private long buyer() {
        String id = UUID.randomUUID().toString();
        db.update("INSERT INTO users(username, email, full_name, password_hash) VALUES (?,?,'Fixture buyer','fixture')",
            id, id + "@example.test");
        return db.queryForObject("SELECT id FROM users WHERE username=?",Long.class,id);
    }

    private long product(String price, int stock) {
        String name = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO products(category_id,name,description,price_inr,unit,stock_quantity)
            SELECT MIN(id),?,'Fixture',?,'each',? FROM categories
            """, name, new BigDecimal(price), stock);
        return db.queryForObject("SELECT id FROM products WHERE name=?",Long.class,name);
    }

    private long add(long owner, long product, int quantity) {
        db.update("INSERT IGNORE INTO carts(user_id) VALUES (?)",owner);
        long cart = db.queryForObject("SELECT id FROM carts WHERE user_id=?",Long.class,owner);
        db.update("INSERT INTO cart_items(cart_id,product_id,quantity) VALUES (?,?,?)",cart,product,quantity);
        return db.queryForObject("SELECT id FROM cart_items WHERE cart_id=? AND product_id=?",Long.class,cart,product);
    }

    private int count(String table, String column, long value) {
        return number("SELECT COUNT(*) FROM " + table + " WHERE " + column + "=?",value);
    }
    private int number(String sql, long value) { return db.queryForObject(sql,Integer.class,value); }
    private String string(String sql, long value) { return db.queryForObject(sql,String.class,value); }
    private static void assertStatus(int expected, org.junit.jupiter.api.function.Executable action) {
        assertEquals(expected, assertThrows(ResponseStatusException.class,action).getStatusCode().value());
    }

    @Autowired com.freshmart.api.admin.AdminController adminProducts;
    @Autowired com.freshmart.api.commerce.cart.CartService cartService;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;

    @Test
    void productDeletionPreservesPaidHistoryAndClearsOnlyMatchingCartLines() {
        long product = product("200.00", 30);
        long other = product("99.00", 30);
        long purchaser = buyer();
        add(purchaser, product, 2);
        var quote = service.create(purchaser);
        String captured = payment("history");
        when(gateway.verify(provider, captured, "fixture")).thenReturn(true);
        when(gateway.payment(captured)).thenReturn(new RemotePayment(captured, provider, quote.amount(), "INR", "captured"));
        assertEquals("SUCCESS", service.verify(purchaser, provider, captured, "fixture").status());
        var before = db.queryForMap("SELECT * FROM orders WHERE id=?", quote.orderId());
        var items = db.queryForList("SELECT * FROM order_items WHERE order_id=?", quote.orderId());
        long first = buyer();
        long second = buyer();
        add(first, product, 2);
        add(first, other, 1);
        add(second, product, 3);
        var original = cartService.get(first);
        assertEquals(0, original.summary().shippingInr().compareTo(BigDecimal.ZERO));
        var admin = adminAuthentication();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(admin);
        try {
            transactions.executeWithoutResult(tx -> {
                adminProducts.deleteProduct(product);
                assertEquals(0, count("cart_items", "product_id", product));
                tx.setRollbackOnly();
            });
            assertEquals(2, count("cart_items", "product_id", product));
            assertEquals(1, number("SELECT active FROM products WHERE id=?", product));
            adminProducts.deleteProduct(product);
            adminProducts.deleteProduct(product);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        assertEquals(0, number("SELECT active FROM products WHERE id=?", product));
        assertEquals(0, count("cart_items", "product_id", product));
        assertEquals(1, count("cart_items", "product_id", other));
        assertEquals(1, cartService.get(first).items().size());
        assertEquals(0, cartService.get(first).summary().shippingInr().compareTo(new BigDecimal("40.00")));
        assertEquals(0, cartService.get(second).summary().shippingInr().compareTo(BigDecimal.ZERO));
        assertStatus(409, () -> cartService.add(second, product, BigDecimal.ONE, false));
        assertStatus(400, () -> service.create(second));
        assertEquals(before, db.queryForMap("SELECT * FROM orders WHERE id=?", quote.orderId()));
        assertEquals(items, db.queryForList("SELECT * FROM order_items WHERE order_id=?", quote.orderId()));
    }

    @Test
    void deletionRejectsUnresolvedSnapshotsIncludingCapturedReview() throws Exception {
        long product = product("600.00", 20);
        long buyer = buyer();
        add(buyer, product, 2);
        var quote = service.create(buyer);
        var snapshot = db.queryForList("SELECT * FROM checkout_items WHERE order_id=?", quote.orderId());
        deleteAsAdminExpectConflict(product);
        when(gateway.payments(provider)).thenReturn(List.of(new RemotePayment(payment("review"), provider,
            quote.amount() + 1, "INR", "captured")));
        assertStatus(409, () -> service.recover(buyer, quote.orderId()));
        assertEquals("REVIEW", string("SELECT payment_status FROM orders WHERE id=?", quote.orderId()));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/admin/products/delete")
            .param("productId", Long.toString(product)).with(user("fixture-admin").roles("ADMIN")))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.message").value("This product belongs to an unresolved checkout. Resolve the payment before deleting it."));
        deleteAsAdminExpectConflict(product);
        assertEquals(snapshot, db.queryForList("SELECT * FROM checkout_items WHERE order_id=?", quote.orderId()));
        assertEquals(1, count("cart_items", "product_id", product));
        assertEquals(1, number("SELECT active FROM products WHERE id=?", product));
    }

    @Test
    void deletionSerializesWithCartAddAndCheckoutReservation() throws Exception {
        for (boolean checkout : new boolean[]{false, true}) {
            long product = product("600.00", 10);
            long owner = buyer();
            if (checkout) add(owner, product, 1);
            var ready = new java.util.concurrent.CyclicBarrier(2);
            var workers = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                var delete = workers.submit(() -> {
                    ready.await(10, java.util.concurrent.TimeUnit.SECONDS);
                    org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(adminAuthentication());
                    try {
                        adminProducts.deleteProduct(product);
                        return true;
                    } catch (ResponseStatusException ex) {
                        assertEquals(409, ex.getStatusCode().value());
                        return false;
                    } finally {
                        org.springframework.security.core.context.SecurityContextHolder.clearContext();
                    }
                });
                var purchase = workers.submit(() -> {
                    ready.await(10, java.util.concurrent.TimeUnit.SECONDS);
                    try {
                        if (checkout) service.create(owner);
                        else cartService.add(owner, product, BigDecimal.ONE, false);
                        return true;
                    } catch (ResponseStatusException ex) {
                        assertTrue(List.of(400, 409).contains(ex.getStatusCode().value()));
                        return false;
                    }
                });
                boolean deleted = delete.get(15, java.util.concurrent.TimeUnit.SECONDS);
                boolean completed = purchase.get(15, java.util.concurrent.TimeUnit.SECONDS);
                if (checkout) assertNotEquals(deleted, completed);
                else assertTrue(deleted);
                assertEquals(deleted ? 0 : 1, number("SELECT active FROM products WHERE id=?", product));
                assertEquals(deleted ? 0 : 1, count("cart_items", "product_id", product));
            } finally {
                workers.shutdownNow();
            }
        }
    }

    private void deleteAsAdminExpectConflict(long product) {
        var context = org.springframework.security.core.context.SecurityContextHolder.getContext();
        context.setAuthentication(adminAuthentication());
        try {
            assertStatus(409, () -> adminProducts.deleteProduct(product));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    private static org.springframework.security.core.Authentication adminAuthentication() {
        return org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
            "fixture-admin", null, org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_ADMIN"));
    }

}
