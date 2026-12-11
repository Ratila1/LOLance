package io.lolance.exchange;

import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.domain.model.Account;
import io.lolance.exchange.domain.model.Instrument;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.jooq.DSLContext;
import static io.lolance.exchange.infrastructure.jooq.tables.EmailVerificationTokens.EMAIL_VERIFICATION_TOKENS;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "exchange.security.admin-token=test-admin",
                "exchange.security.internal-token=test-internal",
                "exchange.security.jwt.secret=test-secret-test-secret-test-secret-32",
                "exchange.security.jwt.issuer=test-issuer",
                "exchange.security.jwt.ttl-seconds=3600",
                "exchange.security.api-key-env=test",
                "exchange.mail.base-url=http://localhost:8081",
                "exchange.bootstrap.initial-balance-minor=1000000",
                "spring.mail.host=localhost",
                "spring.mail.port=1025"
        })
class ExchangeApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @LocalServerPort
    int port;

    @Autowired
    ExchangeCoreService core;

    @Autowired
    DSLContext dsl;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void authFlow_registerVerifyLoginResend_andMe() throws Exception {
        Resp reg = postJson("/api/auth/register", Map.of(
                "email", "flow@example.com",
                "password", "password123",
                "displayName", "Flow User"
        ), Map.of());
        assertThat(reg.status).isEqualTo(201);
        Map<String, Object> body = reg.map();
        Map<String, Object> player = (Map<String, Object>) body.get("player");
        assertThat(player.get("email")).isEqualTo("flow@example.com");
        assertThat(body.get("message")).isNotNull();

        // resend-verification endpoint (new)
        String playerId = (String) player.get("playerId");
        Resp resend = postJson("/api/auth/resend-verification?email=flow@example.com", Map.of(), Map.of());
        assertThat(resend.status).isEqualTo(204);
        String newToken = dsl.select(EMAIL_VERIFICATION_TOKENS.TOKEN)
                .from(EMAIL_VERIFICATION_TOKENS)
                .where(EMAIL_VERIFICATION_TOKENS.PLAYER_ID.eq(UUID.fromString(playerId)))
                .orderBy(EMAIL_VERIFICATION_TOKENS.CREATED_AT.desc())
                .limit(1)
                .fetchOne(EMAIL_VERIFICATION_TOKENS.TOKEN);
        assertThat(newToken).isNotBlank();

        // bad verify token
        Resp badVerify = get("/api/auth/verify?token=bad-token", Map.of());
        assertThat(badVerify.status).isIn(400, 401, 404, 422);

        // wrong password
        Resp wrongPw = postJson("/api/auth/login", Map.of("email", "flow@example.com", "password", "wrongpass1"), Map.of());
        assertThat(wrongPw.status).isEqualTo(401);

        // cannot login before verification
        Resp notVerified = postJson("/api/auth/login", Map.of("email", "flow@example.com", "password", "password123"), Map.of());
        assertThat(notVerified.status).isEqualTo(403);
    }

    @Test
    void admin_and_internal_endpoints() throws Exception {
        // missing admin token
        Resp noAuth = postJson("/admin/players", Map.of("displayName", "X", "kind", "BOT"), Map.of());
        assertThat(noAuth.status).isIn(401, 403);

        // bad internal token
        Resp badInternal = postJson("/internal/accounts", Map.of("playerId", UUID.randomUUID().toString()), Map.of("X-Internal-Token", "wrong"));
        assertThat(badInternal.status).isIn(401, 403);

        // create player
        Resp created = postJson("/admin/players", Map.of("displayName", "Adm", "kind", "HUMAN"), Map.of("X-Admin-Token", "test-admin"));
        assertThat(created.status).isEqualTo(201);
        String playerId = (String) created.map().get("playerId");
        assertThat(created.map().get("apiKey")).asString().startsWith("lol_");

        // regenerate api key (actual path: /rotate-key)
        Resp regen = postJson("/admin/players/" + playerId + "/rotate-key", Map.of(), Map.of("X-Admin-Token", "test-admin"));
        assertThat(regen.status).isEqualTo(200);
        assertThat(regen.map().get("apiKey")).asString().startsWith("lol_");
    }

    @Test
    void order_validation_and_auth_errors() throws Exception {
        Map<String, Object> p = createPlayer("ValUser", "HUMAN");
        String key = (String) p.get("apiKey");
        Map<String, Object> mm = createPlayer("ValMM", "BOT");
        String mmKey = (String) mm.get("apiKey");
        UUID mmId = UUID.fromString((String) mm.get("playerId"));
        String ticker = "VAL" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();

        Resp inst = postJson("/admin/instruments", Map.of(
                "ticker", ticker,
                "memeId", UUID.randomUUID().toString(),
                "initialPriceMinor", 100,
                "totalShares", 100,
                "marketMakerPlayerId", mmId.toString()
        ), Map.of("X-Admin-Token", "test-admin"));
        assertThat(inst.status).isEqualTo(201);

        // missing idempotency key
        Resp noIdem = postJson("/api/orders", Map.of("ticker", ticker, "side", "BUY", "type", "LIMIT", "quantity", 1, "priceMinor", 100), Map.of("X-API-Key", key));
        assertThat(noIdem.status).isEqualTo(400);

        // invalid: limit without price
        Resp noPrice = postJson("/api/orders", Map.of("ticker", ticker, "side", "BUY", "type", "LIMIT", "quantity", 1), apiHeaders(key, "v1"));
        assertThat(noPrice.status).isEqualTo(400);

        // invalid: market with price
        Resp mktPrice = postJson("/api/orders", Map.of("ticker", ticker, "side", "BUY", "type", "MARKET", "quantity", 1, "priceMinor", 100), apiHeaders(key, "v2"));
        assertThat(mktPrice.status).isEqualTo(400);

        // invalid quantity
        Resp badQty = postJson("/api/orders", Map.of("ticker", ticker, "side", "BUY", "type", "LIMIT", "quantity", 0, "priceMinor", 100), apiHeaders(key, "v3"));
        assertThat(badQty.status).isEqualTo(400);

        // unknown ticker
        Resp unk = postJson("/api/orders", Map.of("ticker", "NOPE", "side", "BUY", "type", "LIMIT", "quantity", 1, "priceMinor", 100), apiHeaders(key, "v4"));
        assertThat(unk.status).isEqualTo(404);

        // no auth
        Resp noAuth = postJson("/api/orders", Map.of("ticker", ticker, "side", "BUY", "type", "LIMIT", "quantity", 1, "priceMinor", 100), Map.of("Idempotency-Key", "v5"));
        assertThat(noAuth.status).isIn(401, 403);

        // bad api key
        Resp badKey = postJson("/api/orders", Map.of("ticker", ticker, "side", "BUY", "type", "LIMIT", "quantity", 1, "priceMinor", 100), Map.of("X-API-Key", "lol_test_bad", "Idempotency-Key", "v6"));
        assertThat(badKey.status).isIn(401, 403);
    }

    @Test
    void cancel_and_order_lookup_errors_and_market_sell() throws Exception {
        Map<String, Object> buyer = createPlayer("CUser", "HUMAN");
        String buyerKey = (String) buyer.get("apiKey");
        Map<String, Object> mm = createPlayer("CMM", "BOT");
        String mmKey = (String) mm.get("apiKey");
        UUID mmId = UUID.fromString((String) mm.get("playerId"));
        String ticker = "CC" + UUID.randomUUID().toString().substring(0, 5).toUpperCase();

        postJson("/admin/instruments", Map.of(
                "ticker", ticker, "memeId", UUID.randomUUID().toString(),
                "initialPriceMinor", 100, "totalShares", 100, "marketMakerPlayerId", mmId.toString()
        ), Map.of("X-Admin-Token", "test-admin"));

        // market sell with no position -> 422
        Resp mktSellNoPos = postJson("/api/orders", Map.of("ticker", ticker, "side", "SELL", "type", "MARKET", "quantity", 1), apiHeaders(buyerKey, "ms1"));
        assertThat(mktSellNoPos.status).isEqualTo(422);
        assertThat(mktSellNoPos.map().get("code")).isEqualTo("INSUFFICIENT_SHARES");

        // place limit buy then cancel
        Resp buy = postJson("/api/orders", Map.of("ticker", ticker, "side", "BUY", "type", "LIMIT", "quantity", 1, "priceMinor", 50), apiHeaders(buyerKey, "cb1"));
        assertThat(buy.status).isEqualTo(201);
        String orderId = (String) buy.map().get("orderId");

        // not found
        Resp nf = get("/api/orders/" + UUID.randomUUID(), apiHeaders(buyerKey));
        assertThat(nf.status).isEqualTo(404);

        // wrong owner cannot see/cancel
        Resp wrongOwner = delete("/api/orders/" + orderId, apiHeaders(mmKey));
        assertThat(wrongOwner.status).isIn(403, 404);

        // cancel ok
        Resp cancelled = delete("/api/orders/" + orderId, apiHeaders(buyerKey));
        assertThat(cancelled.status).isEqualTo(200);
        assertThat(cancelled.map().get("status")).isEqualTo("CANCELLED");

        // cancel again -> not cancellable
        Resp cancelAgain = delete("/api/orders/" + orderId, apiHeaders(buyerKey));
        assertThat(cancelAgain.status).isIn(409, 422);

        // get after cancel
        Resp got = get("/api/orders/" + orderId, apiHeaders(buyerKey));
        assertThat(got.status).isEqualTo(200);
        assertThat(got.map().get("status")).isEqualTo("CANCELLED");

        // list orders by status
        Resp list = get("/api/orders?status=CANCELLED&ticker=" + ticker, apiHeaders(buyerKey));
        assertThat(list.status).isEqualTo(200);
        assertThat(list.list()).isNotEmpty();
    }

    @Test
    void auth_confirm_login_jwt_and_errorHandlerBranches() throws Exception {
        // register
        Resp reg = postJson("/api/auth/register", Map.of(
                "email", "jwt@example.com",
                "password", "password123",
                "displayName", "Jwt User"
        ), Map.of());
        assertThat(reg.status).isEqualTo(201);

        // fetch verification token from DB (email stored in credentials; use playerId from response)
        UUID playerId = UUID.fromString((String) ((Map<String, Object>) reg.map().get("player")).get("playerId"));
        String token = dsl.select(EMAIL_VERIFICATION_TOKENS.TOKEN)
                .from(EMAIL_VERIFICATION_TOKENS)
                .where(EMAIL_VERIFICATION_TOKENS.PLAYER_ID.eq(playerId))
                .orderBy(EMAIL_VERIFICATION_TOKENS.CREATED_AT.desc())
                .limit(1)
                .fetchOne(EMAIL_VERIFICATION_TOKENS.TOKEN);
        assertThat(token).isNotBlank();

        // confirm via GET convenience endpoint
        Resp confirm = get("/api/auth/confirm?token=" + token, Map.of());
        assertThat(confirm.status).isEqualTo(200);
        Map<String, Object> auth = confirm.map();
        String jwt = (String) auth.get("accessToken");
        assertThat(jwt).isNotBlank();
        assertThat(auth.get("tokenType")).isEqualTo("Bearer");

        // login after verification
        Resp login = postJson("/api/auth/login", Map.of("email", "jwt@example.com", "password", "password123"), Map.of());
        assertThat(login.status).isEqualTo(200);
        String jwt2 = (String) login.map().get("accessToken");
        assertThat(jwt2).isNotBlank();

        // /api/me with JWT
        Resp me = get("/api/me", Map.of("Authorization", "Bearer " + jwt2));
        assertThat(me.status).isEqualTo(200);
        Map<String, Object> meBody = me.map();
        assertThat(meBody.get("email")).isEqualTo("jwt@example.com");
        assertThat(meBody.get("kind")).isEqualTo("HUMAN");

        // bad bearer token -> 401
        Resp badJwt = get("/api/me", Map.of("Authorization", "Bearer bad.token.here"));
        assertThat(badJwt.status).isIn(401, 403);

        // malformed JSON -> 400 (error handler branch)
        HttpRequest badJsonReq = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{bad"))
                .build();
        HttpResponse<String> badJson = http.send(badJsonReq, HttpResponse.BodyHandlers.ofString());
        assertThat(badJson.statusCode()).isEqualTo(400);

        // method not supported -> 405
        HttpRequest methodReq = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/login"))
                .GET().build();
        HttpResponse<String> methodResp = http.send(methodReq, HttpResponse.BodyHandlers.ofString());
        assertThat(methodResp.statusCode()).isEqualTo(405);

        // unknown route -> 404
        Resp notFound = get("/api/no-such-route", Map.of("Authorization", "Bearer " + jwt2));
        assertThat(notFound.status).isIn(404, 401, 403);
    }

    @Test
    void exchangeCoreService_directValidationAndErrors() throws Exception {
        // invalid account creation
        assertThatThrownBy(() -> core.createAccount(UUID.randomUUID(), -1)).isInstanceOf(ApiException.class);

        // get missing account
        assertThatThrownBy(() -> core.getAccount(UUID.randomUUID())).isInstanceOf(ApiException.class);

        // invalid instrument
        assertThatThrownBy(() -> core.registerInstrument("bad", UUID.randomUUID(), 100, 100, UUID.randomUUID()))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> core.registerInstrument("OK", UUID.randomUUID(), 0, 100, UUID.randomUUID()))
                .isInstanceOf(ApiException.class);

        // valid instrument registration (use real players/accounts created via admin API)
        UUID mm = UUID.fromString((String) createPlayer("CoreMM", "BOT").get("playerId"));
        UUID p = UUID.fromString((String) createPlayer("CoreP", "HUMAN").get("playerId"));
        // ensure accounts exist (admin creation may already do it; createAccount is insert)
        try { core.createAccount(mm, 0); } catch (Exception ignored) { /* may already exist */ }
        try { core.createAccount(p, 1000); } catch (Exception ignored) { /* may already exist */ }

        String ticker = "Z" + UUID.randomUUID().toString().substring(0, 6).toUpperCase().replaceAll("[^A-Z0-9]", "A");
        Instrument inst = core.registerInstrument(ticker, UUID.randomUUID(), 100, 50, mm);
        assertThat(inst.ticker()).isNotBlank();

        // duplicate instrument
        String t = inst.ticker();
        assertThatThrownBy(() -> core.registerInstrument(t, UUID.randomUUID(), 100, 50, mm))
                .isInstanceOf(ApiException.class);

        // unknown ticker
        assertThatThrownBy(() -> core.getInstrument("NOPEZZ")).isInstanceOf(ApiException.class);

        // reserve/release buy funds errors
        assertThatThrownBy(() -> core.reserveBuyFunds(p, 0)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> core.reserveBuyFunds(p, 200000000)).isInstanceOf(ApiException.class);
        core.reserveBuyFunds(p, 300);
        assertThatThrownBy(() -> core.releaseBuyFunds(p, 400)).isInstanceOf(ApiException.class);
        core.releaseBuyFunds(p, 300);
        Account acc = core.getAccount(p);
        assertThat(acc.availableMinor()).isGreaterThanOrEqualTo(1000);

        // reserve/release sell shares errors
        assertThatThrownBy(() -> core.reserveSellShares(p, t, 1)).isInstanceOf(ApiException.class); // no position
        core.reserveSellShares(mm, t, 10);
        assertThatThrownBy(() -> core.releaseSellShares(mm, t, 11)).isInstanceOf(ApiException.class);
        core.releaseSellShares(mm, t, 10);

        // applyTrade validation
        UUID buyer = UUID.fromString((String) createPlayer("CoreB", "HUMAN").get("playerId"));
        UUID seller = UUID.fromString((String) createPlayer("CoreS", "HUMAN").get("playerId"));
        try { core.createAccount(buyer, 10000); } catch (Exception ignored) { }
        try { core.createAccount(seller, 0); } catch (Exception ignored) { }
        assertThatThrownBy(() -> core.applyTrade(t, buyer, buyer, 1, 100, 100)).isInstanceOf(ApiException.class); // self trade
        assertThatThrownBy(() -> core.applyTrade(t, buyer, seller, 0, 100, 100)).isInstanceOf(ApiException.class); // bad qty
        assertThatThrownBy(() -> core.applyTrade(t, buyer, seller, 1, 100, 50)).isInstanceOf(ApiException.class); // release < cost
    }

    private Map<String, Object> createPlayer(String name, String kind) throws Exception {
        Resp resp = postJson("/admin/players", Map.of("displayName", name, "kind", kind), Map.of("X-Admin-Token", "test-admin"));
        assertThat(resp.status).isEqualTo(201);
        return resp.map();
    }

    private Map<String, String> apiHeaders(String apiKey) { return Map.of("X-API-Key", apiKey); }
    private Map<String, String> apiHeaders(String apiKey, String idem) { return Map.of("X-API-Key", apiKey, "Idempotency-Key", idem); }

    private Resp get(String path, Map<String, String> headers) throws Exception { return send("GET", path, null, headers); }
    private Resp delete(String path, Map<String, String> headers) throws Exception { return send("DELETE", path, null, headers); }
    private Resp postJson(String path, Object body, Map<String, String> headers) throws Exception { return send("POST", path, body, headers); }

    private Resp send(String method, String path, Object body, Map<String, String> headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (body != null) {
            b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            b.header("Content-Type", "application/json");
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        headers.forEach(b::header);
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(r.statusCode(), r.body(), r.headers().map());
    }

    record Resp(int status, String body, Map<String, List<String>> headers) {
        Map<String, Object> map() throws Exception { return new ObjectMapper().readValue(body, new TypeReference<>() {}); }
        List<Object> list() throws Exception { return new ObjectMapper().readValue(body, new TypeReference<>() {}); }
        String header(String name) { return headers.entrySet().stream().filter(e -> e.getKey() != null && e.getKey().equalsIgnoreCase(name)).flatMap(e -> e.getValue().stream()).findFirst().orElse(null); }
    }
}
