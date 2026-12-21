import http from 'k6/http';
import { check, sleep } from 'k6';
import exec from 'k6/execution';
import { Counter, Gauge, Rate, Trend } from 'k6/metrics';

// Configuration from environment
const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8084').replace(/\/+$/, '');
const EXCHANGE_URL = (__ENV.EXCHANGE_URL || 'http://localhost:8081').replace(/\/+$/, '');
const HYPE_NEWS_URL = (__ENV.HYPE_NEWS_URL || 'http://localhost:8092').replace(/\/+$/, '');
const INITIAL_TICKER = (__ENV.TICKER || '').trim();
const PROFILE = (__ENV.PROFILE || 'load').trim().toLowerCase();
const ADMIN_TOKEN = (__ENV.ADMIN_TOKEN || '').trim();
const USER_API_KEY = (__ENV.USER_API_KEY || '').trim();
const USER_ACCESS_TOKEN = (__ENV.USER_ACCESS_TOKEN || '').trim();
const RUN_TAG = (__ENV.RUN_TAG || new Date().toISOString().replace(/[:.]/g, '-')).trim();
const REPORT_JSON_PATH = (__ENV.REPORT_JSON_PATH || '').trim();
const FORCE_BURST = (__ENV.FORCE_BURST || '').trim().toLowerCase() === 'true';

const RAW_BURST = parseInt(__ENV.BURST_COUNT || '6', 10);
const BURST_COUNT = FORCE_BURST
  ? Math.max(0, isNaN(RAW_BURST) ? 6 : RAW_BURST)
  : Math.min(20, Math.max(0, isNaN(RAW_BURST) ? 6 : RAW_BURST));

const LOAD_API_KEYS = (__ENV.LOAD_API_KEYS || '')
  .split(',')
  .map((s) => s.trim())
  .filter((s) => s.length > 0);

const PROFILES = {
  smoke: {
    duration: '45s',
    stages: [
      { duration: '15s', target: 5 },
      { duration: '20s', target: 5 },
      { duration: '10s', target: 0 },
    ],
  },
  load: {
    duration: '120s',
    stages: [
      { duration: '25s', target: 5 },
      { duration: '35s', target: 25 },
      { duration: '45s', target: 25 },
      { duration: '15s', target: 0 },
    ],
  },
  stress: {
    duration: '180s',
    stages: [
      { duration: '30s', target: 10 },
      { duration: '50s', target: 60 },
      { duration: '70s', target: 80 },
      { duration: '30s', target: 0 },
    ],
  },
  soak: {
    duration: '300s',
    stages: [
      { duration: '30s', target: 20 },
      { duration: '240s', target: 20 },
      { duration: '30s', target: 0 },
    ],
  },
};

const activeProfile = PROFILES[PROFILE] || PROFILES.load;
const hasUserAuth = USER_API_KEY.length > 0 || USER_ACCESS_TOKEN.length > 0;

// Custom k6 metrics (visible live in k6 Web Dashboard)
const notifApiCrudMs = new Trend('notif_api_crud_ms', true);
const notifApiSuccess = new Rate('notif_api_success');
const notifSecurityChecksOk = new Rate('notif_security_checks_ok');
const notifTgTriggered = new Counter('notif_tg_triggered');

const svcKafkaConsumedDelta = new Gauge('svc_kafka_consumed_delta');
const svcRabbitPublishedDelta = new Gauge('svc_rabbit_published_delta');
const svcTgDeliveredDelta = new Gauge('svc_tg_delivered_delta');
const svcRateLimitedDelta = new Gauge('svc_rate_limited_delta');
const svcDedupSkippedDelta = new Gauge('svc_dedup_skipped_delta');
const svcRetryDelta = new Gauge('svc_retry_delta');
const svcDlqSize = new Gauge('svc_dlq_size');
const svcKafkaDltDelta = new Gauge('svc_kafka_dlt_delta');
const svcCbOpen = new Gauge('svc_cb_open');

