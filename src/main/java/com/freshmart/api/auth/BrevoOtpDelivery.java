package com.freshmart.api.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

@Service
@Profile("render")
class BrevoOtpDelivery implements OtpDelivery {
    private static final Logger log = LoggerFactory.getLogger(BrevoOtpDelivery.class);
    private static final URI ENDPOINT = URI.create("https://api.brevo.com/v3/smtp/email");
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Semaphore inFlight = new Semaphore(8);
    private final ObjectMapper mapper;
    private final String apiKey;
    private final String sender;

    BrevoOtpDelivery(ObjectMapper mapper, @Value("${BREVO_API_KEY:}") String apiKey,
                    @Value("${BREVO_SENDER_EMAIL:}") String sender) {
        if (apiKey.isBlank() || sender.isBlank()) throw new IllegalStateException("Brevo reset-email settings are required");
        this.mapper = mapper;
        this.apiKey = apiKey;
        this.sender = sender;
    }

    @Override
    public void requireAvailable() {
        if (apiKey.isBlank() || sender.isBlank()) {
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                "Password reset email is temporarily unavailable. Please try again later.");
        }
    }

    @Override
    public void deliver(String email, String otp) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                send(email, otp);
            }
        });
    }

    private void send(String email, String otp) {
        if (!inFlight.tryAcquire()) {
            log.warn("Reset email deferred by the delivery concurrency limit");
            return;
        }
        try {
            String body = mapper.writeValueAsString(Map.of(
                "sender", Map.of("email", sender, "name", "FreshMart"),
                "to", List.of(Map.of("email", email)),
                "subject", "Your FreshMart password reset code",
                "textContent", "Your FreshMart verification code is " + otp +
                    ". It expires in five minutes. If you did not request it, ignore this email."));
            var request = HttpRequest.newBuilder(ENDPOINT)
                .timeout(Duration.ofSeconds(8))
                .header("api-key", apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
            client.sendAsync(request, HttpResponse.BodyHandlers.discarding()).whenComplete((response, failure) -> {
                inFlight.release();
                if (failure != null) log.warn("Reset email provider request failed");
                else if (response.statusCode() != 201)
                    log.warn("Reset email provider returned HTTP {}", response.statusCode());
            });
        } catch (Exception ignored) {
            inFlight.release();
            log.warn("Could not prepare reset email provider request");
        }
    }
}
