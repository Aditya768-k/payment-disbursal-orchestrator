package org.example;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.dto.DisbursalRequest;
import org.example.entity.EntryType;
import org.example.entity.LedgerEntry;
import org.example.entity.TransactionStatus;
import org.example.repository.AccountRepository;
import org.example.repository.LedgerEntryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class DisbursalIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.1"));

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    @Value("${app.webhook.hmac-secret}")
    private String hmacSecret;

    @Test
    void shouldExecuteIdempotentDisbursalAndReconcileSignedWebhook() throws Exception {
        DisbursalRequest request = new DisbursalRequest(
                "ACC-ESCROW-001",
                "BENEF-7744",
                new BigDecimal("5000.00"),
                "INR"
        );
        String body = objectMapper.writeValueAsString(request);

        // 1. Initial payout creates transaction (201 Created)
        MvcResult firstResult = mockMvc.perform(post("/api/v1/disbursals")
                        .header("Idempotency-Key", "it-key-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Idempotency-Replayed", "false"))
                .andExpect(jsonPath("$.status").value("PROCESSING"))
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(firstResult.getResponse().getContentAsString());
        UUID txId = UUID.fromString(createdJson.get("transactionId").asText());
        String partnerRef = createdJson.get("partnerReferenceId").asText();

        // 2. Duplicate retry replays cached response (200 OK) without a second debit
        mockMvc.perform(post("/api/v1/disbursals")
                        .header("Idempotency-Key", "it-key-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.transactionId").value(txId.toString()));

        BigDecimal balanceAfterDebit = accountRepository.findByAccountNumber("ACC-ESCROW-001")
                .orElseThrow().getBalance();
        assertThat(balanceAfterDebit).isEqualByComparingTo("495000.0000");

        // 3. Signed partner webhook reconciles transaction to COMPLETED
        String webhookBody = """
                {
                  "transactionId": "%s",
                  "partnerReferenceId": "%s",
                  "status": "SUCCESS",
                  "settledAmount": 5000.00
                }
                """.formatted(txId, partnerRef);

        mockMvc.perform(post("/api/v1/webhooks/partner")
                        .header("X-Signature", "sha256=" + hmacSha256(webhookBody))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(TransactionStatus.COMPLETED.name()));
    }

    @Test
    void shouldAutoRefundLedgerWhenPartnerFails() throws Exception {
        BigDecimal initialBalance = accountRepository.findByAccountNumber("ACC-ESCROW-001")
                .orElseThrow().getBalance();

        DisbursalRequest failingRequest = new DisbursalRequest(
                "ACC-ESCROW-001",
                "FAIL-PARTNER-99",
                new BigDecimal("1500.00"),
                "INR"
        );

        MvcResult result = mockMvc.perform(post("/api/v1/disbursals")
                        .header("Idempotency-Key", "it-key-fail-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(failingRequest)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andReturn();

        UUID txId = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString())
                .get("transactionId").asText());

        // Verify double-entry DEBIT + CREDIT reversal entries exist and balance is intact
        List<LedgerEntry> entries = ledgerEntryRepository.findByTransactionIdOrderByCreatedAtAsc(txId);
        assertThat(entries).extracting(LedgerEntry::getEntryType)
                .containsExactly(EntryType.DEBIT, EntryType.CREDIT);

        BigDecimal finalBalance = accountRepository.findByAccountNumber("ACC-ESCROW-001")
                .orElseThrow().getBalance();
        assertThat(finalBalance).isEqualByComparingTo(initialBalance);
    }

    private String hmacSha256(String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(hmacSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }
}