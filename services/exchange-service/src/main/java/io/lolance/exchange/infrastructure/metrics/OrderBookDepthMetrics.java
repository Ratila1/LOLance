package io.lolance.exchange.infrastructure.metrics;

import io.lolance.exchange.domain.enums.OrderSide;
import io.lolance.exchange.infrastructure.persistence.OrderRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Exposes exchange_orderbook_depth{ticker,side} as the total open quantity per
 * ticker and side. Values are refreshed on a timer from one grouped SQL query
 * instead of querying the book on every Prometheus scrape.
 */
@Component
public class OrderBookDepthMetrics {

    private static final Logger log = LoggerFactory.getLogger(OrderBookDepthMetrics.class);

    private final OrderRepository orderRepository;
    private final MeterRegistry meterRegistry;
    private final Map<DepthKey, AtomicLong> gauges = new ConcurrentHashMap<>();

    public OrderBookDepthMetrics(OrderRepository orderRepository, MeterRegistry meterRegistry) {
        this.orderRepository = orderRepository;
        this.meterRegistry = meterRegistry;
    }

    @Scheduled(initialDelayString = "${exchange.metrics.orderbook-initial-delay-ms:1000}",
            fixedDelayString = "${exchange.metrics.orderbook-refresh-ms:5000}")
    public void refreshDepth() {
        try {
            List<OrderRepository.TickerSideDepth> depths = orderRepository.sumOpenQuantityByTickerAndSide();
            Set<DepthKey> seen = new HashSet<>();
            for (OrderRepository.TickerSideDepth depth : depths) {
                DepthKey key = new DepthKey(depth.ticker(), depth.side());
                seen.add(key);
                gaugeFor(key).set(depth.quantity());
            }
            // Tickers that no longer have open orders keep their series at 0.
            for (Map.Entry<DepthKey, AtomicLong> entry : gauges.entrySet()) {
                if (!seen.contains(entry.getKey())) {
                    entry.getValue().set(0L);
                }
            }
        } catch (Exception e) {
            log.warn("Failed to refresh order-book depth metrics: {}", e.getMessage());
        }
    }

    private AtomicLong gaugeFor(DepthKey key) {
        return gauges.computeIfAbsent(key, k -> {
            AtomicLong value = new AtomicLong();
            Gauge.builder("exchange_orderbook_depth", value, AtomicLong::get)
                    .description("Total open order-book quantity by ticker and side")
                    .tag("ticker", k.ticker())
                    .tag("side", k.side().name())
                    .register(meterRegistry);
            return value;
        });
    }

    private record DepthKey(String ticker, OrderSide side) {
    }
}
