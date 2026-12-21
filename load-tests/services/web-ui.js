// web-ui / nginx reverse proxy end-to-end workload test.
//
// Drives the same public path a browser uses (static UI plus every nginx
// location: meme-service, market-data, graphql-bff, notification-service,
// exchange-service and the admin/internal proxy routes).
//
// Run:
//   k6 run -e RATE=30 -e DURATION=1m load-tests/services/web-ui.js
import http from 'k6/http';
import { check } from 'k6';
import { cfg, envInt, envList, arrivalScenario, serviceThresholds } from '../lib/config.js';
import {
  ensureTickers,
  ensureMemes,
  createApiKeyPool,
  jsonHeaders,
  adminHeaders,
  internalHeaders,
  apiKeyHeaders,
  rotatingKey,
  pickWeighted,
  graphqlError,
  uniqueSuffix,
} from '../lib/common.js';

const rate = envInt('RATE', 30);
const subTicker = __ENV.SUB_TICKER || 'LT01';

export const options = {
  scenarios: {
    web_ui_nginx: arrivalScenario('webUiNginx', rate),
  },
  setupTimeout: '180s',
  thresholds: serviceThresholds(),
};

export function setup() {
  const tickers = ensureTickers(2);
  const memes = ensureMemes(3).memes;
  let keys = envList('API_KEYS', []);
  if (keys.length === 0 && cfg.playerApiKey) {
    keys = [cfg.playerApiKey];
  } else if (keys.length === 0) {
    keys = createApiKeyPool(envInt('PLAYER_POOL_SIZE', 5), 'BOT', 'k6-webui');
  }
  const root = http.get(cfg.webUiUrl + '/', { tags: { phase: 'setup', setup: 'nginx_root' } });
  if (root.status !== 200) {
    throw new Error(
      'web-ui GET / failed: HTTP ' + root.status + ' body=' + String(root.body).slice(0, 200)
    );
  }
  return {
    tickers: tickers,
    memes: memes,
    keys: keys,
    subTicker: subTicker,
  };
}

function record(res, name, expected, details) {
  const ok = check(res, {
    ['web-ui ' + name + ' status ' + expected]: (r) =>
      expected.indexOf(r.status) !== -1,
  });
  if (!ok) {
    console.error(
      '[web-ui:' + name + '] HTTP ' + res.status + ' body=' + String(res.body || '').slice(0, 300)
    );
  }
  return ok;
}

