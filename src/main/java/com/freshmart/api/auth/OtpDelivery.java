package com.freshmart.api.auth;

public interface OtpDelivery {
    default void requireAvailable() { }
    void deliver(String email, String otp);
}
