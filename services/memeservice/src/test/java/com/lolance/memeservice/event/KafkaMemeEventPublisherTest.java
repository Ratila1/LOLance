package com.lolance.memeservice.event;

import com.lolance.memeservice.model.enums.DelistReason;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KafkaMemeEventPublisherTest {

    @Mock
    private ObjectProvider<KafkaTemplate<String, String>> kafkaTemplateProvider;
    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void publishesMemeDelistedWithExpectedTopicKeyAndHeaders() {
        when(kafkaTemplateProvider.getIfAvailable()).thenReturn(kafkaTemplate);
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<>());

        KafkaMemeEventPublisher publisher = new KafkaMemeEventPublisher(
            kafkaTemplateProvider,
            new ObjectMapper(),
            true
        );

        UUID memeId = UUID.randomUUID();
        UUID newsId = UUID.randomUUID();
        publisher.publishMemeDelisted(MemeDelisted.of(memeId, "STONKS", DelistReason.BANNED, newsId));

        ArgumentCaptor<ProducerRecord<String, String>> recordCaptor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(recordCaptor.capture());

        ProducerRecord<String, String> record = recordCaptor.getValue();
        assertThat(record.topic()).isEqualTo(KafkaTopics.MEMES);
        assertThat(record.key()).isEqualTo("STONKS");
        assertThat(new String(record.headers().lastHeader("event-type").value(), StandardCharsets.UTF_8))
            .isEqualTo("MemeDelisted");
        assertThat(new String(record.headers().lastHeader("event-id").value(), StandardCharsets.UTF_8))
            .isNotBlank();
        assertThat(new String(record.headers().lastHeader("traceparent").value(), StandardCharsets.UTF_8))
            .matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
        assertThat(new String(record.headers().lastHeader("schema-version").value(), StandardCharsets.UTF_8))
            .isEqualTo("1");
        assertThat(record.value()).contains("\"ticker\":\"STONKS\"").contains("\"reason\":\"BANNED\"");
    }

    @Test
    void skipsPublishingWhenKafkaDisabled() {
        KafkaMemeEventPublisher publisher = new KafkaMemeEventPublisher(
            kafkaTemplateProvider,
            new ObjectMapper(),
            false
        );

        publisher.publishHypeEvent(HypeEvent.of(UUID.randomUUID(), "STONKS", ReactionType.LIKE, 10, "api"));

        verify(kafkaTemplateProvider, never()).getIfAvailable();
    }
}
