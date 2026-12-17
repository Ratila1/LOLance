package io.lolance.notification.api;

import com.rabbitmq.client.GetResponse;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.dispatch.NotificationPublisher;
import io.lolance.notification.dispatch.SentNotificationRepository;
import io.lolance.notification.domain.NotificationKind;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.SentNotificationStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;

@RestController
@RequestMapping("/admin/dlq")
@Tag(name = "Admin — DLQ")
@SecurityRequirement(name = "adminToken")
public class AdminDlqController {

    private static final Logger log = LoggerFactory.getLogger(AdminDlqController.class);

    private final DSLContext dsl;
    private final RabbitTemplate rabbitTemplate;
    private final RabbitAdmin rabbitAdmin;
    private final NotificationPublisher publisher;
    private final SentNotificationRepository sentRepo;
    private final NotificationProperties props;

    public AdminDlqController(DSLContext dsl,
                              RabbitTemplate rabbitTemplate,
                              RabbitAdmin rabbitAdmin,
                              NotificationPublisher publisher,
                              SentNotificationRepository sentRepo,
                              NotificationProperties props) {
        this.dsl = dsl;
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
        log.info("event=admin_call action=dlq_list limit={}", clampedLimit);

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
                String payload = new String(response.getBody(), StandardCharsets.UTF_8);
                result.add(new DlqMessageEntry(payload, headers));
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
        log.info("event=admin_call action=dlq_replay_all");

        int replayed = 0;
        MessageConverter converter = rabbitTemplate.getMessageConverter();
        while (true) {
            Message message = rabbitTemplate.receive(dlqName);
            if (message == null) {
                break;
            }
            Object converted = converter.fromMessage(message);
            if (converted instanceof SendNotification notification) {
                var reset = new SendNotification(
                        notification.notificationId(),
                        notification.subscriptionId(),
                        notification.playerId(),
                        notification.chatId(),
                        notification.kind(),
                        notification.text(),
                        notification.createdAt(),
                        0
                );
                sentRepo.markRetryScheduled(reset, 0);
                publisher.publish(reset);
            } else {
                message.getMessageProperties().setHeader("x-attempt", 0);
                rabbitTemplate.send(props.bus().exchange(), "send", message);
            }
            replayed++;
        }
        return new DlqReplayResponse(replayed);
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
        log.info("event=admin_call action=dlq_replay_one notificationId={}", notificationId);
        var record = dsl.selectFrom(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .fetchOne();

        if (record == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "DLQ entry not found: " + notificationId);
        }

        String status = record.get(SENT_NOTIFICATIONS.STATUS);
        if (!SentNotificationStatus.FAILED_PERMANENT.name().equals(status)) {
            throw new IllegalStateException("Only FAILED_PERMANENT notifications can be replayed, current status: " + status);
        }

        var notification = new SendNotification(
                record.get(SENT_NOTIFICATIONS.NOTIFICATION_ID),
                record.get(SENT_NOTIFICATIONS.SUBSCRIPTION_ID),
                record.get(SENT_NOTIFICATIONS.PLAYER_ID),
                record.get(SENT_NOTIFICATIONS.CHAT_ID),
                NotificationKind.valueOf(record.get(SENT_NOTIFICATIONS.KIND)),
                record.get(SENT_NOTIFICATIONS.TEXT),
                record.get(SENT_NOTIFICATIONS.CREATED_AT),
                0
        );

        sentRepo.markRetryScheduled(notification, 0);
        publisher.publish(notification);
        return ResponseEntity.ok().build();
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