const scenarios = {
  api_subscriptions_crud: {
    executor: 'ramping-vus',
    exec: 'apiSubscriptionsCrud',
    startVUs: 1,
    stages: activeProfile.stages,
    gracefulRampDown: '5s',
  },
  security_and_contracts: {
    executor: 'constant-vus',
    exec: 'securityAndContracts',
    vus: 1,
    duration: activeProfile.duration,
  },
  metrics_live_poller: {
    executor: 'constant-vus',
    exec: 'metricsLivePoller',
    vus: 1,
    duration: activeProfile.duration,
  },
};

if (hasUserAuth) {
  scenarios.telegram_live_pipeline = {
    executor: 'per-vu-iterations',
    exec: 'telegramLivePipeline',
    vus: 1,
    iterations: 1,
    startTime: '3s',
    maxDuration: '90s',
  };
}

export const options = {
  scenarios,
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],
  thresholds: {
    'http_req_duration{scenario:api_subscriptions_crud}': ['p(95)<300', 'p(99)<500'],
    'http_req_failed{scenario:api_subscriptions_crud}': ['rate<0.01'],
    notif_api_success: ['rate>0.99'],
    notif_security_checks_ok: ['rate==1.0'],
    svc_dlq_size: ['value==0'],
    svc_cb_open: ['value==0'],
  },
};

// Pure JS helpers
function randomHex(len) {
  const chars = '0123456789abcdef';
  let out = '';
  for (let i = 0; i < len; i++) {
    out += chars[Math.floor(Math.random() * 16)];
  }
  return out;
}

function uuidv4() {
  return (
    randomHex(8) +
    '-' +
    randomHex(4) +
    '-4' +
    randomHex(3) +
    '-' +
    ['8', '9', 'a', 'b'][Math.floor(Math.random() * 4)] +
    randomHex(3) +
    '-' +
    randomHex(12)
  );
}

function newTraceparent() {
  const traceId = randomHex(32);
  const spanId = randomHex(16);
  return {
    traceId,
    header: `00-${traceId}-${spanId}-01`,
  };
}

function parsePromMetricSum(body, metricName, requiredLabelSubstring) {
  if (!body) return 0;
  let sum = 0;
  const lines = body.split('\n');
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (!line || line.startsWith('#')) continue;
    if (!line.startsWith(metricName + '{') && !line.startsWith(metricName + ' ')) continue;
    if (requiredLabelSubstring && line.indexOf(requiredLabelSubstring) === -1) continue;
    const parts = line.split(/\s+/);
    if (parts.length >= 2) {
      const val = parseFloat(parts[parts.length - 1]);
      if (!isNaN(val)) {
        sum += val;
      }
    }
  }
  return sum;
}

function snapshotPrometheus() {
  const res = http.get(`${BASE_URL}/actuator/prometheus`, {
    tags: { name: 'actuator_prometheus' },
    timeout: '5s',
  });
  if (res.status !== 200) {
    return null;
  }
  const b = res.body;
  return {
    kafkaConsumed: parsePromMetricSum(b, 'notification_kafka_consumed_total', ''),
    rabbitPublished: parsePromMetricSum(b, 'notification_rabbit_published_total', ''),
    tgDelivered: parsePromMetricSum(b, 'notification_sent_total', 'result="sent"'),
    rateLimited: parsePromMetricSum(b, 'notification_rate_limited_total', ''),
    dedupSkipped: parsePromMetricSum(b, 'notification_dedup_skipped_total', ''),
    retry: parsePromMetricSum(b, 'notification_retry_total', ''),
    dlqSize: parsePromMetricSum(b, 'notification_dlq_size', ''),
    kafkaDlt: parsePromMetricSum(b, 'kafka_dlt_messages_total', 'service="notification-service"'),
    cbOpen: parsePromMetricSum(b, 'resilience4j_circuitbreaker_state', 'state="open"'),
  };
}

