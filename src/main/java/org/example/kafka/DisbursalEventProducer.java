package org.example.kafka;

import org.example.dto.DisbursalEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
public class DisbursalEventProducer {

    private static final Logger log = LoggerFactory.getLogger(DisbursalEventProducer.class);

    private final KafkaTemplate<String, DisbursalEvent> kafkaTemplate;
    private final String topicName;

    public DisbursalEventProducer(KafkaTemplate<String, DisbursalEvent> kafkaTemplate,
                                  @Value("${app.kafka.topics.disbursal-events}") String topicName) {
        this.kafkaTemplate = kafkaTemplate;
        this.topicName = topicName;
    }

    public void publish(DisbursalEvent event) {
        String key = event.transactionId().toString();
        kafkaTemplate.send(topicName, key, event)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Failed to publish DisbursalEvent {} for tx {}: {}",
                                event.eventId(), key, ex.getMessage());
                    } else {
                        log.info("Published DisbursalEvent status={} for tx={} to partition={} offset={}",
                                event.status(),
                                key,
                                result.getRecordMetadata().partition(),
                                result.getRecordMetadata().offset());
                    }
                });
    }
}