package com.freshmart.api.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BrevoOtpDeliveryTest {
    @Test
    void missingCredentialsPermitStartupButRejectResetRequests() {
        var delivery = new BrevoOtpDelivery(new ObjectMapper(), "", "");
        var error = assertThrows(ResponseStatusException.class, delivery::requireAvailable);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
    }
}