function userAuthHeaders(extra) {
  const headers = Object.assign({ 'Content-Type': 'application/json' }, extra || {});
  if (USER_API_KEY) {
    headers['X-API-Key'] = USER_API_KEY;
  } else if (USER_ACCESS_TOKEN) {
    headers['Authorization'] = `Bearer ${USER_ACCESS_TOKEN}`;
  }
  return headers;
}

function discoverLiquidTicker() {
  const res = http.get(`${EXCHANGE_URL}/api/instruments`, { timeout: '10s' });
  if (res.status !== 200) {
    throw new Error(`Failed to fetch instruments from ${EXCHANGE_URL}: HTTP ${res.status}`);
  }
  const instruments = res.json();
  if (!Array.isArray(instruments) || instruments.length === 0) {
    throw new Error('No instruments returned from exchange-service');
  }
  let fallback = '';
  for (let i = 0; i < instruments.length; i++) {
    const inst = instruments[i];
    if (inst.status !== 'TRADING') continue;
    if (!fallback) fallback = inst.ticker;
    const obRes = http.get(`${EXCHANGE_URL}/api/orderbook/${inst.ticker}?depth=5`, { timeout: '5s' });
    if (obRes.status === 200) {
      const ob = obRes.json();
      if (
        Array.isArray(ob.bids) &&
        ob.bids.length > 0 &&
        Array.isArray(ob.asks) &&
        ob.asks.length > 0 &&
        Number(ob.asks[0].priceMinor) > Number(ob.bids[0].priceMinor)
      ) {
        return inst.ticker;
      }
    }
  }
  if (!fallback) {
    throw new Error('No TRADING instrument found on exchange-service');
  }
  return fallback;
}

export function setup() {
  const healthRes = http.get(`${BASE_URL}/actuator/health`, { timeout: '5s' });
  if (healthRes.status !== 200 || healthRes.json('status') !== 'UP') {
    throw new Error(`notification-service health is not UP at ${BASE_URL}: HTTP ${healthRes.status}`);
  }

  if (LOAD_API_KEYS.length === 0) {
    throw new Error('LOAD_API_KEYS is required (comma-separated API keys for isolated API load)');
  }

  const ticker = INITIAL_TICKER || discoverLiquidTicker();
  const baseline = snapshotPrometheus();
  if (!baseline) {
    throw new Error(`Could not scrape baseline Prometheus metrics at ${BASE_URL}/actuator/prometheus`);
  }

  // Sentinel subscription owned by LOAD_API_KEYS[0] for IDOR 404 check by LOAD_API_KEYS[1]
  let sentinelSubId = '';
  if (LOAD_API_KEYS.length >= 2) {
    const sentinelRes = http.post(
      `${BASE_URL}/api/subscriptions`,
      JSON.stringify({
        type: 'PRICE_ABOVE',
        ticker,
        thresholdMinor: 999999999,
        oneShot: true,
      }),
      {
        headers: {
          'Content-Type': 'application/json',
          'X-API-Key': LOAD_API_KEYS[0],
        },
        tags: { name: 'setup_sentinel_sub' },
      }
    );
    if (sentinelRes.status === 201) {
      sentinelSubId = sentinelRes.json('id') || '';
    }
  }

  console.log(
    `[k6 setup] profile=${PROFILE} ticker=${ticker} loadKeys=${LOAD_API_KEYS.length} liveTelegram=${hasUserAuth} burstCount=${BURST_COUNT}`
  );

  return {
    ticker,
    baseline,
    sentinelSubId,
  };
}

