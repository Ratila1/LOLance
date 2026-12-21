// crowd-simulator API workload test.
//
// Public actuator health/prometheus plus admin state/config/viral trigger.
// POST /admin/viral/{ticker} may return 404 when the simulator catalog has not
// consumed the ticker from Kafka yet; 202 and 404 are both accepted. Config
// writes are disabled by default (CROWD_CONFIG_WRITE=true enables them).
//
// Run:
//   k6 run -e RATE=20 -e DURATION=1m load-tests/services/crowd-simulator.js
import http from 'k6/http';
import { check } from 'k6';
import { cfg, envBool, envInt, arrivalScenario, serviceThresholds } from '../lib/config.js';
import {
  adminHeaders,
  ensureMemes,
  extractMemeTickers,
  jsonHeaders,
  pickWeighted,
} from '../lib/common.js';

const rate = envInt('RATE', 20);

export const options = {
  scenarios: {
    crowd_simulator_api: arrivalScenario('crowdSimulatorApi', rate),
  },
  setupTimeout: '120s',
  thresholds: serviceThresholds({
    'checks{scenario:crowd_simulator_api}': ['rate>0.99'],
  }),
};

export function setup() {
  const health = http.get(cfg.crowdUrl + '/actuator/health', {
    tags: { phase: 'setup', setup: 'health' },
  });
  if (health.status !== 200) {
    throw new Error(
      'crowd-simulator /actuator/health failed: HTTP ' + health.status +
        ' body=' + String(health.body).slice(0, 200)
    );
  }
  let ticker = __ENV.TICKER;
  if (!ticker) {
    const { memes } = ensureMemes(1);
    ticker = extractMemeTickers(memes)[0] || 'LT01';
  }
  return {
    ticker: ticker,
    configWrite: envBool('CROWD_CONFIG_WRITE', false),
  };
}

export default function crowdSimulatorApi(data) {
  const op = pickWeighted([
    { weight: 30, name: 'health' },
    { weight: 25, name: 'prometheus' },
    data.configWrite
      ? { weight: 20, name: 'admin_state' }
      : { weight: 25, name: 'admin_state' },
    { weight: 10, name: 'admin_viral' },
    data.configWrite
      ? { weight: 15, name: 'admin_config' }
      : { weight: 10, name: 'admin_state_extra' },
  ]);

  if (op.name === 'health') {
    const res = http.get(cfg.crowdUrl + '/actuator/health', { tags: { operation: op.name } });
    check(res, { 'crowd-simulator health 200': (r) => r.status === 200 });
    return;
  }
  if (op.name === 'prometheus') {
    const res = http.get(cfg.crowdUrl + '/actuator/prometheus', { tags: { operation: op.name } });
    check(res, { 'crowd-simulator prometheus 200': (r) => r.status === 200 });
    return;
  }
  if (op.name === 'admin_state' || op.name === 'admin_state_extra') {
    const res = http.get(cfg.crowdUrl + '/admin/state', {
      headers: adminHeaders(),
      tags: { operation: op.name },
    });
    check(res, { 'crowd-simulator admin state 200': (r) => r.status === 200 });
    return;
  }
  if (op.name === 'admin_viral') {
    const url =
      cfg.crowdUrl +
      '/admin/viral/' +
      encodeURIComponent(data.ticker) +
      '?multiplier=30&durationSec=60';
    const res = http.post(url, null, {
      headers: adminHeaders(),
      tags: { operation: op.name },
      responseCallback: http.expectedStatuses(202, 404),
    });
    check(res, {
      'crowd-simulator viral 202 or 404': (r) => r.status === 202 || r.status === 404,
    });
    return;
  }
  // admin_config
  const res = http.post(
    cfg.crowdUrl + '/admin/config',
    JSON.stringify({ baseRate: 50, viralProbabilityPerMin: 0.1 }),
    { headers: adminHeaders(), tags: { operation: op.name } }
  );
  check(res, { 'crowd-simulator admin config 200': (r) => r.status === 200 });
}
