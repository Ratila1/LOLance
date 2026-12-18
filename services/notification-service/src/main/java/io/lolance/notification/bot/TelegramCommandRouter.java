package io.lolance.notification.bot;

import io.lolance.notification.config.NotificationProperties;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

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
                    "Для привязки чата используйте код из приложения: /start &lt;код&gt;"
            );
        }
    }

    @Transactional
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

    @Transactional(readOnly = true)
    public Optional<String> handleStatus(long chatId) {
        UUID playerId = dsl.select(TELEGRAM_LINKS.PLAYER_ID)
                .from(TELEGRAM_LINKS)
                .where(TELEGRAM_LINKS.CHAT_ID.eq(chatId))
                .fetchOne(TELEGRAM_LINKS.PLAYER_ID);

        if (playerId == null) {
            return Optional.of("ℹ️ Чат не привязан. Используйте /start &lt;код&gt; для привязки.");
        }

        long subCount = dsl.fetchCount(
                SUBSCRIPTIONS,
                SUBSCRIPTIONS.PLAYER_ID.eq(playerId).and(SUBSCRIPTIONS.ACTIVE.isTrue()));

        return Optional.of(
                "📱 Статус: привязан\n" +
                "🔔 Активных подписок: " + subCount
        );
    }

    public Optional<String> handleHelp() {
        return Optional.of(
                "📋 <b>Доступные команды:</b>\n" +
                "/start &lt;код&gt; — привязать чат\n" +
                "/stop — отвязать чат\n" +
                "/status — статус привязки и подписок\n" +
                "/help — это сообщение"
        );
    }
}