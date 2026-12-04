package com.calisthenics.backend.recovery.exception;

public class RecoveryNotFoundException extends RuntimeException {
    public RecoveryNotFoundException(String message) {
        super(message);
    }
}
