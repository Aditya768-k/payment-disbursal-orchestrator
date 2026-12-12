package org.example.service;

import org.example.dto.AccountResponse;
import org.example.dto.DisbursalEvent;
import org.example.dto.DisbursalRequest;
import org.example.dto.DisbursalResponse;
import org.example.entity.*;
import org.example.exception.InsufficientBalanceException;
import org.example.exception.ResourceNotFoundException;
import org.example.kafka.DisbursalEventProducer;
import org.example.repository.AccountRepository;
import org.example.repository.LedgerEntryRepository;
import org.example.repository.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class DisbursalService {

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final PartnerGatewayClient partnerGatewayClient;
    private final DisbursalEventProducer eventProducer;

    public DisbursalService(AccountRepository accountRepository,
                            TransactionRepository transactionRepository,
                            LedgerEntryRepository ledgerEntryRepository,
                            PartnerGatewayClient partnerGatewayClient,
                            DisbursalEventProducer eventProducer) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.partnerGatewayClient = partnerGatewayClient;
        this.eventProducer = eventProducer;
    }

    @Transactional
    public DisbursalResponse initiateDisbursal(String idempotencyKey, DisbursalRequest request) {
        // 1. Acquire PostgreSQL pessimistic write lock (SELECT ... FOR UPDATE)
        Account sourceAccount = accountRepository.findByAccountNumberForUpdate(request.sourceAccountNumber())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Source account not found: " + request.sourceAccountNumber()));

        if (!sourceAccount.getCurrency().equalsIgnoreCase(request.currency())) {
            throw new IllegalArgumentException(
                    "Currency mismatch: account currency is " + sourceAccount.getCurrency() + " but request is " + request.currency());
        }

        if (sourceAccount.getBalance().compareTo(request.amount()) < 0) {
            throw new InsufficientBalanceException(
                    "Insufficient funds in account " + sourceAccount.getAccountNumber()
                            + ". Available: " + sourceAccount.getBalance() + ", Requested: " + request.amount());
        }

        // 2. Debit source account & append DEBIT ledger entry
        sourceAccount.debit(request.amount());

        Transaction transaction = new Transaction(
                idempotencyKey,
                sourceAccount,
                request.destinationAccountNumber(),
                request.amount(),
                request.currency()
        );
        transactionRepository.save(transaction);

        ledgerEntryRepository.save(new LedgerEntry(
                transaction,
                sourceAccount,
                EntryType.DEBIT,
                request.amount(),
                sourceAccount.getBalance()
        ));

        // 3. Route to external partner via Resilience4j-protected client
        PartnerGatewayClient.PartnerDispatchResult dispatchResult = partnerGatewayClient.dispatchPayout(transaction);

        if (dispatchResult.accepted()) {
            transaction.markProcessing(dispatchResult.partnerReferenceId());
        } else {
            // Automatic double-entry reversal if partner call fails or circuit is open
            sourceAccount.credit(request.amount());
            transaction.markFailed(dispatchResult.errorMessage());
            ledgerEntryRepository.save(new LedgerEntry(
                    transaction,
                    sourceAccount,
                    EntryType.CREDIT,
                    request.amount(),
                    sourceAccount.getBalance()
            ));
        }

        // 4. Publish state transition event to Kafka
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

    @Transactional(readOnly = true)
    public DisbursalResponse getTransaction(UUID transactionId) {
        Transaction tx = transactionRepository.findById(transactionId)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction not found: " + transactionId));
        return DisbursalResponse.from(tx, tx.getSourceAccount().getBalance());
    }

    @Transactional(readOnly = true)
    public AccountResponse getAccount(String accountNumber) {
        Account account = accountRepository.findByAccountNumber(accountNumber)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found: " + accountNumber));
        return AccountResponse.from(account);
    }
}