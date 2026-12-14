# Exchange Contracts

## REST (OpenAPI)
- Source of truth (current exchange-service): `../openapi/exchange.yaml`
- Covers: auth, instruments/orderbook/trades/quotes, orders (idempotency + `Idempotent-Replayed`), portfolio, `/api/me`, admin, internal reconcile.
- Error format: RFC 9457 `application/problem+json` with `code` and `traceId`.
- Rate limiting: `/api/**` returns `429 RATE_LIMITED` with `Retry-After`, `X-RateLimit-Limit`, `X-RateLimit-Remaining`.

## Kafka topics (exchange)
- Consumes: `memes` (`MemeListed`, `MemeDelisted`)
- Produces: `orders`, `trades`, `players` (transactional outbox)
- DLT: `<topic>.DLT` (consumer DLT via error handler; outbox publisher also routes exhausted publish failures to DLT)

## Event envelope / headers
- Payload envelope fields (all produced events): `eventId` (UUID), `eventType`, `schemaVersion` (1), `occurredAt` (ISO-8601).
- Kafka headers (outbox publisher): `event-id`, `event-type`, `outbox-id`, `schema-version`, optional `traceparent`.
- DLT headers (outbox publisher): `dlt-original-topic`, `dlt-error-message` (+ base headers above).

## Produced event payloads (current implementation)

### TradeExecuted (`trades`, key = ticker)
Fields: `eventId,eventType,schemaVersion,occurredAt,tradeId,ticker,sequence,priceMinor,quantity,buyerId,sellerId,buyOrderId,sellOrderId,kind`.
`kind`: `NORMAL | DELISTING_SETTLEMENT`.

### Order events (`orders`, key = ticker)
`eventType`: `OrderPlaced | OrderPartiallyFilled | OrderFilled | OrderCancelled | OrderRejected`.
Fields: `eventId,eventType,schemaVersion,occurredAt,orderId,playerId,ticker,side,type,quantity,priceMinor,filledQuantity,status,reason`.

### PlayerRegistered (`players`, key = playerId)
Fields: `eventId,eventType,schemaVersion,occurredAt,playerId,displayName,kind,initialBalanceMinor`.

## Consumed event payloads (`memes`)

### MemeListed
Fields: `eventId,occurredAt,schemaVersion,memeId,ticker,title,imageUrl,tags,initialPriceMinor,totalShares` (extra fields tolerated).

### MemeDelisted
Fields: `eventId,occurredAt,schemaVersion,memeId,ticker,reason,newsId` (extra fields tolerated).

## Fixtures
- `../fixtures/events/meme-listed.json`
- `../fixtures/events/meme-delisted.json`
- `../fixtures/events/order-placed.json`
- `../fixtures/events/order-partially-filled.json`
- `../fixtures/events/order-filled.json`
- `../fixtures/events/order-rejected.json`
- `../fixtures/events/order-cancelled.json`
- `../fixtures/events/trade-executed.json`
- `../fixtures/events/player-registered.json`