package io.lolance.notification.matching;

import io.lolance.notification.api.dto.CreateSubscriptionRequest;
import io.lolance.notification.api.dto.SubscriptionResponse;
import io.lolance.notification.api.dto.TelegramLinkResponse;
import io.lolance.notification.bot.LinkCodeService;
import io.lolance.notification.config.NotificationProperties;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;

@Service
public class SubscriptionService {

    private final DSLContext dsl;
    private final LinkCodeService linkCodeService;
    private final NotificationProperties props;

    public SubscriptionService(DSLContext dsl, LinkCodeService linkCodeService, NotificationProperties props) {
        this.dsl = dsl;
        this.linkCodeService = linkCodeService;
        this.props = props;
    }

    @Transactional
    public SubscriptionResponse create(UUID playerId, CreateSubscriptionRequest request) {
        // Check if DAILY_DIGEST already exists for this player
        if ("DAILY_DIGEST".equals(request.type())) {
            var existing = dsl.fetchExists(
                    dsl.selectOne()
                            .from(SUBSCRIPTIONS)
                            .where(SUBSCRIPTIONS.PLAYER_ID.eq(playerId))
                            .and(SUBSCRIPTIONS.TYPE.eq("DAILY_DIGEST"))
                            .and(SUBSCRIPTIONS.ACTIVE.isTrue()));
            if (existing) {
                throw new IllegalStateException("Daily digest subscription already exists");
            }
        }

        var subscriptionId = UUID.randomUUID();
        var now = Instant.now();

        dsl.insertInto(SUBSCRIPTIONS)
                .columns(
                        SUBSCRIPTIONS.ID,
                        SUBSCRIPTIONS.PLAYER_ID,
                        SUBSCRIPTIONS.TYPE,
                        SUBSCRIPTIONS.TICKER,
                        SUBSCRIPTIONS.THRESHOLD_MINOR,
                        SUBSCRIPTIONS.ONE_SHOT,
                        SUBSCRIPTIONS.ACTIVE,
                        SUBSCRIPTIONS.CREATED_AT,
                        SUBSCRIPTIONS.UPDATED_AT
                )
                .values(
                        subscriptionId,
                        playerId,
                        request.type(),
                        request.ticker(),
                        request.thresholdMinor(),
                        request.oneShot() != null ? request.oneShot() : false,
                        true,
                        now,
                        now
                )
                .execute();

        return new SubscriptionResponse(
                subscriptionId,
                request.type(),
                request.ticker(),
                request.thresholdMinor(),
                request.oneShot() != null ? request.oneShot() : false,
                true
        );
    }

    public List<SubscriptionResponse> getAll(UUID playerId) {
        return dsl.selectFrom(SUBSCRIPTIONS)
                .where(SUBSCRIPTIONS.PLAYER_ID.eq(playerId))
                .orderBy(SUBSCRIPTIONS.CREATED_AT.desc())
                .fetch(r -> new SubscriptionResponse(
                        r.getId(),
                        r.getType(),
                        r.getTicker(),
                        r.getThresholdMinor(),
                        r.getOneShot(),
                        r.getActive()
                ));
    }

    @Transactional
    public void delete(UUID playerId, UUID subscriptionId) {
        dsl.deleteFrom(SUBSCRIPTIONS)
                .where(SUBSCRIPTIONS.ID.eq(subscriptionId))
                .and(SUBSCRIPTIONS.PLAYER_ID.eq(playerId))
                .execute();
    }

    public TelegramLinkResponse getTelegramLink(UUID playerId) {
        var link = dsl.selectFrom(TELEGRAM_LINKS)
                .where(TELEGRAM_LINKS.PLAYER_ID.eq(playerId))
                .fetchOne();

        if (link == null) {
            var codeResult = linkCodeService.issue(playerId);
            return new TelegramLinkResponse(
                    codeResult.code(),
                    codeResult.expiresAt(),
                    props.telegram().botUsername()
            );
        }

        // Return existing link info (no code)
        return new TelegramLinkResponse(
                null,
                null,
                props.telegram().botUsername()
        );
    }

    @Transactional
    public TelegramLinkResponse generateLinkCode(UUID playerId) {
        var codeResult = linkCodeService.issue(playerId);
        return new TelegramLinkResponse(
                codeResult.code(),
                codeResult.expiresAt(),
                props.telegram().botUsername()
        );
    }
}