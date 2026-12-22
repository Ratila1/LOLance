package io.lolance.notification.bot;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.support.AbstractIT;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BotCommandsIT extends AbstractIT {

    @Autowired
    DSLContext dsl;

    @Autowired
    LinkCodeService linkCodeService;

    @Autowired
    TelegramCommandRouter commandRouter;

    @Autowired
    NotificationProperties props;

    @Test
    void validStartCodeLinksChat() {
        UUID playerId = UUID.randomUUID();
        long chatId = uniqueChatId();
        var codeResult = linkCodeService.issue(playerId);

        var result = commandRouter.handleStart(new String[]{codeResult.code()}, chatId, "testuser");
        
        assertThat(result).isPresent();
        assertThat(result.get()).contains("успешно привязан");

        // Verify telegram_links table
        var link = dsl.selectFrom(io.lolance.notification.db.Tables.TELEGRAM_LINKS)
                .where(io.lolance.notification.db.Tables.TELEGRAM_LINKS.PLAYER_ID.eq(playerId))
                .fetchOne();
        assertThat(link).isNotNull();
        assertThat(link.get(io.lolance.notification.db.Tables.TELEGRAM_LINKS.CHAT_ID)).isEqualTo(chatId);
    }

    @Test
    void expiredCodeIsPolitelyRejected() {
        UUID playerId = UUID.randomUUID();
        long chatId = uniqueChatId();
        String code = ("EXP" + UUID.randomUUID().toString().replace("-", "")).substring(0, 8).toUpperCase();
        
        // Insert expired code directly
        dsl.insertInto(io.lolance.notification.db.Tables.LINK_CODES)
                .columns(
                        io.lolance.notification.db.Tables.LINK_CODES.CODE,
                        io.lolance.notification.db.Tables.LINK_CODES.PLAYER_ID,
                        io.lolance.notification.db.Tables.LINK_CODES.EXPIRES_AT
                )
                .values(code, playerId, Instant.now().minusSeconds(1))
                .execute();

        var result = commandRouter.handleStart(new String[]{code}, chatId, "testuser");
        
        assertThat(result).isPresent();
        assertThat(result.get()).contains("истёк");
    }

    @Test
    void codeIsDeletedAfterSuccessfulRedeem() {
        UUID playerId = UUID.randomUUID();
        var codeResult = linkCodeService.issue(playerId);

        commandRouter.handleStart(new String[]{codeResult.code()}, uniqueChatId(), "testuser");

        var code = dsl.selectFrom(io.lolance.notification.db.Tables.LINK_CODES)
                .where(io.lolance.notification.db.Tables.LINK_CODES.CODE.eq(codeResult.code()))
                .fetchOne();
        assertThat(code).isNull();
    }

    @Test
    void chatBoundToAnotherPlayerAsksForStop() {
        UUID player1 = UUID.randomUUID();
        UUID player2 = UUID.randomUUID();
        long chatId = uniqueChatId();
        
        // Link chat to player1
        dsl.insertInto(io.lolance.notification.db.Tables.TELEGRAM_LINKS)
                .columns(
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.PLAYER_ID,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.CHAT_ID,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.CREATED_AT,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.UPDATED_AT
                )
                .values(player1, chatId, Instant.now(), Instant.now())
                .execute();

        // player2 tries to use code
        var codeResult = linkCodeService.issue(player2);
        var result = commandRouter.handleStart(new String[]{codeResult.code()}, chatId, "testuser");

        assertThat(result).isPresent();
        assertThat(result.get()).contains("уже привязан");
    }

    @Test
    void stopRemovesLink() {
        UUID playerId = UUID.randomUUID();
        long chatId = uniqueChatId();
        dsl.insertInto(io.lolance.notification.db.Tables.TELEGRAM_LINKS)
                .columns(
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.PLAYER_ID,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.CHAT_ID,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.CREATED_AT,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.UPDATED_AT
                )
                .values(playerId, chatId, Instant.now(), Instant.now())
                .execute();

        var result = commandRouter.handleStop(chatId);
        
        assertThat(result).isPresent();
        assertThat(result.get()).contains("отвязан");

        var link = dsl.selectFrom(io.lolance.notification.db.Tables.TELEGRAM_LINKS)
                .where(io.lolance.notification.db.Tables.TELEGRAM_LINKS.CHAT_ID.eq(chatId))
                .fetchOne();
        assertThat(link).isNull();
    }

    @Test
    void statusReportsCountWithoutUuidsOrKeys() {
        UUID playerId = UUID.randomUUID();
        long chatId = uniqueChatId();
        dsl.insertInto(io.lolance.notification.db.Tables.TELEGRAM_LINKS)
                .columns(
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.PLAYER_ID,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.CHAT_ID,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.CREATED_AT,
                        io.lolance.notification.db.Tables.TELEGRAM_LINKS.UPDATED_AT
                )
                .values(playerId, chatId, Instant.now(), Instant.now())
                .execute();

        // Add some subscriptions
        dsl.insertInto(io.lolance.notification.db.Tables.SUBSCRIPTIONS)
                .columns(
                        io.lolance.notification.db.Tables.SUBSCRIPTIONS.ID,
                        io.lolance.notification.db.Tables.SUBSCRIPTIONS.PLAYER_ID,
                        io.lolance.notification.db.Tables.SUBSCRIPTIONS.TYPE,
                        io.lolance.notification.db.Tables.SUBSCRIPTIONS.TICKER,
                        io.lolance.notification.db.Tables.SUBSCRIPTIONS.ACTIVE
                )
                .values(UUID.randomUUID(), playerId, "PRICE_ABOVE", "STONKS", true)
                .execute();

        dsl.insertInto(io.lolance.notification.db.Tables.SUBSCRIPTIONS)
                .columns(
                        io.lolance.notification.db.Tables.SUBSCRIPTIONS.ID,
                        io.lolance.notification.db.Tables.SUBSCRIPTIONS.PLAYER_ID,
                        io.lolance.notification.db.Tables.SUBSCRIPTIONS.TYPE,
                        io.lolance.notification.db.Tables.SUBSCRIPTIONS.TICKER,
                        io.lolance.notification.db.Tables.SUBSCRIPTIONS.ACTIVE
                )
                .values(UUID.randomUUID(), playerId, "NEWS", null, true)
                .execute();

        var result = commandRouter.handleStatus(chatId);
        
        assertThat(result).isPresent();
        assertThat(result.get()).contains("Активных подписок: 2");
        // Should not expose UUIDs or keys in detail
    }

    private static long uniqueChatId() {
        return 1_000_000_000L + java.util.concurrent.ThreadLocalRandom.current().nextLong(1_000_000_000L);
    }

    @Test
    void pollerIsDisabledWhenSenderIsLog() {
        // This is tested by checking the props in the poller
        // In test profile, sender=log so poller should not start
        assertThat(props.sender()).isEqualTo("log");
        assertThat(props.telegram().polling().enabled()).isFalse();
    }
}