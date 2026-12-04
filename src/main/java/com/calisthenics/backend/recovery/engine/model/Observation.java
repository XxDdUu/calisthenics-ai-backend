package com.calisthenics.backend.recovery.engine.model;

/** severity: INFO, WARNING, ALERT */
public record Observation(String code, String text, String severity) {}
