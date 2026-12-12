package org.example.kafka;

import org.example.dto.DisbursalEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class DisbursalEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(DisbursalEventConsumer.class);

    @KafkaListener(
            topics = "${app.kafka.topics.disbursal-events}",
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onDisbursalEvent(DisbursalEvent event) {
        log.info("[AUDIT CONSUMER] Received eventId={} | txId={} | status={} | amount={} {} | partnerRef={}",
                event.eventId(),
                event.transactionId(),
                event.status(),
                event.amount(),
                event.currency(),
                event.partnerReferenceId());
    }
}