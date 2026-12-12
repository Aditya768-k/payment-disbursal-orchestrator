package org.example.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

public record PartnerWebhookPayload(
        @NotNull(message = "transactionId is required")
        UUID transactionId,

        @NotBlank(message = "partnerReferenceId is required")
        String partnerReferenceId,

        @NotBlank(message = "status is required")
        String status,

        BigDecimal settledAmount,
        String failureReason
) {
}