export default function webUiNginx(data) {
  const ticker = data.tickers[Math.floor(Math.random() * data.tickers.length)];
  const meme = data.memes[Math.floor(Math.random() * data.memes.length)];
  const key = rotatingKey(data.keys, __VU, __ITER);
  const keyHeaders = apiKeyHeaders(key);
  const batchTickers = data.tickers.join(',');

  const op = pickWeighted([
    { weight: 15, name: 'static_root' },
    { weight: 15, name: 'memes_list' },
    { weight: 12, name: 'market_quotes' },
    { weight: 8, name: 'market_hype_batch' },
    { weight: 8, name: 'market_top_movers' },
    { weight: 6, name: 'market_leaderboard' },
    { weight: 8, name: 'exchange_instruments' },
    { weight: 5, name: 'exchange_portfolio' },
    { weight: 5, name: 'exchange_orderbook' },
    { weight: 8, name: 'graphql' },
    { weight: 5, name: 'notification_subscriptions' },
    { weight: 5, name: 'notification_create_delete' },
    { weight: 4, name: 'notification_admin_dlq' },
    { weight: 2, name: 'exchange_internal_reconcile' },
    { weight: 3, name: 'notification_telegram_status' },
  ]);

  if (op.name === 'static_root') {
    record(http.get(cfg.webUiUrl + '/', { tags: { operation: op.name } }), op.name, [200]);
    return;
  }
  if (op.name === 'memes_list') {
    const res = http.get(
      cfg.webUiUrl + '/api/v1/memes?page=0&size=20&sort=viralityScore,desc',
      { tags: { operation: op.name } }
    );
    record(res, op.name, [200]);
    return;
  }
  if (op.name === 'market_quotes') {
    record(
      http.get(cfg.webUiUrl + '/api/quotes', { tags: { operation: op.name } }),
      op.name,
      [200]
    );
    return;
  }
  if (op.name === 'market_hype_batch') {
    record(
      http.get(
        cfg.webUiUrl + '/api/hype?tickers=' + encodeURIComponent(batchTickers) + '&window=15m',
        { tags: { operation: op.name } }
      ),
      op.name,
      [200]
    );
    return;
  }
  if (op.name === 'market_top_movers') {
    record(
      http.get(
        cfg.webUiUrl + '/api/analytics/top-movers?window=15m&by=price&limit=10&offset=0',
        { tags: { operation: op.name } }
      ),
      op.name,
      [200]
    );
    return;
  }
  if (op.name === 'market_leaderboard') {
    record(
      http.get(cfg.webUiUrl + '/api/leaderboard?limit=20', { tags: { operation: op.name } }),
      op.name,
      [200]
    );
    return;
  }
  if (op.name === 'exchange_instruments') {
    const res = http.get(cfg.webUiUrl + '/api/instruments', {
      headers: keyHeaders,
      tags: { operation: op.name },
    });
    record(res, op.name, [200]);
    return;
  }
  if (op.name === 'exchange_portfolio') {
    const res = http.get(cfg.webUiUrl + '/api/portfolio', {
      headers: keyHeaders,
      tags: { operation: op.name },
    });
    record(res, op.name, [200]);
    return;
  }
  if (op.name === 'exchange_orderbook') {
    const res = http.get(
      cfg.webUiUrl + '/api/orderbook/' + encodeURIComponent(ticker) + '?depth=10',
      { headers: keyHeaders, tags: { operation: op.name } }
    );
    record(res, op.name, [200]);
    return;
  }
  if (op.name === 'graphql') {
    const res = http.post(
      cfg.webUiUrl + '/graphql',
      JSON.stringify({ query: '{ marketQuotes { ticker lastPriceMinor } }' }),
      { headers: keyHeaders, tags: { operation: op.name } }
    );
    if (record(res, op.name, [200])) {
      const gqlError = graphqlError(res);
      check(res, { 'web-ui graphql no errors': () => !gqlError });
      if (gqlError) {
        console.error('[web-ui:graphql] errors=' + String(gqlError).slice(0, 300));
      }
    }
    return;
  }
  if (op.name === 'notification_subscriptions') {
    const res = http.get(cfg.webUiUrl + '/api/subscriptions', {
      headers: keyHeaders,
      tags: { operation: op.name },
    });
    record(res, op.name, [200]);
    return;
  }
  if (op.name === 'notification_create_delete') {
    const threshold = Math.floor(Math.random() * 1000000000) + 1;
    const created = http.post(
      cfg.webUiUrl + '/api/subscriptions',
      JSON.stringify({
        type: 'PRICE_ABOVE',
        ticker: data.subTicker,
        thresholdMinor: threshold,
        oneShot: true,
      }),
      { headers: keyHeaders, tags: { operation: op.name + '_create' } }
    );
    const ok = record(created, op.name + '_create', [201]);
    let id = null;
    if (ok) {
      try {
        const body = JSON.parse(created.body);
        id = body && body.id ? String(body.id) : null;
      } catch (e) {
        id = null;
      }
    }
    if (id) {
      const removed = http.del(cfg.webUiUrl + '/api/subscriptions/' + encodeURIComponent(id), null, {
        headers: keyHeaders,
        tags: { operation: op.name + '_delete' },
      });
      record(removed, op.name + '_delete', [204, 404]);
    }
    return;
  }
  if (op.name === 'notification_admin_dlq') {
    const res = http.get(cfg.webUiUrl + '/admin/dlq?limit=5', {
      headers: adminHeaders({ Accept: 'application/json' }),
      tags: { operation: op.name },
    });
    record(res, op.name, [200]);
    return;
  }
  if (op.name === 'exchange_internal_reconcile') {
    const res = http.get(cfg.webUiUrl + '/internal/reconcile/portfolios', {
      headers: internalHeaders(),
      tags: { operation: op.name },
    });
    record(res, op.name, [200]);
    return;
  }
  if (op.name === 'notification_telegram_status') {
    const res = http.get(cfg.webUiUrl + '/api/telegram/status', {
      headers: keyHeaders,
      tags: { operation: op.name },
    });
    record(res, op.name, [200]);
    return;
  }
}
