// market-maker maximum HTTP RPS test (ramp / fixed target).
//
// Scope note: market-maker has NO business HTTP API. Its only inbound HTTP
// surface is Spring Boot actuator (health/info/prometheus). This test measures
// the maximum actuator RPS the process can serve under the configured JVM/Tomcat
// and, via setup/teardown Prometheus snapshots, reports how many quoting orders
// and cycles the background market-maker completed during the run.
//
// The background quoting loop has its own configured ceiling:
//   MM_MAX_REQUESTS_PER_SECOND (default 40, enforced by RequestPacer against
//   exchange's 50 rps MARKET_MAKER allowance) and MM_REFRESH_MS (default 5000).
// To test quoting throughput itself, change those container env vars and
// inspect mm_orders_placed_total / mm_cycle_finished_total deltas.
//
// Run sweep:
//   k6 run load-tests/scenarios/market-maker-rps.js
//   k6 run -e RPS_STAGES=200,500,1000,2000 -e ENDPOINT=health load-tests/scenarios/market-maker-rps.js
//
// Run fixed target with SLO thresholds:
//   k6 run -e RPS=800 -e DURATION=1m -e ENDPOINT=mixed load-tests/scenarios/market-maker-rps.js
import http from 'k6/http';
import { check } from 'k6';
import { cfg, envInt, profileDuration } from '../lib/config.js';
import { parseRampTargets } from '../lib/common.js';
import { parseMarketMakerMetrics } from '../lib/prometheus.js';

const singleTarget = envInt('RPS', 0);
const singleMode = singleTarget > 0;
const targets = parseRampTargets('RPS_STAGES', [100, 300, 600, 1000, 1500]);
const maxTarget = singleMode ? singleTarget : Math.max.apply(null, targets);
const rampDuration = __ENV.RAMP_DURATION || '15s';
const holdDuration = __ENV.HOLD_DURATION || '20s';
const endpointMode = (__ENV.ENDPOINT || 'mixed').toLowerCase();
const preAllocatedVUs = envInt('PRE_ALLOCATED_VUS', Math.max(20, Math.ceil(maxTarget / 20)));
const maxVUs = envInt('MAX_VUS', Math.max(200, Math.ceil(maxTarget / 2)));
const p95Limit = envInt('SLO_P95_MS', 500);
const errorRate = envInt('SLO_ERROR_RATE_PCT', 1) / 100;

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
    dropped_iterations: ['count==0'],
  };
}

const scenario = singleMode
  ? {
      executor: 'constant-arrival-rate',
      exec: 'marketMakerRps',
      rate: singleTarget,
      timeUnit: '1s',
      duration: profileDuration(),
      preAllocatedVUs: preAllocatedVUs,
      maxVUs: maxVUs,
      gracefulStop: '20s',
    }
  : {
      executor: 'ramping-arrival-rate',
      exec: 'marketMakerRps',
      startRate: 0,
      timeUnit: '1s',
      stages: buildStages(),
      preAllocatedVUs: preAllocatedVUs,
      maxVUs: maxVUs,
      gracefulStop: '20s',
    };

export const options = {
  scenarios: { market_maker_rps: scenario },
  setupTimeout: '60s',
  thresholds: singleMode ? fixedThresholds() : {},
};

function fetchPrometheus() {
  return http.get(cfg.marketMakerUrl + '/actuator/prometheus', {
    tags: { phase: 'setup_or_teardown' },
  });
}

export function setup() {
  const health = http.get(cfg.marketMakerUrl + '/actuator/health', {
    tags: { phase: 'setup', setup: 'health' },
  });
  if (health.status !== 200) {
    throw new Error(
      'market-maker /actuator/health failed: HTTP ' + health.status + ' body=' + String(health.body).slice(0, 200)
    );
  }
  const prom = fetchPrometheus();
  const metrics = prom.status === 200 ? parseMarketMakerMetrics(prom.body) : {};
  if (singleMode) {
    console.log(
      'market-maker-rps: fixed target ' + singleTarget + ' rps, endpoint=' + endpointMode +
        ', duration=' + profileDuration()
    );
  } else {
    console.log(
      'market-maker-rps: sweep stages=' + JSON.stringify(buildStages()) + ', endpoint=' + endpointMode
    );
  }
  return { metricsBefore: metrics, startedAt: Date.now() };
}

export function marketMakerRps(data) {
  const choosePrometheus =
    endpointMode === 'prometheus' || (endpointMode === 'mixed' && Math.random() < 0.5);
  const path = choosePrometheus ? '/actuator/prometheus' : '/actuator/health';
  const operation = choosePrometheus ? 'prometheus' : 'health';
  const res = http.get(cfg.marketMakerUrl + path, { tags: { operation: operation } });
  check(res, {
    ['market-maker ' + operation + ' status 200']: (r) => r.status === 200,
  });
}

export function teardown(data) {
  const prom = fetchPrometheus();
  if (prom.status !== 200) {
    console.log('market-maker teardown: could not fetch /actuator/prometheus (HTTP ' + prom.status + ')');
    return;
  }
  const after = parseMarketMakerMetrics(prom.body);
  const before = data.metricsBefore || {};
  const seconds = Math.max(1, (Date.now() - data.startedAt) / 1000);
  const delta = (key) => Math.max(0, Number(after[key] || 0) - Number(before[key] || 0));
  const orders = delta('ordersPlaced');
  const cycles = delta('cyclesFinished');
  const failures = delta('quoteFailures');
  console.log(
    'market-maker background activity during test (' + seconds.toFixed(1) + 's): ' +
      'orders_delta=' + orders + ' orders_per_sec=' + (orders / seconds).toFixed(3) +
      ' cycles_delta=' + cycles + ' cycles_per_sec=' + (cycles / seconds).toFixed(3) +
      ' quote_failures_delta=' + failures
  );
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
    '=== market-maker max actuator RPS summary ===',
    'mode=' + (singleMode ? 'fixed RPS=' + singleTarget : 'sweep maxTarget=' + maxTarget) +
      ' endpoint=' + endpointMode,
    'requests=' + metricValue(data, 'http_reqs', 'count') +
      ' actualRps=' + metricValue(data, 'http_reqs', 'rate'),
    'p95_ms=' + metricValue(data, 'http_req_duration', 'p(95)') +
      ' p99_ms=' + metricValue(data, 'http_req_duration', 'p(99)'),
    'http_req_failed_rate=' + metricValue(data, 'http_req_failed', 'rate') +
      ' checks_rate=' + metricValue(data, 'checks', 'rate') +
      ' dropped_iterations=' + metricValue(data, 'dropped_iterations', 'count'),
    singleMode
      ? 'SLO: p95<' + p95Limit + 'ms, errorRate<' + (errorRate * 100) + '%'
      : 'Sweep mode does not fail thresholds; rerun with -e RPS=<target> to confirm the limit.',
    'Reminder: quoting is background work bounded by MM_MAX_REQUESTS_PER_SECOND/MM_REFRESH_MS.',
    '',
  ];
  const output = { stdout: lines.join('\n') };
  if (__ENV.SUMMARY_JSON) {
    output[__ENV.SUMMARY_JSON] = JSON.stringify(data, null, 2);
  }
  return output;
}
