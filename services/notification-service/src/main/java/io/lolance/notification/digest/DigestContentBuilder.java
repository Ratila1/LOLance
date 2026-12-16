package io.lolance.notification.digest;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.db.Tables;
import io.lolance.notification.db.tables.records.DailyStatsRecord;
import io.lolance.notification.domain.SendNotification;
import io.lolance.notification.domain.NotificationKind;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.lolance.notification.db.Tables.DAILY_STATS;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;

@Component
public class DigestContentBuilder {

    private final DSLContext dsl;
    private final DigestBatchCache batchCache;
    private final NotificationProperties props;

    public DigestContentBuilder(DSLContext dsl, DigestBatchCache batchCache, NotificationProperties props) {
        this.dsl = dsl;
        this.batchCache = batchCache;
        this.props = props;
    }

    public String build(SendNotification notification) {
        var portfolios = batchCache.getPortfolios();
        var topMovers = batchCache.getTopMovers();

        var portfolio = portfolios.get(notification.playerId());
        if (portfolio == null) {
            return buildEmptyDigest();
        }

        // Get daily stats for all tickers the user might have positions in
        String digestDay = Instant.now().atZone(props.digest().zone()).toLocalDate().toString();
        var dailyStats = dsl.selectFrom(DAILY_STATS)
                .where(DAILY_STATS.DAY.eq(LocalDate.parse(digestDay)))
                .fetchMap(DAILY_STATS.TICKER, r -> r);

        StringBuilder sb = new StringBuilder();
        sb.append("📊 <b>Ежедневный дайджест ").append(digestDay).append("</b>\n\n");

        // Balance
        sb.append("💰 Баланс: ").append(formatMoney(portfolio.balanceMinor())).append(" HYP\n");

        // P&L and positions
        long totalPnl = 0;
        if (!portfolio.positions().isEmpty()) {
            sb.append("\n📈 <b>Позиции:</b>\n");
            for (var entry : portfolio.positions().entrySet()) {
                String ticker = entry.getKey();
                var pos = entry.getValue();
                long totalQty = pos.quantity() + pos.reservedQuantity();
                long currentValue = totalQty * getCurrentPrice(ticker, dailyStats, pos.avgPriceMinor());
                long costBasis = totalQty * pos.avgPriceMinor();
                long pnl = currentValue - costBasis;
                totalPnl += pnl;

                sb.append("  $").append(ticker).append(": ")
                        .append(totalQty).append(" шт × ")
                        .append(formatMoney(pos.avgPriceMinor())).append(" = ")
                        .append(formatMoney(currentValue)).append(" (P&L: ")
                        .append(pnl >= 0 ? "+" : "").append(formatMoney(pnl)).append(")\n");
            }
        }

        sb.append("\n📊 Итоговый P&L: ").append(totalPnl >= 0 ? "+" : "").append(formatMoney(totalPnl)).append(" HYP\n");

        // Top 3 movers
        if (!topMovers.isEmpty()) {
            sb.append("\n🚀 <b>Топ-3 за час:</b>\n");
            int count = 0;
            for (var mover : topMovers) {
                if (count >= 3) break;
                sb.append("  $").append(mover.ticker())
                        .append(": ").append(String.format("%.2f", mover.priceChangePercent())).append("%")
                        .append(" (").append(formatMoney(mover.lastPriceMinor())).append(" HYP)\n");
                count++;
            }
        }

        return sb.toString();
    }

    private String buildEmptyDigest() {
        String digestDay = Instant.now().atZone(props.digest().zone()).toLocalDate().toString();
        return "📊 <b>Ежедневный дайджест " + digestDay + "</b>\n\n" +
                "💰 Баланс: 0.00 HYP\n\n" +
                "📈 Позиций нет\n\n" +
                "📊 Итоговый P&L: 0.00 HYP";
    }

    private long getCurrentPrice(String ticker, Map<String, DailyStatsRecord> dailyStats, long fallbackAvgPrice) {
        var stat = dailyStats.get(ticker);
        if (stat != null && stat.get(DAILY_STATS.CLOSE_MINOR) != null) {
            return stat.get(DAILY_STATS.CLOSE_MINOR);
        }
        if (stat != null && stat.get(DAILY_STATS.HIGH_MINOR) != null) {
            return stat.get(DAILY_STATS.HIGH_MINOR);
        }
        return fallbackAvgPrice;
    }

    private String formatMoney(long minor) {
        long whole = minor / 100;
        long fraction = minor % 100;
        return String.format("%d.%02d", whole, fraction);
    }
}