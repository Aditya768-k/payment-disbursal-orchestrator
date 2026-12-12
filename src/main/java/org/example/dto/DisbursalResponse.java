package org.example.dto;

import org.example.entity.Transaction;
import org.example.entity.TransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record DisbursalResponse(
        UUID transactionId,
        String idempotencyKey,
        String sourceAccountNumber,
        String destinationAccountNumber,
        BigDecimal amount,
        String currency,
        TransactionStatus status,
        String partnerReferenceId,
        BigDecimal remainingSourceBalance,
        Instant createdAt
) {
    public static DisbursalResponse from(Transaction tx, BigDecimal remainingSourceBalance) {
        return new DisbursalResponse(
                tx.getId(),
                tx.getIdempotencyKey(),
                tx.getSourceAccount().getAccountNumber(),
                tx.getDestinationAccountNumber(),
                tx.getAmount(),
                tx.getCurrency(),
                tx.getStatus(),
                tx.getPartnerReferenceId(),
                remainingSourceBalance,
                tx.getCreatedAt()
        );
    }
}