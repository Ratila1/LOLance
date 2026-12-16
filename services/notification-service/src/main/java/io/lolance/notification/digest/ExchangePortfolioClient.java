package io.lolance.notification.digest;

import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.UUID;

public interface ExchangePortfolioClient {
    Map<UUID, PortfolioSnapshot> portfolios();

    record PortfolioSnapshot(
            long balanceMinor,
            Map<String, Position> positions
    ) {}

    record Position(
            long quantity,
            long reservedQuantity,
            long avgPriceMinor
    ) {}
}