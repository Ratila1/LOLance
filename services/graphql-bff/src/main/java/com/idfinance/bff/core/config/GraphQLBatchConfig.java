package com.idfinance.bff.core.config;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.hype.HypeBatchDto;
import com.idfinance.bff.market_data.dto.hype.HypeDto;
import com.idfinance.bff.market_data.dto.hype.HypeKey;
import com.idfinance.bff.market_data.dto.quote.MarketQuoteDto;
import com.idfinance.bff.market_data.service.HypeService;
import com.idfinance.bff.market_data.service.MarketQuoteService;
import com.idfinance.bff.meme.dto.meme.MemeDto;
import com.idfinance.bff.meme.service.MemeService;
import graphql.GraphQLContext;
import org.dataloader.BatchLoaderEnvironment;
import org.springframework.context.annotation.Configuration;
import org.springframework.graphql.execution.BatchLoaderRegistry;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Configuration
public class GraphQLBatchConfig {

    public GraphQLBatchConfig(
            BatchLoaderRegistry registry,
            MemeService memeService,
            MarketQuoteService marketQuoteService,
            HypeService hypeService
    ) {
        registry.forTypePair(String.class, MemeDto.class)
                .withOptions(options -> options.setMaxBatchSize(100))
                .registerMappedBatchLoader((Set<String> tickers, BatchLoaderEnvironment environment) -> {
                    if (tickers.isEmpty()) {
                        return Mono.just(Map.of());
                    }
                    List<String> requested = new ArrayList<>(tickers);
                    List<MemeDto> memes = memeService.getMemesBatch(requested);
                    Map<String, MemeDto> byTicker = memes == null ? Map.of() : memes.stream()
                            .collect(Collectors.toMap(
                                    meme -> normalizeTicker(meme.ticker()),
                                    Function.identity(),
                                    (first, ignored) -> first
                            ));
                    Map<String, MemeDto> result = new LinkedHashMap<>();
                    for (String ticker : requested) {
                        MemeDto meme = byTicker.get(normalizeTicker(ticker));
                        if (meme != null) {
                            result.put(ticker, meme);
                        }
                    }
                    return Mono.just(result);
                });

        registry.forTypePair(String.class, MarketQuoteDto.class)
                .registerMappedBatchLoader((Set<String> tickers, BatchLoaderEnvironment environment) -> {
                    if (tickers.isEmpty()) {
                        return Mono.just(Map.of());
                    }
                    AuthContext auth = contextAuth(environment);
                    List<MarketQuoteDto> quotes = marketQuoteService.getQuotes(auth);
                    Map<String, MarketQuoteDto> byTicker = quotes == null ? Map.of() : quotes.stream()
                            .collect(Collectors.toMap(
                                    quote -> normalizeTicker(quote.ticker()),
                                    Function.identity(),
                                    (first, ignored) -> first
                            ));
                    Map<String, MarketQuoteDto> result = new LinkedHashMap<>();
                    for (String ticker : tickers) {
                        MarketQuoteDto quote = byTicker.get(normalizeTicker(ticker));
                        if (quote != null) {
                            result.put(ticker, quote);
                        }
                    }
                    return Mono.just(result);
                });

        registry.forTypePair(HypeKey.class, HypeDto.class)
                .withOptions(options -> options.setMaxBatchSize(100))
                .registerMappedBatchLoader((Set<HypeKey> keys, BatchLoaderEnvironment environment) -> {
                    if (keys.isEmpty()) {
                        return Mono.just(Map.of());
                    }
                    AuthContext auth = contextAuth(environment);
                    Map<String, List<HypeKey>> byWindow = keys.stream()
                            .collect(Collectors.groupingBy(HypeKey::window));
                    Map<HypeKey, HypeDto> result = new HashMap<>();
                    for (Map.Entry<String, List<HypeKey>> entry : byWindow.entrySet()) {
                        List<String> tickers = entry.getValue().stream()
                                .map(HypeKey::ticker)
                                .distinct()
                                .toList();
                        HypeBatchDto batch = hypeService.getHypeBatch(auth, tickers, entry.getKey());
                        List<HypeDto> items = batch == null || batch.items() == null ? List.of() : batch.items();
                        Map<String, HypeDto> byTicker = items.stream()
                                .collect(Collectors.toMap(
                                        item -> normalizeTicker(item.ticker()),
                                        Function.identity(),
                                        (first, ignored) -> first
                                ));
                        for (HypeKey key : entry.getValue()) {
                            HypeDto hype = byTicker.get(normalizeTicker(key.ticker()));
                            if (hype != null) {
                                result.put(key, hype);
                            }
                        }
                    }
                    return Mono.just(result);
                });
    }

    private static AuthContext contextAuth(BatchLoaderEnvironment environment) {
        GraphQLContext context = environment.getContext();
        return safeAuth(context != null ? context.get("authContext") : null);
    }

    private static String normalizeTicker(String ticker) {
        return ticker == null ? "" : ticker.trim().toUpperCase(Locale.ROOT);
    }
}
