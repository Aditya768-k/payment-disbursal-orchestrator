package org.example.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.example.dto.DisbursalEvent;
import org.example.dto.DisbursalResponse;
import org.example.dto.PartnerWebhookPayload;
import org.example.entity.*;
import org.example.exception.InvalidWebhookSignatureException;
import org.example.exception.ResourceNotFoundException;
import org.example.kafka.DisbursalEventProducer;
import org.example.repository.AccountRepository;
import org.example.repository.LedgerEntryRepository;
import org.example.repository.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class WebhookService {

    private static final Logger log = LoggerFactory.getLogger(WebhookService.class);
    private static final String HMAC_ALGO = "HmacSHA256";

    private final String hmacSecret;
    private final ObjectMapper objectMapper;
    private final Validator validator;
    private final TransactionRepository transactionRepository;
    private final AccountRepository accountRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final DisbursalEventProducer eventProducer;

    public WebhookService(@Value("${app.webhook.hmac-secret}") String hmacSecret,
                          ObjectMapper objectMapper,
                          Validator validator,
                          TransactionRepository transactionRepository,
                          AccountRepository accountRepository,
                          LedgerEntryRepository ledgerEntryRepository,
                          DisbursalEventProducer eventProducer) {
        this.hmacSecret = hmacSecret;
        this.objectMapper = objectMapper;
        this.validator = validator;
        this.transactionRepository = transactionRepository;
        this.accountRepository = accountRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.eventProducer = eventProducer;
    }

    @Transactional
    public DisbursalResponse processPartnerCallback(String providedSignature, String rawPayload) {
        verifyHmacSignature(providedSignature, rawPayload);
        PartnerWebhookPayload payload = parseAndValidate(rawPayload);

        Transaction transaction = transactionRepository.findById(payload.transactionId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Transaction not found for webhook: " + payload.transactionId()));

        // Idempotent webhook handling: ignore duplicate callbacks for terminal transactions
        if (transaction.getStatus() == TransactionStatus.COMPLETED
                || transaction.getStatus() == TransactionStatus.FAILED) {
            log.info("Ignoring duplicate webhook for terminal txId={} in status={}",
                    transaction.getId(), transaction.getStatus());
            return DisbursalResponse.from(transaction, transaction.getSourceAccount().getBalance());
        }

        Account sourceAccount = accountRepository.findByIdForUpdate(transaction.getSourceAccount().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Source account not found"));

        if ("SUCCESS".equalsIgnoreCase(payload.status())) {
            transaction.markCompleted(payload.partnerReferenceId());
        } else if ("FAILED".equalsIgnoreCase(payload.status())) {
            String reason = payload.failureReason() != null ? payload.failureReason() : "Partner reported failure";
            transaction.markFailed(reason);

            // Reversal entry: credit funds back to source account
            sourceAccount.credit(transaction.getAmount());
            ledgerEntryRepository.save(new LedgerEntry(
                    transaction,
                    sourceAccount,
                    EntryType.CREDIT,
                    transaction.getAmount(),
                    sourceAccount.getBalance()
            ));
        } else {
            throw new IllegalArgumentException("Unsupported webhook status: " + payload.status());
        }

        eventProducer.publish(new DisbursalEvent(
                UUID.randomUUID(),
                transaction.getId(),
                transaction.getIdempotencyKey(),
                sourceAccount.getAccountNumber(),
                transaction.getDestinationAccountNumber(),
                transaction.getAmount(),
                transaction.getCurrency(),
                transaction.getStatus(),
                transaction.getPartnerReferenceId(),
                Instant.now()
        ));

        return DisbursalResponse.from(transaction, sourceAccount.getBalance());
    }

    private void verifyHmacSignature(String providedSignature, String rawPayload) {
        if (providedSignature == null || providedSignature.isBlank()) {
            throw new InvalidWebhookSignatureException("Missing X-Signature header");
        }
        String normalized = providedSignature.startsWith("sha256=")
                ? providedSignature.substring(7)
                : providedSignature;

        String expected = computeHmacSha256(rawPayload);
        boolean valid = MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                normalized.toLowerCase().getBytes(StandardCharsets.UTF_8)
        );
        if (!valid) {
            throw new InvalidWebhookSignatureException("HMAC-SHA256 signature verification failed");
        }
    }

    private String computeHmacSha256(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(new SecretKeySpec(hmacSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGO));
            byte[] rawHmac = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(rawHmac);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", e);
        }
    }

    private PartnerWebhookPayload parseAndValidate(String rawPayload) {
        try {
            PartnerWebhookPayload payload = objectMapper.readValue(rawPayload, PartnerWebhookPayload.class);
            Set<ConstraintViolation<PartnerWebhookPayload>> violations = validator.validate(payload);
            if (!violations.isEmpty()) {
                String msg = violations.stream()
                        .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                        .collect(Collectors.joining(", "));
                throw new IllegalArgumentException("Invalid webhook payload: " + msg);
            }
            return payload;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Malformed webhook JSON payload: " + e.getMessage());
        }
    }
}