package com.calisthenics.backend.recovery.dto;

public record ApproveDeloadRequest(Boolean activate) {
    public boolean activateOrDefault() {
        return Boolean.TRUE.equals(activate);
    }
}
