package org.example.controller;

import jakarta.validation.Valid;
import org.example.dto.AccountResponse;
import org.example.dto.DisbursalRequest;
import org.example.dto.DisbursalResponse;
import org.example.service.DisbursalService;
import org.example.service.IdempotencyService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class DisbursalController {

    private final IdempotencyService idempotencyService;
    private final DisbursalService disbursalService;

    public DisbursalController(IdempotencyService idempotencyService,
                               DisbursalService disbursalService) {
        this.idempotencyService = idempotencyService;
        this.disbursalService = disbursalService;
    }

    @PostMapping("/disbursals")
    public ResponseEntity<DisbursalResponse> createDisbursal(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody DisbursalRequest request) {

        IdempotencyService.ExecutionOutcome outcome = idempotencyService.executeIdempotently(
                idempotencyKey,
                request,
                () -> disbursalService.initiateDisbursal(idempotencyKey, request)
        );

        HttpStatus status = outcome.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header("X-Idempotency-Replayed", String.valueOf(outcome.replayed()))
                .body(outcome.response());
    }

    @GetMapping("/disbursals/{transactionId}")
    public ResponseEntity<DisbursalResponse> getDisbursal(@PathVariable UUID transactionId) {
        return ResponseEntity.ok(disbursalService.getTransaction(transactionId));
    }

    @GetMapping("/accounts/{accountNumber}")
    public ResponseEntity<AccountResponse> getAccount(@PathVariable String accountNumber) {
        return ResponseEntity.ok(disbursalService.getAccount(accountNumber));
    }
}
