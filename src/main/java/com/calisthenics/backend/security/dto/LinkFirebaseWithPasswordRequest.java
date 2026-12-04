package com.calisthenics.backend.security.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class LinkFirebaseWithPasswordRequest {

    @NotBlank(message = "Firebase ID Token is required")
    private String idToken;

    @NotBlank(message = "Password is required")
    private String password;
}