export function apiSubscriptionsCrud(data) {
  const key = LOAD_API_KEYS[(exec.vu.idInTest - 1) % LOAD_API_KEYS.length];
  const headers = {
    'Content-Type': 'application/json',
    'X-API-Key': key,
  };

  const threshold = 100000 + Math.floor(Math.random() * 899999999);
  const startMs = Date.now();

  const createRes = http.post(
    `${BASE_URL}/api/subscriptions`,
    JSON.stringify({
      type: 'PRICE_ABOVE',
      ticker: data.ticker,
      thresholdMinor: threshold,
      oneShot: true,
    }),
    { headers, tags: { name: 'POST /api/subscriptions' } }
  );

  const createdOk = check(createRes, {
    'POST /api/subscriptions -> 201': (r) => r.status === 201,
  });

  let subId = '';
  if (createRes.status === 201) {
    subId = createRes.json('id') || '';
  }

  const listRes = http.get(`${BASE_URL}/api/subscriptions`, {
    headers: { 'X-API-Key': key },
    tags: { name: 'GET /api/subscriptions' },
  });
  const listOk = check(listRes, {
    'GET /api/subscriptions -> 200': (r) => r.status === 200,
  });

  const statusRes = http.get(`${BASE_URL}/api/telegram/status`, {
    headers: { 'X-API-Key': key },
    tags: { name: 'GET /api/telegram/status' },
  });
  const statusOk = check(statusRes, {
    'GET /api/telegram/status -> 200': (r) => r.status === 200,
  });

  let deleteOk = true;
  if (subId) {
    const delRes = http.del(`${BASE_URL}/api/subscriptions/${subId}`, null, {
      headers: { 'X-API-Key': key },
      tags: { name: 'DELETE /api/subscriptions/{id}' },
    });
    deleteOk = check(delRes, {
      'DELETE /api/subscriptions/{id} -> 204': (r) => r.status === 204,
    });
  }

  let healthOk = true;
  if (exec.vu.iterationInInstance % 5 === 0) {
    const hRes = http.get(`${BASE_URL}/actuator/health`, {
      tags: { name: 'GET /actuator/health' },
    });
    healthOk = check(hRes, {
      'GET /actuator/health -> 200': (r) => r.status === 200,
    });
  }

  notifApiCrudMs.add(Date.now() - startMs);
  notifApiSuccess.add(createdOk && listOk && statusOk && deleteOk && healthOk);

  sleep(0.15 + Math.random() * 0.2);
}

export function securityAndContracts(data) {
  const playerAKey = LOAD_API_KEYS[0];
  const playerBKey = LOAD_API_KEYS.length > 1 ? LOAD_API_KEYS[1] : LOAD_API_KEYS[0];

  // 1. Missing API key -> 401 application/problem+json
  const noAuthRes = http.get(`${BASE_URL}/api/subscriptions`, {
    tags: { name: 'SEC missing_key' },
    responseCallback: http.expectedStatuses(401),
  });
  const c1 = check(noAuthRes, {
    'SEC no key -> 401': (r) => r.status === 401,
  });

  // 2. Invalid API key -> 401 (exercises negative cache)
  const badKeyRes = http.get(`${BASE_URL}/api/subscriptions`, {
    headers: { 'X-API-Key': 'invalid-k6-key-000000' },
    tags: { name: 'SEC invalid_key' },
    responseCallback: http.expectedStatuses(401),
  });
  const c2 = check(badKeyRes, {
    'SEC invalid key -> 401': (r) => r.status === 401,
  });

  // 3. Player key on /admin/** -> 401 or 403
  const adminForbiddenRes = http.get(`${BASE_URL}/admin/dlq?limit=5`, {
    headers: { 'X-API-Key': playerAKey },
    tags: { name: 'SEC admin_forbidden' },
    responseCallback: http.expectedStatuses(401, 403),
  });
  const c3 = check(adminForbiddenRes, {
    'SEC player on /admin/dlq -> 401/403': (r) => r.status === 401 || r.status === 403,
  });

  // 4. Invalid subscription payload -> 400
  const invalidSubRes = http.post(
    `${BASE_URL}/api/subscriptions`,
    JSON.stringify({
      type: 'PRICE_ABOVE',
      ticker: data.ticker,
      oneShot: true,
    }),
    {
      headers: {
        'Content-Type': 'application/json',
        'X-API-Key': playerAKey,
      },
      tags: { name: 'SEC validation_400' },
      responseCallback: http.expectedStatuses(400),
    }
  );
  const c4 = check(invalidSubRes, {
    'SEC PRICE_ABOVE without threshold -> 400': (r) => r.status === 400,
  });

  // 5. IDOR: Player B deletes Player A sentinel subscription -> 404
  let c5 = true;
  if (data.sentinelSubId && LOAD_API_KEYS.length >= 2) {
    const idorRes = http.del(`${BASE_URL}/api/subscriptions/${data.sentinelSubId}`, null, {
      headers: { 'X-API-Key': playerBKey },
      tags: { name: 'SEC idor_404' },
      responseCallback: http.expectedStatuses(404),
    });
    c5 = check(idorRes, {
      'SEC IDOR delete -> 404': (r) => r.status === 404,
    });
  }

  notifSecurityChecksOk.add(c1 && c2 && c3 && c4 && c5);
  sleep(1.0);
}

