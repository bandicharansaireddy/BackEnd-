package com.freshmart.api.commerce.payment;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import static org.junit.jupiter.api.Assertions.*;

class RazorpayGatewayTest {
    @Test
    void rejectsMissingAndLiveConfiguration() {
        for (String key : new String[]{"", "rzp_live_Fixture"}) {
            var gateway = new RazorpayGateway(key, "test-fixture");
            assertEquals(503, assertThrows(ResponseStatusException.class, gateway::publicKey).getStatusCode().value());
        }
    }

    @Test
    void officialSdkChecksSignatureAgainstServerOrderId() throws Exception {
        String fixture = "test-fixture-not-a-provider-secret";
        var gateway = new RazorpayGateway("rzp_test_Fixture", fixture);
        assertEquals("rzp_test_Fixture", gateway.publicKey());
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(fixture.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(
            mac.doFinal("order_fixture|pay_fixture".getBytes(StandardCharsets.UTF_8)));
        assertTrue(gateway.verify("order_fixture", "pay_fixture", signature));
        assertFalse(gateway.verify("order_else", "pay_fixture", signature));
    }
}
