// exchange-service maximum RPS test.
//
// Two modes:
// 1) Sweep (default): ramping-arrival-rate through RPS_STAGES so you can see
//    where latency, errors or dropped iterations start to climb.
//      k6 run load-tests/scenarios/exchange-rps.js
//      k6 run -e RPS_STAGES=100,250,500,750 -e RAMP_DURATION=15s -e HOLD_DURATION=20s load-tests/scenarios/exchange-rps.js
//
// 2) Fixed target (bisect / pass/fail): constant-arrival-rate at RPS with SLO
//    thresholds. This is the exact way to confirm the maximum sustainable RPS.
//      k6 run -e RPS=400 -e DURATION=1m load-tests/scenarios/exchange-rps.js
//
// The exchange rate-limits each player key (10 rps for non-MARKET_MAKER,
// 50 rps for MARKET_MAKER). The test provisions a pool of BOT players sized
// from the target (PLAYER_POOL_SIZE, or ceil(maxTarget / PER_KEY_RPS), default
// PER_KEY_RPS=6 for headroom). Raise PER_KEY_RPS up to ~8 or provide API_KEYS
// to avoid spending setup time creating players.
import { Counter } from 'k6/metrics';
import { envInt, envList, profileDuration } from '../lib/config.js';
import { ensureTickers, createApiKeyPool, parseRampTargets } from '../lib/common.js';
import { executeExchangeStep, createExchangeContext } from '../lib/exchange-workload.js';

const singleTarget = envInt('RPS', 0);
const singleMode = singleTarget > 0;
const targets = parseRampTargets('RPS_STAGES', [50, 100, 200, 400, 600]);
const maxTarget = singleMode ? singleTarget : Math.max.apply(null, targets);
const rampDuration = __ENV.RAMP_DURATION || '15s';
const holdDuration = __ENV.HOLD_DURATION || '20s';
const workload = (__ENV.WORKLOAD || 'mixed').toLowerCase() === 'read' ? 'read' : 'mixed';
const perKeyRps = Math.max(1, envInt('PER_KEY_RPS', 6));
const autoPool = Math.max(1, Math.ceil(maxTarget / perKeyRps));
const poolSize = envInt('PLAYER_POOL_SIZE', autoPool);
const preAllocatedVUs = envInt('PRE_ALLOCATED_VUS', Math.max(20, Math.ceil(maxTarget / 10)));
const maxVUs = envInt('MAX_VUS', Math.max(200, maxTarget * 2));
const p95Limit = envInt('SLO_P95_MS', 1000);
const errorRate = envInt('SLO_ERROR_RATE_PCT', 1) / 100;
const max429 = envInt('SLO_MAX_429', 0);
const http429 = new Counter('http_429_total');

function buildStages() {
  const stages = [];
  targets.forEach((target) => {
    stages.push({ target: target, duration: rampDuration });
    stages.push({ target: target, duration: holdDuration });
  });
  return stages;
}

function fixedThresholds() {
  return {
    http_req_failed: ['rate<' + errorRate],
    checks: ['rate>0.99'],
    http_req_duration: ['p(95)<' + p95Limit],
    http_429_total: ['count<=' + max429],
    dropped_iterations: ['count==0'],
  };
}

const scenario = singleMode
  ? {
      executor: 'constant-arrival-rate',
      exec: 'exchangeRps',
      rate: singleTarget,
      timeUnit: '1s',
      duration: profileDuration(),
      preAllocatedVUs: preAllocatedVUs,
      maxVUs: maxVUs,
      gracefulStop: '20s',
    }
  : {
      executor: 'ramping-arrival-rate',
      exec: 'exchangeRps',
      startRate: 0,
      timeUnit: '1s',
      stages: buildStages(),
      preAllocatedVUs: preAllocatedVUs,
      maxVUs: maxVUs,
      gracefulStop: '20s',
    };

export const options = {
  scenarios: { exchange_rps: scenario },
  setupTimeout: '300s',
  thresholds: singleMode ? fixedThresholds() : {},
};

export function setup() {
  const tickers = ensureTickers(workload === 'read' ? 5 : 3);
  const provided = envList('API_KEYS', []);
  const keys = provided.length ? provided : createApiKeyPool(poolSize, 'BOT', 'k6-rps');
  if (singleMode) {
    console.log(
      'exchange-rps: fixed target ' + singleTarget + ' rps, pool=' + keys.length +
        ' keys, workload=' + workload + ', duration=' + profileDuration()
    );
  } else {
    console.log(
      'exchange-rps: sweep stages=' + JSON.stringify(buildStages()) +
        ', pool=' + keys.length + ' keys, workload=' + workload
    );
  }
  return { tickers: tickers, keys: keys };
}

export default function exchangeRps(data) {
  const ctx = createExchangeContext(data, __VU, __ITER);
  const statuses = executeExchangeStep(ctx, workload);
  statuses.forEach((status) => {
    if (status === 429) {
      http429.add(1);
    }
  });
}

function metricValue(data, name, key) {
  const metric = data.metrics && data.metrics[name];
  if (!metric || !metric.values) {
    return 'n/a';
  }
  const value = metric.values[key];
  return value === undefined || value === null ? 'n/a' : value;
}

export function handleSummary(data) {
  const lines = [
    '',
    '=== exchange max RPS summary ===',
    'mode=' + (singleMode ? 'fixed RPS=' + singleTarget : 'sweep maxTarget=' + maxTarget) +
      ' workload=' + workload + ' keyPool=' + poolSize,
    'requests=' + metricValue(data, 'http_reqs', 'count') +
      ' actualRps=' + metricValue(data, 'http_reqs', 'rate'),
    'p95_ms=' + metricValue(data, 'http_req_duration', 'p(95)') +
      ' p99_ms=' + metricValue(data, 'http_req_duration', 'p(99)'),
    'http_req_failed_rate=' + metricValue(data, 'http_req_failed', 'rate') +
      ' checks_rate=' + metricValue(data, 'checks', 'rate') +
      ' http429_total=' + metricValue(data, 'http_429_total', 'count') +
      ' dropped_iterations=' + metricValue(data, 'dropped_iterations', 'count'),
    singleMode
      ? 'SLO: p95<' + p95Limit + 'ms, errorRate<' + (errorRate * 100) + '%, 429<=' + max429
      : 'Sweep mode does not fail thresholds; rerun with -e RPS=<target> to confirm the limit.',
    '',
  ];
  const output = { stdout: lines.join('\n') };
  if (__ENV.SUMMARY_JSON) {
    output[__ENV.SUMMARY_JSON] = JSON.stringify(data, null, 2);
  }
  return output;
}
