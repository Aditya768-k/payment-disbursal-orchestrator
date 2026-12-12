package org.example.dto;

import org.example.entity.TransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record DisbursalEvent(
        UUID eventId,
        UUID transactionId,
        String idempotencyKey,
        String sourceAccountNumber,
        String destinationAccountNumber,
        BigDecimal amount,
        String currency,
        TransactionStatus status,
        String partnerReferenceId,
        Instant occurredAt
) {
}