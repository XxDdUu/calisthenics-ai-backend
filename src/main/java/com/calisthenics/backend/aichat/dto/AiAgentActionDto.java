package com.calisthenics.backend.aichat.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Structured, executable application action returned alongside an AI assistant message.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiAgentActionDto {

    /**
     * Action type, e.g. "NAVIGATE".
     */
    private String type;

    /**
     * Registered destination identifier, e.g. "LIVE_ANALYSIS", "WORKOUT_HISTORY".
     */
    private String destination;

    /**
     * Typed navigation parameters, e.g. {"exercise": "Planche"}.
     */
    @Builder.Default
    private Map<String, String> parameters = new LinkedHashMap<>();

    /**
     * User-facing button label, e.g. "Open Planche Live Analysis".
     */
    private String label;

    /**
     * Short description of the action destination.
     */
    private String description;
}
