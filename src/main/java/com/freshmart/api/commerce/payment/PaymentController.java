package com.freshmart.api.commerce.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/payment")
class PaymentController {
    private final PaymentService service;

    PaymentController(PaymentService service) { this.service = service; }

    @PostMapping("/create")
    PaymentService.Checkout create(Authentication auth) {
        return service.create(Long.parseLong(auth.getName()));
    }

    @PostMapping("/verify")
    PaymentService.Result verify(Authentication auth, @Valid @RequestBody Verify request) {
        return service.verify(Long.parseLong(auth.getName()), request.order(), request.payment(), request.signature());
    }

    @GetMapping("/pending")
    java.util.Map<String, Boolean> pending(Authentication auth) {
        return java.util.Map.of("pending", service.hasPending(Long.parseLong(auth.getName())));
    }

    @PostMapping("/recover")
    PaymentService.Result recover(Authentication auth, @Valid @RequestBody(required = false) Recover request) {
        return service.recover(Long.parseLong(auth.getName()), request == null ? null : request.orderId());
    }

    record Verify(
        @JsonProperty("razorpay_order_id") @NotBlank @Pattern(regexp = "order_[A-Za-z0-9]{1,56}") String order,
        @JsonProperty("razorpay_payment_id") @NotBlank @Pattern(regexp = "pay_[A-Za-z0-9]{1,58}") String payment,
        @JsonProperty("razorpay_signature") @NotBlank @Pattern(regexp = "[A-Fa-f0-9]{64}") String signature) { }

    record Recover(@Positive Long orderId) { }
}
