package io.lolance.notification.matching;

import io.lolance.notification.api.ConflictException;
import io.lolance.notification.api.ValidationException;
import io.lolance.notification.api.dto.CreateSubscriptionRequest;
import io.lolance.notification.api.dto.SubscriptionResponse;
import io.lolance.notification.api.dto.TelegramLinkResponse;
import io.lolance.notification.api.dto.TelegramStatusResponse;
import io.lolance.notification.bot.LinkCodeService;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.observability.LogMasker;
import org.jooq.DSLContext;
import org.jooq.Records;
import org.jooq.impl.DSL;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;

@Service
public class SubscriptionService {

    private static final int MAX_ACTIVE_SUBSCRIPTIONS = 100;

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
        validateRequestParams(request);
        dsl.select(DSL.field("pg_advisory_xact_lock(hashtext({0}))", Object.class, playerId.toString())).execute();

        int activeCount = dsl.fetchCount(
                dsl.selectFrom(SUBSCRIPTIONS)
                        .where(SUBSCRIPTIONS.PLAYER_ID.eq(playerId))
                        .and(SUBSCRIPTIONS.ACTIVE.isTrue()));
        if (activeCount >= MAX_ACTIVE_SUBSCRIPTIONS) {
            throw new ConflictException("Maximum active subscriptions limit reached (" + MAX_ACTIVE_SUBSCRIPTIONS + ")");
        }

        if ("DAILY_DIGEST".equals(request.type())) {
            boolean existing = dsl.fetchExists(
                    dsl.selectOne()
                            .from(SUBSCRIPTIONS)
                            .where(SUBSCRIPTIONS.PLAYER_ID.eq(playerId))
                            .and(SUBSCRIPTIONS.TYPE.eq("DAILY_DIGEST"))
                            .and(SUBSCRIPTIONS.ACTIVE.isTrue()));
            if (existing) {
                throw new ConflictException("Daily digest subscription already exists");
            }
        } else {
            var dupQuery = dsl.selectOne()
                    .from(SUBSCRIPTIONS)
                    .where(SUBSCRIPTIONS.PLAYER_ID.eq(playerId))
                    .and(SUBSCRIPTIONS.TYPE.eq(request.type()))
                    .and(SUBSCRIPTIONS.ACTIVE.isTrue())
                    .and(request.ticker() == null
                            ? SUBSCRIPTIONS.TICKER.isNull()
                            : SUBSCRIPTIONS.TICKER.eq(request.ticker()))
                    .and(request.thresholdMinor() == null
                            ? SUBSCRIPTIONS.THRESHOLD_MINOR.isNull()
                            : SUBSCRIPTIONS.THRESHOLD_MINOR.eq(request.thresholdMinor()));
            if (dsl.fetchExists(dupQuery)) {
                throw new ConflictException("Subscription already exists");
            }
        }

        var subscriptionId = UUID.randomUUID();
        var now = Instant.now();
        boolean oneShot = ("PRICE_ABOVE".equals(request.type())
                || "PRICE_BELOW".equals(request.type())
                || "MARKET_PRICE_ABOVE".equals(request.type())
                || "MARKET_PRICE_BELOW".equals(request.type()))
                && Boolean.TRUE.equals(request.oneShot());

