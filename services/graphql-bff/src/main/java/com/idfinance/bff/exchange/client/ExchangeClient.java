package com.idfinance.bff.exchange.client;

import com.idfinance.bff.exchange.dto.auth.*;
import com.idfinance.bff.exchange.dto.instrument.CreateInstrumentRequest;
import com.idfinance.bff.exchange.dto.instrument.InstrumentDto;
import com.idfinance.bff.exchange.dto.order.OrderBookDto;
import com.idfinance.bff.exchange.dto.order.OrderDto;
import com.idfinance.bff.exchange.dto.order.PlaceOrderRequest;
import com.idfinance.bff.exchange.dto.player.CreatePlayerRequest;
import com.idfinance.bff.exchange.dto.player.PlayerMeDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioDto;
import com.idfinance.bff.exchange.dto.portfolio.PortfolioReconcileEntryDto;
import com.idfinance.bff.exchange.dto.quote.QuoteDto;
import com.idfinance.bff.exchange.dto.trade.TradeDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.DeleteExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;
import java.util.UUID;

@HttpExchange
public interface ExchangeClient {

    @PostExchange("/api/auth/register")
    RegisterResponse register(@RequestBody RegisterRequest request);

    @PostExchange("/api/auth/login")
    AuthResponse login(@RequestBody LoginRequest request);

    @PostExchange("/api/auth/confirm")
    AuthResponse confirmEmail(@RequestBody ConfirmEmailRequest request);

    @GetExchange("/api/auth/confirm")
    AuthResponse confirmEmailByLink(@RequestParam("token") String token);

    @PostExchange("/api/auth/resend-verification")
    ResponseEntity<Void> resendVerification(@RequestParam("email") String email);

    @GetExchange("/api/instruments")
    List<InstrumentDto> getInstruments();

    @GetExchange("/api/instruments/{ticker}")
    InstrumentDto getInstrument(@PathVariable("ticker") String ticker);

    @GetExchange("/api/quotes")
    List<QuoteDto> getQuotes();

    @GetExchange("/api/orderbook/{ticker}")
    OrderBookDto getOrderBook(
            @PathVariable("ticker") String ticker,
            @RequestParam(value = "depth", defaultValue = "10") int depth
    );

    @GetExchange("/api/trades")
    List<TradeDto> getTrades(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestParam(value = "ticker", required = false) String ticker,
            @RequestParam(value = "mine", defaultValue = "false") boolean mine,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size
    );

    @PostExchange("/api/orders")
    ResponseEntity<OrderDto> placeOrder(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody PlaceOrderRequest request
    );

    @GetExchange("/api/orders")
    List<OrderDto> getMyOrders(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "ticker", required = false) String ticker,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size
    );

    @GetExchange("/api/orders/{orderId}")
    OrderDto getOrder(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("orderId") UUID orderId
    );

    @DeleteExchange("/api/orders/{orderId}")
    OrderDto cancelOrder(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @PathVariable("orderId") UUID orderId
    );

    @GetExchange("/api/portfolio")
    PortfolioDto getPortfolio(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey
    );

    @GetExchange("/api/me")
    PlayerMeDto getMe(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey
    );

    @PostExchange("/api/me/api-key/rotate")
    ApiKeyResponse rotateMyApiKey(
            @RequestHeader(value = "Authorization", required = false) String bearerToken,
            @RequestHeader(value = "X-API-Key", required = false) String apiKey
    );

    @PostExchange("/admin/players")
    ApiKeyResponse createPlayer(
            @RequestHeader("X-Admin-Token") String adminToken,
            @RequestBody CreatePlayerRequest request
    );

    @PostExchange("/admin/players/{playerId}/rotate-key")
    ApiKeyResponse rotatePlayerApiKey(
            @RequestHeader("X-Admin-Token") String adminToken,
            @PathVariable("playerId") UUID playerId
    );

    @PostExchange("/admin/instruments")
    InstrumentDto registerInstrument(
            @RequestHeader("X-Admin-Token") String adminToken,
            @RequestBody CreateInstrumentRequest request
    );

    @GetExchange("/api/internal/reconcile/portfolios")
    List<PortfolioReconcileEntryDto> reconcilePortfolios(
            @RequestHeader("X-Internal-Token") String internalToken
    );
}