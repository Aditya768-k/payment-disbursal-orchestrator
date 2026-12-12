package org.example.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.dto.DisbursalRequest;
import org.example.dto.DisbursalResponse;
import org.example.entity.IdempotencyRecord;
import org.example.entity.IdempotencyStatus;
import org.example.exception.IdempotencyConflictException;
import org.example.exception.RequestInProgressException;
import org.example.repository.IdempotencyRecordRepository;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Supplier;

@Service
public class IdempotencyService {

    private static final Duration LOCK_TTL = Duration.ofSeconds(30);
    private static final Duration RECORD_TTL = Duration.ofHours(24);

    private final StringRedisTemplate redisTemplate;
    private final IdempotencyRecordRepository idempotencyRepository;
    private final ObjectMapper objectMapper;

    public IdempotencyService(StringRedisTemplate redisTemplate,
                              IdempotencyRecordRepository idempotencyRepository,
                              ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.idempotencyRepository = idempotencyRepository;
        this.objectMapper = objectMapper;
    }

    public record ExecutionOutcome(DisbursalResponse response, boolean replayed) {
    }

    public ExecutionOutcome executeIdempotently(String idempotencyKey,
                                                DisbursalRequest request,
                                                Supplier<DisbursalResponse> action) {
        String requestHash = computeRequestHash(request);

        Optional<IdempotencyRecord> existing = idempotencyRepository.findById(idempotencyKey);
        if (existing.isPresent()) {
            return resolveExistingRecord(existing.get(), requestHash);
        }

        String lockKey = "idem:lock:" + idempotencyKey;
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, "LOCKED", LOCK_TTL);
        if (!Boolean.TRUE.equals(acquired)) {
            throw new RequestInProgressException(
                    "A request with Idempotency-Key '" + idempotencyKey + "' is currently being processed.");
        }

        try {
            Optional<IdempotencyRecord> postLockCheck = idempotencyRepository.findById(idempotencyKey);
            if (postLockCheck.isPresent()) {
                return resolveExistingRecord(postLockCheck.get(), requestHash);
            }

            DisbursalResponse response = action.get();

            IdempotencyRecord record = new IdempotencyRecord(
                    idempotencyKey,
                    requestHash,
                    Instant.now().plus(RECORD_TTL)
            );
            record.complete(serialize(response), 201);
            idempotencyRepository.save(record);

            return new ExecutionOutcome(response, false);
        } finally {
            redisTemplate.delete(lockKey);
        }
    }

    private ExecutionOutcome resolveExistingRecord(IdempotencyRecord record, String incomingHash) {
        if (!record.getRequestHash().equals(incomingHash)) {
            throw new IdempotencyConflictException(
                    "Idempotency-Key '" + record.getIdempotencyKey() + "' was already used with a different request payload.");
        }
        if (record.getStatus() == IdempotencyStatus.IN_PROGRESS) {
            throw new RequestInProgressException(
                    "A request with Idempotency-Key '" + record.getIdempotencyKey() + "' is currently being processed.");
        }
        DisbursalResponse cachedResponse = deserialize(record.getResponsePayload());
        return new ExecutionOutcome(cachedResponse, true);
    }

    private String computeRequestHash(DisbursalRequest request) {
        String canonical = String.join("|",
                request.sourceAccountNumber().trim(),
                request.destinationAccountNumber().trim(),
                request.amount().stripTrailingZeros().toPlainString(),
                request.currency().trim()
        );
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    private String serialize(DisbursalResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize idempotency response", e);
        }
    }

    private DisbursalResponse deserialize(String json) {
        try {
            return objectMapper.readValue(json, DisbursalResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize cached idempotency response", e);
        }
    }
}