package org.example.service;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.example.entity.Transaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class PartnerGatewayClient {

    private static final Logger log = LoggerFactory.getLogger(PartnerGatewayClient.class);

    public record PartnerDispatchResult(boolean accepted, String partnerReferenceId, String errorMessage) {
    }

    @CircuitBreaker(name = "partnerPayout", fallbackMethod = "fallbackDispatch")
    @Retry(name = "partnerPayout")
    public PartnerDispatchResult dispatchPayout(Transaction transaction) {
        log.info("Dispatching payout txId={} to partner rail for destination={}",
                transaction.getId(), transaction.getDestinationAccountNumber());

        // Deterministic failure hook to test Resilience4j Retry + Circuit Breaker
        if (transaction.getDestinationAccountNumber().startsWith("FAIL-")) {
            throw new IllegalStateException("Simulated downstream banking partner timeout");
        }

        String partnerRef = "PTR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        return new PartnerDispatchResult(true, partnerRef, null);
    }

    @SuppressWarnings("unused")
    private PartnerDispatchResult fallbackDispatch(Transaction transaction, Throwable throwable) {
        log.warn("Partner gateway fallback triggered for txId={}: {}",
                transaction.getId(), throwable.getMessage());
        return new PartnerDispatchResult(false, null, "Partner gateway unavailable: " + throwable.getMessage());
    }
}