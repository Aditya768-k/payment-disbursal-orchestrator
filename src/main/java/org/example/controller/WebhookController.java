package org.example.controller;

import org.example.dto.DisbursalResponse;
import org.example.service.WebhookService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/webhooks")
public class WebhookController {

    private final WebhookService webhookService;

    public WebhookController(WebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping("/partner")
    public ResponseEntity<DisbursalResponse> handlePartnerWebhook(
            @RequestHeader(value = "X-Signature", required = false) String signature,
            @RequestBody String rawPayload) {
        return ResponseEntity.ok(webhookService.processPartnerCallback(signature, rawPayload));
    }
}