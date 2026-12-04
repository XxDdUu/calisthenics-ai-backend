package com.calisthenics.backend.aichat.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.ZonedDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiMessageResponse {

    private Long id;
    private Long conversationId;
    private String role;
    private String content;
    private String intent;
    private String metadata;
    @Builder.Default
    private List<AiAgentActionDto> actions = List.of();
    private ZonedDateTime createdAt;
}