function placeMarketOrder(ticker, side, quantity, tagSuffix) {
  const tp = newTraceparent();
  const url = `${EXCHANGE_URL}/api/orders`;
  const body = JSON.stringify({
    ticker,
    side,
    type: 'MARKET',
    quantity,
  });
  const params = {
    headers: userAuthHeaders({
      'Idempotency-Key': `k6-${RUN_TAG}-${tagSuffix}-${uuidv4()}`,
      traceparent: tp.header,
    }),
    tags: { name: `E2E POST /api/orders ${side}` },
    responseCallback: http.expectedStatuses(201, 429),
  };

  let res = http.post(url, body, params);
  if (res.status === 429) {
    const retryAfter = parseInt(res.headers['Retry-After'] || '1', 10);
    sleep(isNaN(retryAfter) ? 1 : Math.max(1, retryAfter));
    res = http.post(url, body, params);
  }
  return { res, traceId: tp.traceId };
}

function ensureSubscription(payload) {
  const res = http.post(`${BASE_URL}/api/subscriptions`, JSON.stringify(payload), {
    headers: userAuthHeaders(),
    tags: { name: `E2E ensure ${payload.type}` },
    responseCallback: http.expectedStatuses(201, 409),
  });
  return res.status === 201 || res.status === 409;
}

