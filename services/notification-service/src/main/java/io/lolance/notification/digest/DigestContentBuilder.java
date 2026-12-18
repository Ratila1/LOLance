package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.domain.SendNotification;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;

import static io.lolance.notification.db.Tables.DAILY_STATS;
import static io.lolance.notification.db.Tables.LAST_PRICES;

@Component
public class DigestContentBuilder {

    private final DSLContext dsl;
    private final DigestBatchCache batchCache;
    private final NotificationProperties props;
    private final Clock clock;

    public DigestContentBuilder(DSLContext dsl, DigestBatchCache batchCache, NotificationProperties props, Clock clock) {
        this.dsl = dsl;
        this.batchCache = batchCache;
        this.props = props;
        this.clock = clock;
    }

    public String build(SendNotification notification) {
        var portfolios = batchCache.getPortfolios();
        var topMovers = batchCache.getTopMovers();

        LocalDate digestDay = (notification.digestDay() != null && !notification.digestDay().isBlank())
                ? LocalDate.parse(notification.digestDay())
                : Instant.now(clock).atZone(props.digest().zone()).toLocalDate();

        var playerStats = dsl.select(DAILY_STATS.TRADES_COUNT, DAILY_STATS.VOLUME_MINOR)
                .from(DAILY_STATS)
                .where(DAILY_STATS.DAY.eq(digestDay))
                .and(DAILY_STATS.PLAYER_ID.eq(notification.playerId()))
                .fetchOne();

        int tradesCount = playerStats != null ? playerStats.get(DAILY_STATS.TRADES_COUNT) : 0;
        long volumeMinor = playerStats != null ? playerStats.get(DAILY_STATS.VOLUME_MINOR) : 0L;

        var portfolio = portfolios.get(notification.playerId());

        StringBuilder sb = new StringBuilder();
        sb.append("📊 <b>Ежедневный дайджест ").append(digestDay).append("</b>\n\n");

        long cashMinor = portfolio != null ? portfolio.balanceMinor() : 0L;
        sb.append("💰 Баланс: ").append(formatMoney(cashMinor)).append(" HYP\n");
        sb.append("🔄 Сделок за день: ").append(tradesCount)
                .append(" (оборот ").append(formatMoney(volumeMinor)).append(" HYP)\n");

        if (portfolio != null && !portfolio.positions().isEmpty()) {
            Map<String, Long> lastPrices = dsl.select(LAST_PRICES.TICKER, LAST_PRICES.PRICE_MINOR)
                    .from(LAST_PRICES)
                    .where(LAST_PRICES.TICKER.in(portfolio.positions().keySet()))
                    .fetchMap(LAST_PRICES.TICKER, LAST_PRICES.PRICE_MINOR);

            long totalPnl = 0;
            sb.append("\n📈 <b>Позиции:</b>\n");
            for (var entry : portfolio.positions().entrySet()) {
                String ticker = entry.getKey();
                var pos = entry.getValue();
                long totalQty = pos.quantity() + pos.reservedQuantity();
                long currentPrice = lastPrices.getOrDefault(ticker, pos.avgPriceMinor());
                long currentValue = totalQty * currentPrice;
                long costBasis = totalQty * pos.avgPriceMinor();
                long pnl = currentValue - costBasis;
                totalPnl += pnl;

                sb.append("  $").append(HtmlUtils.htmlEscape(ticker)).append(": ")
                        .append(totalQty).append(" шт × ")
                        .append(formatMoney(currentPrice)).append(" = ")
                        .append(formatMoney(currentValue)).append(" (P&L: ")
                        .append(pnl >= 0 ? "+" : "").append(formatMoney(pnl)).append(")\n");
            }
            sb.append("\n📊 Итоговый P&L: ")
                    .append(totalPnl >= 0 ? "+" : "").append(formatMoney(totalPnl)).append(" HYP\n");
        }

        if (!topMovers.isEmpty()) {
            sb.append("\n🚀 <b>Топ-3 за час:</b>\n");
            int count = 0;
            for (var mover : topMovers) {
                if (count >= 3) break;
                sb.append("  $").append(HtmlUtils.htmlEscape(mover.ticker()))
                        .append(": ").append(String.format(Locale.ROOT, "%.2f", mover.priceChangePercent())).append("%")
                        .append(" (").append(formatMoney(mover.lastPriceMinor())).append(" HYP)\n");
                count++;
            }
        }

        return sb.toString();
    }

    private String formatMoney(long minor) {
        long abs = Math.abs(minor);
        long whole = abs / 100;
        long fraction = abs % 100;
        return (minor < 0 ? "-" : "") + String.format(Locale.ROOT, "%d.%02d", whole, fraction);
    }
}
