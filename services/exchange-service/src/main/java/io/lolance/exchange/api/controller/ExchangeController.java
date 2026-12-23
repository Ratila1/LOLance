package io.lolance.exchange.api.controller;

import io.lolance.exchange.api.dto.ExchangeDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.TradingService;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import io.lolance.exchange.infrastructure.security.PlayerPrincipal;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class ExchangeController {
    private final TradingService tradingService;
    private final PlayerRepository playerRepository;

    public ExchangeController(TradingService tradingService, PlayerRepository playerRepository) {
        this.tradingService = tradingService;
        this.playerRepository = playerRepository;
    }

    @GetMapping("/instruments")
    public List<ExchangeDtos.InstrumentResponse> instruments() {
        return tradingService.listInstruments();
    }

    @GetMapping("/instruments/page")
    public ExchangeDtos.InstrumentPageResponse instrumentsPage(
            @Parameter(schema = @Schema(type = "integer", format = "int32", minimum = "0", defaultValue = "0"))
            @RequestParam(defaultValue = "0") int page,
            @Parameter(schema = @Schema(type = "integer", format = "int32", minimum = "1", maximum = "100", defaultValue = "10"))
            @RequestParam(defaultValue = "10") int size
    ) {
        return tradingService.listInstrumentsPage(page, size);
    }

    @GetMapping("/instruments/{ticker}")
    public ExchangeDtos.InstrumentResponse instrument(
            @Parameter(schema = @Schema(pattern = "^[A-Z0-9][A-Z0-9-]{1,15}$")) @PathVariable String ticker) {
        return tradingService.getInstrument(ticker);
    }

    @GetMapping("/quotes")
    public List<ExchangeDtos.QuoteResponse> quotes() {
        return tradingService.listQuotes();
    }

    @PostMapping("/orders")
    public ResponseEntity<ExchangeDtos.OrderResponse> placeOrder(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @Parameter(schema = @Schema(maxLength = 64))
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ExchangeDtos.PlaceOrderRequest request
    ) {
        Player player = requirePlayer(principal);
        TradingService.PlaceOrderResult result = tradingService.placeOrder(player.id(), idempotencyKey, request);
        if (result.replayed()) {
            return ResponseEntity.ok()
                    .header("Idempotent-Replayed", "true")
                    .body(result.order());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(result.order());
    }

    @PostMapping("/orders/batch")
    public List<ExchangeDtos.BatchPlaceItemResult> placeOrdersBatch(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @Valid @RequestBody ExchangeDtos.BatchPlaceOrdersRequest request
    ) {
        Player player = requirePlayer(principal);
        return tradingService.placeOrdersBatch(player.id(), request.items());
    }

    @PostMapping("/orders/cancel-batch")
    public List<ExchangeDtos.BatchCancelItemResult> cancelOrdersBatch(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @Valid @RequestBody ExchangeDtos.BatchCancelOrdersRequest request
    ) {
        Player player = requirePlayer(principal);
        return tradingService.cancelOrdersBatch(player.id(), request.orderIds());
    }

    @DeleteMapping("/orders/{orderId}")
    public ExchangeDtos.OrderResponse cancelOrder(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @PathVariable UUID orderId
    ) {
        Player player = requirePlayer(principal);
        return tradingService.cancelOrder(player.id(), orderId);
    }

    @GetMapping("/orders")
    public List<ExchangeDtos.OrderResponse> listOrders(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @Parameter(schema = @Schema(allowableValues = {"OPEN", "FILLED", "CANCELLED", "ALL"}))
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String ticker,
            @Parameter(schema = @Schema(type = "integer", format = "int32", minimum = "0", defaultValue = "0"))
            @RequestParam(defaultValue = "0") int page,
            @Parameter(schema = @Schema(type = "integer", format = "int32", minimum = "1", maximum = "100", defaultValue = "20"))
            @RequestParam(defaultValue = "20") int size
    ) {
        Player player = requirePlayer(principal);
        return tradingService.listOrders(player.id(), status, ticker, page, size);
    }

    @GetMapping("/orders/open")
    public List<ExchangeDtos.OrderResponse> listOpenOrders(@AuthenticationPrincipal PlayerPrincipal principal) {
        Player player = requirePlayer(principal);
        return tradingService.listOpenOrders(player.id());
    }

    @GetMapping("/orders/{orderId}")
    public ExchangeDtos.OrderResponse getOrder(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @PathVariable UUID orderId
    ) {
        Player player = requirePlayer(principal);
        return tradingService.getOrder(player.id(), orderId);
    }

    @GetMapping("/portfolio")
    public ExchangeDtos.PortfolioResponse portfolio(@AuthenticationPrincipal PlayerPrincipal principal) {
        Player player = requirePlayer(principal);
        return tradingService.getPortfolio(player.id(), player.displayName());
    }

    @GetMapping("/orderbook/{ticker}")
    public ExchangeDtos.OrderBookResponse orderBook(
            @PathVariable String ticker,
            @Parameter(schema = @Schema(type = "integer", format = "int32", minimum = "1", maximum = "100", defaultValue = "10"))
            @RequestParam(defaultValue = "10") int depth
    ) {
        return tradingService.getOrderBook(ticker, depth);
    }

    @GetMapping("/trades")
    public List<ExchangeDtos.TradeResponse> trades(
            @AuthenticationPrincipal PlayerPrincipal principal,
            @RequestParam(required = false) String ticker,
            @RequestParam(defaultValue = "false") boolean mine,
            @Parameter(schema = @Schema(type = "integer", format = "int32", minimum = "0", defaultValue = "0"))
            @RequestParam(defaultValue = "0") int page,
            @Parameter(schema = @Schema(type = "integer", format = "int32", minimum = "1", maximum = "100", defaultValue = "20"))
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID playerId = mine ? requirePlayer(principal).id() : null;
        return tradingService.listTrades(ticker, playerId, mine, page, size);
    }

    private Player requirePlayer(PlayerPrincipal principal) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required");
        }
        return playerRepository.findById(principal.playerId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
    }

}
