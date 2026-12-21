// market-data-service read API workload test.
//
// Covers quotes, candle history, hype/single, hype/batch, hype series,
// top movers and leaderboard. Auth is optional: the service only validates
// X-API-Key when lolance.security.api-key.require=true. If that is enabled,
// set API_KEYS or PLAYER_API_KEY, or MARKET_DATA_REQUIRE_KEY=true to
// provision BOT keys in setup.
//
// The long-lived SSE endpoint /api/quotes/stream is intentionally excluded
// from this HTTP RPS scenario: it is a persistent stream, not a request/response
// endpoint, and k6 does not expose a first-class SSE client.
//
// Run:
//   k6 run -e RATE=50 -e DURATION=1m load-tests/services/market-data.js
import http from 'k6/http';
import { check } from 'k6';
import { cfg, envBool, envInt, envList, arrivalScenario, serviceThresholds } from '../lib/config.js';
import {
  ensureTickers,
  apiKeyHeaders,
  rotatingKey,
  createApiKeyPool,
  pickWeighted,
  parseJson,
} from '../lib/common.js';

const rate = envInt('RATE', 50);

export const options = {
  scenarios: {
    market_data_read: arrivalScenario('marketDataRead', rate),
  },
  setupTimeout: '180s',
  thresholds: serviceThresholds({
    'checks{scenario:market_data_read}': ['rate>0.99'],
  }),
};

export function setup() {
  const tickers = ensureTickers(5);
  let keys = envList('API_KEYS', []);
  if (keys.length === 0 && cfg.playerApiKey) {
    keys = [cfg.playerApiKey];
  } else if (keys.length === 0 && envBool('MARKET_DATA_REQUIRE_KEY', false)) {
    keys = createApiKeyPool(envInt('PLAYER_POOL_SIZE', 5), 'BOT', 'k6-marketdata');
  }
  const ready = httpGet(cfg.marketDataUrl + '/api/quotes', {}, 'readiness');
  if (ready.status !== 200) {
    throw new Error(
      'market-data GET /api/quotes failed: HTTP ' + ready.status + ' body=' + String(ready.body).slice(0, 200)
    );
  }
  return { tickers: tickers, keys: keys };
}

function httpGet(url, headers, operation) {
  return http.get(url, { headers: headers, tags: { operation: operation } });
}

function requestHeaders(keys, vu, iter) {
  if (!keys || !keys.length) {
    return { Accept: 'application/json' };
  }
  const key = rotatingKey(keys, vu, iter);
  return apiKeyHeaders(key);
}

export default function marketDataRead(data) {
  const tickers = data.tickers;
  const ticker = tickers[Math.floor(Math.random() * tickers.length)];
  const headers = requestHeaders(data.keys, __VU, __ITER);
  const batchTickers = tickers.slice(0, Math.min(5, tickers.length)).join(',');
  const by = ['price', 'hype', 'velocity'][Math.floor(Math.random() * 3)];

  const op = pickWeighted([
    {
      weight: 20,
      name: 'quotes',
      url: cfg.marketDataUrl + '/api/quotes',
    },
    {
      weight: 15,
      name: 'candles',
      url: cfg.marketDataUrl + '/api/candles/' + encodeURIComponent(ticker) + '?interval=1m&limit=100',
    },
    {
      weight: 15,
      name: 'hype_single',
      url: cfg.marketDataUrl + '/api/hype/' + encodeURIComponent(ticker) + '?window=15m',
    },
    {
      weight: 10,
      name: 'hype_batch',
      url: cfg.marketDataUrl + '/api/hype?tickers=' + encodeURIComponent(batchTickers) + '&window=15m',
    },
    {
      weight: 10,
      name: 'hype_series',
      url:
        cfg.marketDataUrl +
        '/api/hype/' +
        encodeURIComponent(ticker) +
        '/series?window=1h&step=1m',
    },
    {
      weight: 15,
      name: 'top_movers',
      url:
        cfg.marketDataUrl +
        '/api/analytics/top-movers?window=15m&by=' +
        by +
        '&limit=10&offset=0',
    },
    {
      weight: 10,
      name: 'leaderboard',
      url: cfg.marketDataUrl + '/api/leaderboard?limit=50',
    },
  ]);

  const res = httpGet(op.url, headers, op.name);
  const ok = check(res, {
    ['market-data ' + op.name + ' status 200']: (r) => r.status === 200,
  });
  if (ok && op.name !== 'leaderboard' && res.body) {
    // Touch the parser to catch non-JSON responses; do not validate schema here.
    parseJson(res);
  }
  if (!ok) {
    console.error(
      '[market-data:' + op.name + '] HTTP ' + res.status + ' body=' + String(res.body || '').slice(0, 300)
    );
  }
}
