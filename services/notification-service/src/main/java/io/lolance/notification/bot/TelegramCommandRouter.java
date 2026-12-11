package io.lolance.notification.bot;

import io.lolance.notification.config.NotificationProperties;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;
import static io.lolance.notification.db.Tables.SUBSCRIPTIONS;

@Component
public class TelegramCommandRouter {

    private final LinkCodeService linkCodeService;
    private final DSLContext dsl;
    private final NotificationProperties props;

    public TelegramCommandRouter(LinkCodeService linkCodeService, DSLContext dsl, NotificationProperties props) {
        this.linkCodeService = linkCodeService;
        this.dsl = dsl;
        this.props = props;
    }

    public Optional<String> handle(com.github.tomakehurst.wiremock.common.JsonNode update) {
        // This will be implemented with proper Telegram Update object
        return Optional.empty();
    }

    public Optional<String> handleStart(String[] args, long chatId, String username) {
        if (args.length == 1) {
            // /start <code>
            var result = linkCodeService.redeem(args[0], chatId);
            return switch (result) {
                case LinkCodeService.RedeemResult.Linked _ -> Optional.of(
                        "✅ Telegram успешно привязан! Теперь вы будете получать уведомления."
                );
                case LinkCodeService.RedeemResult.Invalid _ -> Optional.of(
                        "❌ Код неверен или истёк. Получите новый код в приложении."
                );
                case LinkCodeService.RedeemResult.ChatTakenByOther other -> Optional.of(
                        "⚠️ Этот чат уже привязан к другому аккаунту. Используйте /stop для отвязки."
                );
            };
        } else {
            // /start without code
            return Optional.of(
                    "👋 Добро пожаловать в LOLance уведомления!\n" +
                    "Для привязки чата используйте код из приложения: /start <код>"
            );
        }
    }

    public Optional<String> handleStop(long chatId) {
        int deleted = dsl.deleteFrom(TELEGRAM_LINKS)
                .where(TELEGRAM_LINKS.CHAT_ID.eq(chatId))
                .execute();
        
        if (deleted > 0) {
            return Optional.of("✅ Чат отвязан. Уведомления больше не будут приходить.");
        } else {
            return Optional.of("ℹ️ Чат не был привязан.");
        }
    }

    public Optional<String> handleStatus(long chatId) {
        var link = dsl.selectFrom(TELEGRAM_LINKS)
                .where(TELEGRAM_LINKS.CHAT_ID.eq(chatId))
                .fetchOne();

        if (link == null) {
            return Optional.of("ℹ️ Чат не привязан. Используйте /start <код> для привязки.");
        }

        UUID playerId = link.get(TELEGRAM_LINKS.PLAYER_ID);
        long subCount = dsl.fetchCount(
                "SELECT COUNT(*) FROM subscriptions WHERE player_id = ? AND active = true", playerId);

        return Optional.of(
                "📱 Статус: привязан\n" +
                "👤 Игрок: " + playerId + "\n" +
                "🔔 Активных подписок: " + subCount
        );
    }

    public Optional<String> handleHelp() {
        return Optional.of(
                "📋 <b>Доступные команды:</b>\n" +
                "/start <код> — привязать чат\n" +
                "/stop — отвязать чат\n" +
                "/status — статус привязки и подписок\n" +
                "/help — это сообщение"
        );
    }
}