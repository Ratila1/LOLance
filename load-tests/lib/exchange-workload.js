// Reusable exchange workload shared by the service test and the max-RPS test.
//
// Every request is authenticated with a player API key. That is intentional:
// the exchange rate-limits anonymous callers by IP (10 rps by default), while
// per-player limits make it possible to drive real load from one k6 host.
import http from 'k6/http';
import { check } from 'k6';
import { cfg } from './config.js';
import { apiKeyHeaders, internalHeaders, parseJson, uuid, pickWeighted, randomInt } from './common.js';

const OK = http.expectedStatuses ? http.expectedStatuses(200) : null;
const OK_OR_CREATED = http.expectedStatuses ? http.expectedStatuses(200, 201) : null;
const CANCEL_OK = http.expectedStatuses ? http.expectedStatuses(200, 404, 409) : null;

const READ_OPERATIONS = [
  {
    weight: 20,
    name: 'quotes',
    run: (ctx) =>
      http.get(cfg.exchangeUrl + '/api/quotes', requestOptions(ctx.key, 'quotes', OK)),
  },
  {
    weight: 12,
    name: 'instruments',
    run: (ctx) =>
      http.get(cfg.exchangeUrl + '/api/instruments', requestOptions(ctx.key, 'instruments', OK)),
  },
  {
    weight: 10,
    name: 'instrument',
    run: (ctx) =>
      http.get(
        cfg.exchangeUrl + '/api/instruments/' + encodeURIComponent(ctx.ticker),
        requestOptions(ctx.key, 'instrument', OK)
      ),
  },
  {
    weight: 15,
    name: 'orderbook',
    run: (ctx) =>
      http.get(
        cfg.exchangeUrl + '/api/orderbook/' + encodeURIComponent(ctx.ticker) + '?depth=10',
        requestOptions(ctx.key, 'orderbook', OK)
      ),
  },
  {
    weight: 8,
    name: 'trades',
    run: (ctx) =>
      http.get(
        cfg.exchangeUrl + '/api/trades?ticker=' + encodeURIComponent(ctx.ticker) + '&page=0&size=20',
        requestOptions(ctx.key, 'trades', OK)
      ),
  },
  {
    weight: 10,
    name: 'portfolio',
    run: (ctx) =>
      http.get(cfg.exchangeUrl + '/api/portfolio', requestOptions(ctx.key, 'portfolio', OK)),
  },
  {
    weight: 8,
    name: 'orders',
    run: (ctx) =>
      http.get(
        cfg.exchangeUrl + '/api/orders?status=OPEN&page=0&size=20',
        requestOptions(ctx.key, 'orders', OK)
      ),
  },
  {
    weight: 5,
    name: 'me',
    run: (ctx) => http.get(cfg.exchangeUrl + '/api/me', requestOptions(ctx.key, 'me', OK)),
  },
  {
    weight: 2,
    name: 'reconcile',
    run: () =>
      http.get(cfg.exchangeUrl + '/internal/reconcile/portfolios', {
        headers: internalHeaders(),
        tags: { operation: 'reconcile' },
        responseCallback: OK,
      }),
  },
];

const TRADE_OPERATION = {
  weight: 10,
  name: 'place-cancel',
  run: (ctx) => {
    const headers = apiKeyHeaders(ctx.key, {
      'Idempotency-Key':
        'k6-' + uuid().replace(/-/g, '') + '-' + String(ctx.vu) + '-' + String(ctx.iter),
    });
    const payload = {
      ticker: ctx.ticker,
      side: 'BUY',
      type: 'LIMIT',
      quantity: 1,
      // BUY at 1 minor cannot cross the market for a normally priced
      // instrument, so the order rests and is cancelled immediately.
      priceMinor: 1,
    };
    const place = http.post(
      cfg.exchangeUrl + '/api/orders',
      JSON.stringify(payload),
      Object.assign(requestOptions(ctx.key, 'place_order', OK_OR_CREATED), { headers })
    );
    check(place, { 'place order status is 200/201': (r) => r.status === 200 || r.status === 201 });
    const statuses = [place.status];
    const order = parseJson(place);
    if ((place.status === 200 || place.status === 201) && order && order.orderId) {
      const cancel = http.del(
        cfg.exchangeUrl + '/api/orders/' + encodeURIComponent(order.orderId),
        null,
        requestOptions(ctx.key, 'cancel_order', CANCEL_OK)
      );
      check(cancel, { 'cancel order status is allowed': (r) => [200, 404, 409].indexOf(r.status) !== -1 });
      statuses.push(cancel.status);
    }
    return statuses;
  },
};

function requestOptions(apiKey, operation, responseCallback) {
  const options = {
    headers: apiKeyHeaders(apiKey),
    tags: { operation: operation },
  };
  if (responseCallback) {
    options.responseCallback = responseCallback;
  }
  return options;
}

function checkSingle(res, operation) {
  const ok = check(res, {
    ['exchange ' + operation + ' status is 200']: (r) => r.status === 200,
  });
  if (!ok) {
    console.error(
      '[exchange:' + operation + '] HTTP ' + res.status + ' body=' + String(res.body || '').slice(0, 300)
    );
  }
  return res.status;
}

export function executeExchangeStep(ctx, mode) {
  const weighted = READ_OPERATIONS.concat(mode === 'read' ? [] : [TRADE_OPERATION]);
  const operation = pickWeighted(weighted);
  if (operation.name === 'place-cancel') {
    return operation.run(ctx);
  }
  const res = operation.run(ctx);
  return [checkSingle(res, operation.name)];
}

export function createExchangeContext(data, vu, iter) {
  const keys = data.keys && data.keys.length ? data.keys : [''];
  const tickers = data.tickers && data.tickers.length ? data.tickers : ['LT01'];
  const key = keys[(Math.abs(vu) * 7919 + iter) % keys.length];
  const ticker = tickers[randomInt(0, tickers.length - 1)];
  return { key: key, ticker: ticker, vu: vu, iter: iter };
}