        try {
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
                            oneShot,
                            true,
                            now,
                            now
                    )
                    .execute();
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException("Subscription already exists", ex);
        }

        return new SubscriptionResponse(
                subscriptionId,
                request.type(),
                request.ticker(),
                request.thresholdMinor(),
                oneShot,
                true
        );
    }

    private static void validateRequestParams(CreateSubscriptionRequest request) {
        switch (request.type()) {
            case "PRICE_ABOVE", "PRICE_BELOW", "MARKET_PRICE_ABOVE", "MARKET_PRICE_BELOW" -> {
                if (request.ticker() == null || request.ticker().isBlank()) {
                    throw new ValidationException("ticker is required for " + request.type());
                }
                if (request.thresholdMinor() == null || request.thresholdMinor() <= 0) {
                    throw new ValidationException("thresholdMinor must be > 0 for " + request.type());
                }
            }
            case "MY_TRADES", "NEWS" -> {
                if (request.thresholdMinor() != null) {
                    throw new ValidationException("thresholdMinor is not allowed for " + request.type());
                }
            }
            case "DAILY_DIGEST" -> {
                if (request.ticker() != null) {
                    throw new ValidationException("ticker is not allowed for DAILY_DIGEST");
                }
                if (request.thresholdMinor() != null) {
                    throw new ValidationException("thresholdMinor is not allowed for DAILY_DIGEST");
                }
            }
            default -> throw new ValidationException("Unsupported subscription type: " + request.type());
        }
    }

    @Transactional(readOnly = true)
    public List<SubscriptionResponse> getAll(UUID playerId) {
        return dsl.select(
                        SUBSCRIPTIONS.ID,
                        SUBSCRIPTIONS.TYPE,
                        SUBSCRIPTIONS.TICKER,
                        SUBSCRIPTIONS.THRESHOLD_MINOR,
                        SUBSCRIPTIONS.ONE_SHOT,
                        SUBSCRIPTIONS.ACTIVE
                )
                .from(SUBSCRIPTIONS)
                .where(SUBSCRIPTIONS.PLAYER_ID.eq(playerId))
                .orderBy(SUBSCRIPTIONS.CREATED_AT.desc())
                .fetch(Records.mapping(SubscriptionResponse::new));
    }

    @Transactional
    public void delete(UUID playerId, UUID subscriptionId) {
        int deleted = dsl.deleteFrom(SUBSCRIPTIONS)
                .where(SUBSCRIPTIONS.ID.eq(subscriptionId))
                .and(SUBSCRIPTIONS.PLAYER_ID.eq(playerId))
                .execute();
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Subscription not found");
        }
    }

    @Transactional
    public TelegramLinkResponse getTelegramLink(UUID playerId) {
        boolean linked = dsl.fetchExists(TELEGRAM_LINKS, TELEGRAM_LINKS.PLAYER_ID.eq(playerId));

        if (!linked) {
            var codeResult = linkCodeService.findActiveOrIssue(playerId);
            return new TelegramLinkResponse(
                    codeResult.code(),
                    codeResult.expiresAt(),
                    normalizedBotUsername()
            );
        }

        return new TelegramLinkResponse(
                null,
                null,
                normalizedBotUsername()
        );
    }

    @Transactional(readOnly = true)
    public TelegramStatusResponse getTelegramStatus(UUID playerId) {
        String botUsername = normalizedBotUsername();
        return dsl.select(TELEGRAM_LINKS.CHAT_ID)
                .from(TELEGRAM_LINKS)
                .where(TELEGRAM_LINKS.PLAYER_ID.eq(playerId))
                .fetchOptional(TELEGRAM_LINKS.CHAT_ID)
                .map(chatId -> new TelegramStatusResponse(true, LogMasker.maskChatId(chatId), botUsername))
                .orElseGet(() -> new TelegramStatusResponse(false, null, botUsername));
    }

    private String normalizedBotUsername() {
        String raw = props.telegram() != null ? props.telegram().botUsername() : null;
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("@")) {
            trimmed = trimmed.substring(1).trim();
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Transactional
    public void unlinkTelegram(UUID playerId) {
        dsl.deleteFrom(TELEGRAM_LINKS)
                .where(TELEGRAM_LINKS.PLAYER_ID.eq(playerId))
                .execute();
    }

    @Transactional
    public TelegramLinkResponse generateLinkCode(UUID playerId) {
        var codeResult = linkCodeService.issue(playerId);
        return new TelegramLinkResponse(
                codeResult.code(),
                codeResult.expiresAt(),
                normalizedBotUsername()
        );
    }
}