export function telegramLivePipeline(data) {
  const ticker = data.ticker;
  const traces = [];

  // 1. Verify linked Telegram
  const tgStatusRes = http.get(`${BASE_URL}/api/telegram/status`, {
    headers: userAuthHeaders(),
    tags: { name: 'E2E telegram status' },
  });
  const linked = tgStatusRes.status === 200 && tgStatusRes.json('linked') === true;
  check(tgStatusRes, {
    'E2E Telegram is linked': () => linked,
  });
  if (!linked) {
    console.error('[k6 E2E] User account is NOT linked to Telegram. Skipping live notifications.');
    return;
  }

  // 2. Ensure MY_TRADES, NEWS, DAILY_DIGEST
  ensureSubscription({ type: 'MY_TRADES', ticker });
  ensureSubscription({ type: 'NEWS' });
  ensureSubscription({ type: 'DAILY_DIGEST' });

  // 3. Read orderbook and create PRICE_BELOW + PRICE_ABOVE around spread
  const obRes = http.get(`${EXCHANGE_URL}/api/orderbook/${ticker}?depth=5`, {
    tags: { name: 'E2E get orderbook' },
  });
  if (obRes.status === 200) {
    const ob = obRes.json();
    if (Array.isArray(ob.bids) && ob.bids.length > 0 && Array.isArray(ob.asks) && ob.asks.length > 0) {
      const bestBid = Number(ob.bids[0].priceMinor);
      const bestAsk = Number(ob.asks[0].priceMinor);
      if (bestAsk > bestBid) {
        ensureSubscription({ type: 'PRICE_BELOW', ticker, thresholdMinor: bestBid, oneShot: true });
        ensureSubscription({ type: 'PRICE_ABOVE', ticker, thresholdMinor: bestAsk, oneShot: true });
      }
    }
  }

  // 4. Trigger MY_TRADE + PRICE_BELOW + PRICE_ABOVE via balanced BUY/SELL pairs
  const sequence = ['BUY', 'SELL', 'BUY', 'SELL'];
  for (let i = 0; i < sequence.length; i++) {
    const orderResult = placeMarketOrder(ticker, sequence[i], 1, `e2e-${i}`);
    if (orderResult.res.status === 201) {
      notifTgTriggered.add(1);
      traces.push(`${sequence[i]}:${orderResult.traceId}`);
    }
    sleep(0.5);
  }

  // 5. Trigger NEWS via hype-news
  if (ADMIN_TOKEN) {
    const newsTp = newTraceparent();
    const newsRes = http.post(
      `${HYPE_NEWS_URL}/admin/news`,
      JSON.stringify({
        externalMemeId: null,
        type: 'TRENDING',
        headline: `[k6 LIVE ${RUN_TAG}] Notification pipeline check`,
        description: 'Triggered by k6 live load suite',
      }),
      {
        headers: {
          'Content-Type': 'application/json',
          'X-Admin-Token': ADMIN_TOKEN,
          traceparent: newsTp.header,
        },
        tags: { name: 'E2E trigger news' },
      }
    );
    if (newsRes.status === 200) {
      notifTgTriggered.add(1);
      traces.push(`NEWS:${newsTp.traceId}`);
    }

    // 6. Trigger DAILY_DIGEST via /admin/digest/run
    const digestTp = newTraceparent();
    const digestRes = http.post(`${BASE_URL}/admin/digest/run`, null, {
      headers: {
        'X-Admin-Token': ADMIN_TOKEN,
        traceparent: digestTp.header,
      },
      tags: { name: 'E2E trigger digest' },
    });
    if (digestRes.status === 200) {
      notifTgTriggered.add(1);
      traces.push(`DIGEST:${digestTp.traceId}`);
    }
  }

  // 7. Controlled burst to visibly exercise Bucket4j rate limiter in Grafana & Telegram
  if (BURST_COUNT > 0 && ADMIN_TOKEN) {
    const digestN = Math.ceil(BURST_COUNT / 2);
    const newsN = Math.floor(BURST_COUNT / 2);
    for (let i = 0; i < digestN; i++) {
      const r = http.post(`${BASE_URL}/admin/digest/run`, null, {
        headers: { 'X-Admin-Token': ADMIN_TOKEN },
        tags: { name: 'E2E burst digest' },
      });
      if (r.status === 200) notifTgTriggered.add(1);
    }
    for (let i = 0; i < newsN; i++) {
      const r = http.post(
        `${HYPE_NEWS_URL}/admin/news`,
        JSON.stringify({
          externalMemeId: null,
          type: 'MENTIONED',
          headline: `[k6 BURST ${RUN_TAG} #${i + 1}] Bucket4j rate-limit test`,
          description: 'Controlled burst from k6',
        }),
        {
          headers: {
            'Content-Type': 'application/json',
            'X-Admin-Token': ADMIN_TOKEN,
          },
          tags: { name: 'E2E burst news' },
        }
      );
      if (r.status === 200) notifTgTriggered.add(1);
    }
  }

  console.log(`[k6 E2E] Trace IDs for Grafana Tempo: ${traces.join(' | ')}`);
  console.log('[K6_E2E_TRACES] ' + JSON.stringify(traces));
}

