package io.lolance.notification.market;

import java.util.List;

public interface MarketDataQuotesClient {
    List<MarketQuote> fetchQuotes();
}
