// notification-service API workload test.
//
// Uses X-API-Key (introspected through exchange, cached 60s) for player routes
// and X-Admin-Token for GET /admin/dlq. Mutating DLQ replay and digest
// generation endpoints are intentionally excluded from the default load test.
//
// Run:
//   k6 run -e RATE=20 -e DURATION=1m load-tests/services/notification-service.js
import http from 'k6/http';
import { check } from 'k6';
import { cfg, envInt, envList, arrivalScenario, serviceThresholds } from '../lib/config.js';
import {
  adminHeaders,
  apiKeyHeaders,
  createApiKeyPool,
  jsonHeaders,
  parseJson,
  pickWeighted,
  rotatingKey,
} from '../lib/common.js';

const rate = envInt('RATE', 20);

export const options = {
  scenarios: {
    notification_api: arrivalScenario('notificationApi', rate),
  },
  setupTimeout: '120s',
  thresholds: serviceThresholds({
    'checks{scenario:notification_api}': ['rate>0.99'],
  }),
};

export function setup() {
  let keys = envList('API_KEYS', []);
  if (keys.length === 0 && cfg.playerApiKey) {
    keys = [cfg.playerApiKey];
  }
  if (keys.length === 0) {
    keys = createApiKeyPool(envInt('PLAYER_POOL_SIZE', 5), 'BOT', 'k6-notify');
  }

  // Warm notification-service's 60s API-key introspection cache before the
  // load starts. Without this, a cold burst of concurrent VUs would all call
  // exchange /api/me and could hit the per-player 10 rps limit.
  keys.forEach((key) => {
    const res = http.get(cfg.notificationUrl + '/api/subscriptions', {
      headers: apiKeyHeaders(key),
      tags: { phase: 'setup', setup: 'warm_api_key_cache' },
    });
    if (res.status !== 200) {
      throw new Error(
        'notification /api/subscriptions warmup failed for a player key: HTTP ' + res.status +
          ' body=' + String(res.body).slice(0, 300) +
          ' (check X-API-Key introspection against exchange)'
      );
    }
  });

  return {
    keys: keys,
    ticker: __ENV.SUB_TICKER || 'LT01',
  };
}

function uniqueThreshold(vu, iter) {
  return 1 + ((vu * 1000003 + iter * 7919 + Date.now()) % 2000000000);
}

export default function notificationApi(data) {
  const headers = apiKeyHeaders(rotatingKey(data.keys, __VU, __ITER));
  const op = pickWeighted([
    { weight: 30, name: 'list_subscriptions' },
    { weight: 15, name: 'telegram_status' },
    { weight: 10, name: 'telegram_link_get' },
    { weight: 15, name: 'admin_dlq' },
    { weight: 15, name: 'subscription_create_delete' },
    { weight: 5, name: 'telegram_link_post' },
    { weight: 10, name: 'admin_dlq_small' },
  ]);

  if (op.name === 'list_subscriptions') {
    const res = http.get(cfg.notificationUrl + '/api/subscriptions', {
      headers: headers,
      tags: { operation: op.name },
    });
    check(res, { 'notification list subscriptions 200': (r) => r.status === 200 });
    return;
  }

  if (op.name === 'telegram_status') {
    const res = http.get(cfg.notificationUrl + '/api/telegram/status', {
      headers: headers,
      tags: { operation: op.name },
    });
    check(res, { 'notification telegram status 200': (r) => r.status === 200 });
    return;
  }

  if (op.name === 'telegram_link_get') {
    const res = http.get(cfg.notificationUrl + '/api/telegram/link', {
      headers: headers,
      tags: { operation: op.name },
    });
    check(res, { 'notification telegram link get 200': (r) => r.status === 200 });
    return;
  }

  if (op.name === 'telegram_link_post') {
    const res = http.post(cfg.notificationUrl + '/api/telegram/link', '{}', {
      headers: headers,
      tags: { operation: op.name },
    });
    check(res, { 'notification telegram link post 201': (r) => r.status === 201 });
    return;
  }

  if (op.name === 'admin_dlq' || op.name === 'admin_dlq_small') {
    const limit = op.name === 'admin_dlq' ? 50 : 5;
    const res = http.get(cfg.notificationUrl + '/admin/dlq?limit=' + limit, {
      headers: adminHeaders(),
      tags: { operation: op.name },
    });
    check(res, { 'notification admin dlq 200': (r) => r.status === 200 });
    return;
  }

  // Create a unique PRICE_ABOVE subscription and immediately delete it, so the
  // load does not accumulate toward the 100-subscription per-player cap.
  const payload = {
    type: 'PRICE_ABOVE',
    ticker: data.ticker,
    thresholdMinor: uniqueThreshold(__VU, __ITER),
    oneShot: true,
  };
  const created = http.post(cfg.notificationUrl + '/api/subscriptions', JSON.stringify(payload), {
    headers: headers,
    tags: { operation: 'subscription_create' },
  });
  const okCreated = check(created, {
    'notification create subscription 201': (r) => r.status === 201,
  });
  if (!okCreated) {
    console.error(
      '[notification:subscription_create] HTTP ' + created.status +
        ' body=' + String(created.body || '').slice(0, 300)
    );
    return;
  }
  const body = parseJson(created);
  if (!body || !body.id) {
    console.error('[notification:subscription_create] response missing id: ' + String(created.body).slice(0, 200));
    return;
  }
  const removed = http.del(cfg.notificationUrl + '/api/subscriptions/' + encodeURIComponent(body.id), null, {
    headers: headers,
    tags: { operation: 'subscription_delete' },
  });
  check(removed, {
    'notification delete subscription 204 or 404': (r) => r.status === 204 || r.status === 404,
  });
}
