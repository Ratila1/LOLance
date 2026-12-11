package io.lolance.notification.api;

import org.jooq.DSLContext;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SENT_NOTIFICATIONS;
import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;

@RestController
@RequestMapping("/admin/reconcile")
public class AdminReconcileController {

    private final DSLContext dsl;

    public AdminReconcileController(DSLContext dsl) {
        this.dsl = dsl;
    }

    @GetMapping("/digest/{playerId}")
    public Map<String, Object> reconcileDigest(@PathVariable UUID playerId) {
        var subscription = dsl.selectFrom(SUBSCRIPTIONS)
                .where(SUBSCRIPTIONS.PLAYER_ID.eq(playerId))
                .and(SUBSCRIPTIONS.TYPE.eq("DAILY_DIGEST"))
                .and(SUBSCRIPTIONS.ACTIVE.eq(true))
                .fetchOne();

        if (subscription == null) {
            return Map.of("hasActiveDigestSubscription", false);
        }

        var today = java.time.LocalDate.now().toString();
        var notification = dsl.selectFrom(SENT_NOTIFICATIONS)
                .where(SENT_NOTIFICATIONS.SUBSCRIPTION_ID.eq(subscription.getId()))
                .and(SENT_NOTIFICATIONS.KIND.eq("DAILY_DIGEST"))
                .and(SENT_NOTIFICATIONS.CREATED_AT.cast(java.time.LocalDate.class).eq(java.time.LocalDate.parse(today)))
                .fetchOne();

        return Map.of(
                "hasActiveDigestSubscription", true,
                "subscriptionId", subscription.getId(),
                "todayNotification", notification != null ? Map.of(
                        "notificationId", notification.get(SENT_NOTIFICATIONS.NOTIFICATION_ID),
                        "status", notification.get(SENT_NOTIFICATIONS.STATUS),
                        "attempt", notification.get(SENT_NOTIFICATIONS.ATTEMPT),
                        "createdAt", notification.get(SENT_NOTIFICATIONS.CREATED_AT)
                ) : null
        );
    }
}