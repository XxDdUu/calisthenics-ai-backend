package com.calisthenics.backend.recovery.exception;

public class RecoveryConflictException extends RuntimeException {
    public RecoveryConflictException(String message) {
        super(message);
    }
}
