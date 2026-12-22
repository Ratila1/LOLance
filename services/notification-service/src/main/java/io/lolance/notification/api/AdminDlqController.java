package io.lolance.notification.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rabbitmq.client.GetResponse;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.dispatch.NotificationPublisher;
import io.lolance.notification.dispatch.SentNotificationRepository;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.lolance.notification.observability.LogMasker;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.support.DefaultMessagePropertiesConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/admin/dlq")
@Tag(name = "Admin — DLQ")
@SecurityRequirement(name = "adminToken")
public class AdminDlqController {

    private static final Logger log = LoggerFactory.getLogger(AdminDlqController.class);
    private static final int MAX_REPLAY_BATCH = 10_000;

    private final RabbitTemplate rabbitTemplate;
    private final RabbitAdmin rabbitAdmin;
    private final NotificationPublisher publisher;
    private final SentNotificationRepository sentRepo;
    private final NotificationProperties props;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final LogMasker logMasker = new LogMasker();
    private final DefaultMessagePropertiesConverter propertiesConverter = new DefaultMessagePropertiesConverter();

    public AdminDlqController(RabbitTemplate rabbitTemplate,
                              RabbitAdmin rabbitAdmin,
                              NotificationPublisher publisher,
                              SentNotificationRepository sentRepo,
                              NotificationProperties props) {
        this.rabbitTemplate = rabbitTemplate;
        this.rabbitAdmin = rabbitAdmin;
        this.publisher = publisher;
        this.sentRepo = sentRepo;
        this.props = props;
    }

