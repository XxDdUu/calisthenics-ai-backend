package com.calisthenics.backend.recovery.dto;

public record CompleteReturnRequest(Boolean reactivateSourcePlan) {
    public boolean reactivate() {
        return Boolean.TRUE.equals(reactivateSourcePlan);
    }
}
