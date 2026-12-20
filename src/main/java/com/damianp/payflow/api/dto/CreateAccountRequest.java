package com.damianp.payflow.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateAccountRequest(
        @NotBlank(message = "ownerName is required")
        @Size(max = 120, message = "ownerName must be at most 120 characters")
        String ownerName,
        @Size(min = 3, max = 3, message = "currency must be a 3-letter ISO code")
        String currency
) {
}