export function metricsLivePoller(data) {
  const current = snapshotPrometheus();
  if (current && data.baseline) {
    svcKafkaConsumedDelta.add(Math.max(0, current.kafkaConsumed - data.baseline.kafkaConsumed));
    svcRabbitPublishedDelta.add(Math.max(0, current.rabbitPublished - data.baseline.rabbitPublished));
    svcTgDeliveredDelta.add(Math.max(0, current.tgDelivered - data.baseline.tgDelivered));
    svcRateLimitedDelta.add(Math.max(0, current.rateLimited - data.baseline.rateLimited));
    svcDedupSkippedDelta.add(Math.max(0, current.dedupSkipped - data.baseline.dedupSkipped));
    svcRetryDelta.add(Math.max(0, current.retry - data.baseline.retry));
    svcDlqSize.add(current.dlqSize);
    svcKafkaDltDelta.add(Math.max(0, current.kafkaDlt - data.baseline.kafkaDlt));
    svcCbOpen.add(current.cbOpen);
  }
  sleep(2.0);
}

export function teardown(data) {
  if (data && data.sentinelSubId && LOAD_API_KEYS.length > 0) {
    http.del(`${BASE_URL}/api/subscriptions/${data.sentinelSubId}`, null, {
      headers: { 'X-API-Key': LOAD_API_KEYS[0] },
      tags: { name: 'teardown_sentinel_sub' },
      responseCallback: http.expectedStatuses(204, 404),
    });
  }
}

export function handleSummary(data) {
  const m = data.metrics || {};
  const reqs = m.http_reqs ? m.http_reqs.values : { count: 0, rate: 0 };
  const dur = m['http_req_duration{scenario:api_subscriptions_crud}']
    ? m['http_req_duration{scenario:api_subscriptions_crud}'].values
    : m.http_req_duration
    ? m.http_req_duration.values
    : {};
  const failed = m['http_req_failed{scenario:api_subscriptions_crud}']
    ? m['http_req_failed{scenario:api_subscriptions_crud}'].values.rate
    : m.http_req_failed
    ? m.http_req_failed.values.rate
    : 0;
  const secRate = m.notif_security_checks_ok ? m.notif_security_checks_ok.values.rate : 1;
  const tgTrig = m.notif_tg_triggered ? m.notif_tg_triggered.values.count : 0;

  const gaugeVal = (name) => (m[name] && m[name].values ? m[name].values.value : 0);

  const lines = [
    '',
    '================ k6 Notification Load Summary ================',
    `Profile: ${PROFILE} | Total HTTP Reqs: ${reqs.count} (${(reqs.rate || 0).toFixed(1)} req/s)`,
    `API CRUD Latency: p95=${(dur['p(95)'] || 0).toFixed(1)}ms | p99=${(dur['p(99)'] || 0).toFixed(1)}ms | avg=${(dur.avg || 0).toFixed(1)}ms`,
    `API Error Rate: ${(failed * 100).toFixed(3)}% | Security Checks OK: ${(secRate * 100).toFixed(1)}%`,
    `Telegram Pipeline Triggered: ${tgTrig}`,
    `Service Deltas -> Kafka: +${gaugeVal('svc_kafka_consumed_delta')} | Rabbit: +${gaugeVal('svc_rabbit_published_delta')} | Sent: +${gaugeVal('svc_tg_delivered_delta')} | RateLimited: +${gaugeVal('svc_rate_limited_delta')} | Dedup: +${gaugeVal('svc_dedup_skipped_delta')} | Retry: +${gaugeVal('svc_retry_delta')}`,
    `Health -> DLQ Size: ${gaugeVal('svc_dlq_size')} | Kafka DLT Delta: +${gaugeVal('svc_kafka_dlt_delta')} | CB Open: ${gaugeVal('svc_cb_open')}`,
    '============================================================',
    '',
  ];

  const out = { stdout: lines.join('\n') };
  if (REPORT_JSON_PATH) {
    out[REPORT_JSON_PATH] = JSON.stringify(data, null, 2);
  }
  return out;
}
