// market-maker service workload test.
//
// The market-maker exposes only Spring Boot actuator endpoints over HTTP
// (/actuator/health, /actuator/info, /actuator/prometheus). Its quoting loop
// calls exchange and market-data in the background; there is no business HTTP
// API to drive. This test therefore exercises every exposed actuator endpoint
// and checks that Prometheus keeps exposing the mm_* metrics.
//
// Run:
//   k6 run -e RATE=20 -e DURATION=1m load-tests/services/market-maker.js
import http from 'k6/http';
import { check, sleep } from 'k6';
import { cfg, envInt, arrivalScenario, serviceThresholds } from '../lib/config.js';
import { pickWeighted } from '../lib/common.js';

const rate = envInt('RATE', 20);

export const options = {
  scenarios: {
    market_maker_actuator: arrivalScenario('marketMakerActuator', rate),
  },
  setupTimeout: '60s',
  thresholds: serviceThresholds({
    http_req_duration: ['p(95)<500', 'p(99)<1000'],
    checks: ['rate>0.99'],
  }),
};

export function setup() {
  const res = http.get(cfg.marketMakerUrl + '/actuator/health', {
    tags: { phase: 'setup', setup: 'mm_health' },
  });
  if (res.status !== 200) {
    throw new Error(
      'market-maker /actuator/health failed: HTTP ' + res.status + ' body=' + String(res.body).slice(0, 200)
    );
  }
  return { startedAt: Date.now() };
}

function getActuator(path, tag) {
  const res = http.get(cfg.marketMakerUrl + path, { tags: { operation: tag } });
  check(res, {
    ['actuator ' + tag + ' status 200']: (r) => r.status === 200,
  });
  if (tag === 'prometheus' && res.status === 200) {
    check(res, {
      'prometheus exposes mm_orders_placed_total': (r) =>
        typeof r.body === 'string' && r.body.indexOf('mm_orders_placed_total') !== -1,
    });
  }
  return res;
}

export default function marketMakerActuator() {
  const op = pickWeighted([
    { weight: 30, fn: () => getActuator('/actuator/health', 'health') },
    { weight: 12, fn: () => getActuator('/actuator/health/liveness', 'liveness') },
    { weight: 12, fn: () => getActuator('/actuator/health/readiness', 'readiness') },
    { weight: 12, fn: () => getActuator('/actuator/info', 'info') },
    { weight: 34, fn: () => getActuator('/actuator/prometheus', 'prometheus') },
  ]);
  op.fn();
  sleep(0);
}
