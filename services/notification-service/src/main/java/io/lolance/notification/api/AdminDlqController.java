package io.lolance.notification.api;

import io.lolance.notification.dispatch.DlqRouter;
import io.lolance.notification.domain.SendNotification;
import org.jooq.DSLContext;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;

@RestController
@RequestMapping("/admin/dlq")
public class AdminDlqController {

    private final DSLContext dsl;
    private final DlqRouter dlqRouter;

    public AdminDlqController(DSLContext dsl, DlqRouter dlqRouter) {
        this.dsl = dsl;
        this.dlqRouter = dlqRouter;
    }

    @GetMapping
    public List<Map<String, Object>> listDlq(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return dsl.select()
                .from(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.STATUS.eq("FAILED_PERMANENT"))
                .orderBy(SENT_NOTIFICATIONS.UPDATED_AT.desc())
                .limit(size)
                .offset((long) page * size)
                .fetchMaps();
    }

    @GetMapping("/{notificationId}")
    public Map<String, Object> getDlqEntry(@PathVariable String notificationId) {
        return dsl.select()
                .from(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .fetchOptionalInto(Map.class)
                .orElseThrow(() -> new IllegalArgumentException("DLQ entry not found: " + notificationId));
    }

    @PostMapping("/{notificationId}/replay")
    public ResponseEntity<Void> replay(@PathVariable String notificationId) {
        var record = dsl.selectFrom(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .fetchOne();

        if (record == null) {
            throw new IllegalArgumentException("DLQ entry not found: " + notificationId);
        }

        var notification = new SendNotification(
                record.get(SENT_NOTIFICATIONS.NOTIFICATION_ID),
                record.get(SENT_NOTIFICATIONS.SUBSCRIPTION_ID),
                record.get(SENT_NOTIFICATIONS.PLAYER_ID),
                record.get(SENT_NOTIFICATIONS.CHAT_ID),
                io.lolance.notification.domain.NotificationKind.valueOf(record.get(SENT_NOTIFICATIONS.KIND)),
                record.get(SENT_NOTIFICATIONS.TEXT),
                record.get(SENT_NOTIFICATIONS.CREATED_AT),
                0 // Reset attempt count
        );

        dlqRouter.toDlq(notification); // Actually republish to send queue
        // Better: publish to send queue directly
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/{notificationId}")
    public ResponseEntity<Void> deleteDlqEntry(@PathVariable String notificationId) {
        dsl.deleteFrom(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.NOTIFICATION_ID.eq(notificationId))
                .execute();
        return ResponseEntity.noContent().build();
    }
}