    @GetMapping
    @Operation(
            summary = "Просмотр сообщений в DLQ",
            description = "Возвращает количество сообщений в очереди notify.dlq и предпросмотр до limit (1..500) сообщений без удаления их из очереди."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Состояние DLQ",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = DlqBrowseResponse.class))),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-Admin-Token",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "403", description = "Недостаточно прав (требуется роль ADMIN)",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public DlqBrowseResponse listDlq(
            @Parameter(description = "Максимальное количество возвращаемых сообщений (ограничивается диапазоном 1..500)", example = "50")
            @RequestParam(defaultValue = "50") int limit) {
        int clampedLimit = Math.max(1, Math.min(limit, 500));
        String dlqName = props.bus().dlq();
        log.info("event=admin_call action=dlq_list path=/admin/dlq limit={}", clampedLimit);

        QueueInformation info = rabbitAdmin.getQueueInfo(dlqName);
        long count = info != null ? info.getMessageCount() : 0L;

        List<DlqMessageEntry> messages = rabbitTemplate.execute(channel -> {
            List<DlqMessageEntry> result = new ArrayList<>();
            List<Long> tags = new ArrayList<>();
            for (int i = 0; i < clampedLimit; i++) {
                GetResponse response = channel.basicGet(dlqName, false);
                if (response == null) {
                    break;
                }
                tags.add(response.getEnvelope().getDeliveryTag());
                Map<String, Object> headers = response.getProps().getHeaders() != null
                        ? response.getProps().getHeaders()
                        : Map.of();
                String rawPayload = new String(response.getBody(), StandardCharsets.UTF_8);
                result.add(new DlqMessageEntry(maskDlqPayload(rawPayload), headers));
            }
            for (long tag : tags) {
                channel.basicNack(tag, false, true);
            }
            return result;
        });

        return new DlqBrowseResponse(count, messages != null ? messages : List.of());
    }

    @PostMapping("/replay")
    @Operation(
            summary = "Переотправить все сообщения из DLQ",
            description = "Вычитывает все сообщения из notify.dlq, сбрасывает счётчик попыток и публикует их повторно в очередь отправки."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Сообщения поставлены на повторную отправку",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = DlqReplayResponse.class))),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-Admin-Token",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "403", description = "Недостаточно прав (требуется роль ADMIN)",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public DlqReplayResponse replayAll() {
        String dlqName = props.bus().dlq();
        log.info("event=admin_call action=dlq_replay_all path=/admin/dlq/replay");

        QueueInformation info = rabbitAdmin.getQueueInfo(dlqName);
        int maxToReplay = info != null ? (int) Math.min(MAX_REPLAY_BATCH, info.getMessageCount()) : MAX_REPLAY_BATCH;
        if (maxToReplay <= 0) {
            return new DlqReplayResponse(0);
        }

        MessageConverter converter = rabbitTemplate.getMessageConverter();
        Integer replayed = rabbitTemplate.execute(channel -> {
            int count = 0;
            for (int i = 0; i < maxToReplay; i++) {
                GetResponse response = channel.basicGet(dlqName, false);
                if (response == null) {
                    break;
                }
                long tag = response.getEnvelope().getDeliveryTag();
                try {
                    var amqpProps = propertiesConverter
                            .toMessageProperties(response.getProps(), response.getEnvelope(), StandardCharsets.UTF_8.name());
                    Message message = new Message(response.getBody(), amqpProps);
                    Object converted = converter.fromMessage(message);
                    if (converted instanceof SendNotification notification) {
                        var reset = new SendNotification(
                                notification.notificationId(),
                                notification.subscriptionId(),
                                notification.playerId(),
                                notification.chatId(),
                                notification.kind(),
                                notification.text(),
                                notification.digestDay(),
                                notification.createdAt(),
                                0
                        );
                        sentRepo.markRetryScheduled(reset, 0);
                        publisher.publish(reset);
                    } else {
                        message.getMessageProperties().setHeader("x-attempt", 0);
                        rabbitTemplate.send(props.bus().exchange(), "send", message);
                    }
                    channel.basicAck(tag, false);
                    count++;
                } catch (Exception ex) {
                    channel.basicNack(tag, false, true);
                    throw ex;
                }
            }
            return count;
        });
        return new DlqReplayResponse(replayed != null ? replayed : 0);
    }

    @PostMapping("/{notificationId}/replay")
    @Operation(
            summary = "Переотправить одно уведомление из DLQ",
            description = "Повторно ставит в очередь уведомление по notificationId, если оно находится в статусе FAILED_PERMANENT."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Уведомление поставлено на повторную отправку"),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-Admin-Token",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "403", description = "Недостаточно прав (требуется роль ADMIN)",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "404", description = "Уведомление не найдено",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "409", description = "Уведомление не находится в статусе FAILED_PERMANENT",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<Void> replayOne(
            @Parameter(description = "Идентификатор уведомления", example = "sub-123:trade-456")
            @PathVariable String notificationId) {
        String safeId = LogMasker.sanitizeLogValue(notificationId);
        log.info("event=admin_call action=dlq_replay_one path=/admin/dlq/{}/replay notificationId={}", safeId, safeId);
        var record = sentRepo.findById(notificationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "DLQ entry not found: " + safeId));

        String status = record.getStatus();
        if (!SentNotificationStatus.FAILED_PERMANENT.name().equals(status) || !Boolean.TRUE.equals(record.getInDlq())) {
            throw new ConflictException("Only FAILED_PERMANENT notifications in DLQ can be replayed, current status: " + status);
        }

        var notification = new SendNotification(
                record.getNotificationId(),
                record.getSubscriptionId(),
                record.getPlayerId(),
                record.getChatId(),
                NotificationKind.valueOf(record.getKind()),
                record.getText(),
                record.getDigestDay(),
                record.getCreatedAt(),
                0
        );

        sentRepo.markRetryScheduled(notification, 0);
        publisher.publish(notification);
        removeFromDlq(notificationId);
        return ResponseEntity.ok().build();
    }

    private void removeFromDlq(String notificationId) {
        String dlqName = props.bus().dlq();
        QueueInformation info = rabbitAdmin.getQueueInfo(dlqName);
        int maxScan = info != null ? (int) Math.min(MAX_REPLAY_BATCH, Math.max(1, info.getMessageCount())) : MAX_REPLAY_BATCH;

        rabbitTemplate.execute(channel -> {
            List<Long> requeueTags = new ArrayList<>();
            for (int i = 0; i < maxScan; i++) {
                GetResponse response = channel.basicGet(dlqName, false);
                if (response == null) {
                    break;
                }
                long tag = response.getEnvelope().getDeliveryTag();
                if (matchesNotificationId(response.getBody(), notificationId)) {
                    channel.basicAck(tag, false);
                    break;
                }
                requeueTags.add(tag);
            }
            for (long tag : requeueTags) {
                channel.basicNack(tag, false, true);
            }
            return null;
        });
    }

    private String maskDlqPayload(String rawPayload) {
        if (rawPayload == null || rawPayload.isBlank()) {
            return rawPayload;
        }
        try {
            var node = objectMapper.readTree(rawPayload);
            if (node instanceof ObjectNode obj) {
                var chatIdNode = obj.get("chatId");
                if (chatIdNode != null && !chatIdNode.isNull()) {
                    if (chatIdNode.isIntegralNumber()) {
                        obj.put("chatId", LogMasker.maskChatId(chatIdNode.asLong()));
                    } else {
                        String text = chatIdNode.asText();
                        obj.put("chatId", "***" + text.substring(Math.max(0, text.length() - 4)));
                    }
                }
                return objectMapper.writeValueAsString(obj);
            }
        } catch (Exception ignored) {
            // Non-JSON payload fallback
        }
        return logMasker.mask(rawPayload);
    }

    private boolean matchesNotificationId(byte[] body, String notificationId) {
        try {
            var tree = objectMapper.readTree(body);
            return notificationId.equals(tree.path("notificationId").asText(null));
        } catch (Exception ignored) {
            return false;
        }
    }

    @Schema(description = "Состояние очереди DLQ")
    public record DlqBrowseResponse(
            @Schema(description = "Общее количество сообщений в очереди notify.dlq", example = "0")
            long count,
            @Schema(description = "Предпросмотр сообщений из DLQ")
            List<DlqMessageEntry> messages
    ) {}

    @Schema(description = "Запись сообщения из DLQ")
    public record DlqMessageEntry(
            @Schema(description = "JSON-полезная нагрузка сообщения")
            String payload,
            @Schema(description = "AMQP-заголовки сообщения")
            Map<String, Object> headers
    ) {}

    @Schema(description = "Результат массовой переотправки DLQ")
    public record DlqReplayResponse(
            @Schema(description = "Количество переотправленных сообщений", example = "0")
            int replayedCount
    ) {}
}
