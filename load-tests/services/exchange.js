// exchange-service mixed workload test.
//
// Covers public reads, authenticated reads, order placement/cancellation,
// internal reconcile endpoint and player-key authentication. Admin endpoints
// are exercised during setup (player provisioning, instrument provisioning).
//
// Run:
//   k6 run -e RATE=30 -e DURATION=1m load-tests/services/exchange.js
//
// Important: anonymous callers share the exchange's per-IP limit (10 rps by
// default), so every load request here uses a player API key from the pool.
import { Counter } from 'k6/metrics';
import { cfg, envInt, envList, arrivalScenario, serviceThresholds } from '../lib/config.js';
import { ensureTickers, createApiKeyPool, logFailure } from '../lib/common.js';
import { executeExchangeStep, createExchangeContext } from '../lib/exchange-workload.js';

const rate = envInt('RATE', 30);
const workload = (__ENV.WORKLOAD || 'mixed').toLowerCase() === 'read' ? 'read' : 'mixed';
const http429 = new Counter('http_429_total');

export const options = {
  scenarios: {
    exchange_mixed: arrivalScenario('exchangeMixed', rate),
  },
  setupTimeout: '180s',
  thresholds: serviceThresholds({
    'checks{scenario:exchange_mixed}': ['rate>0.99'],
    http_429_total: ['count==0'],
  }),
};

export function setup() {
  const tickers = ensureTickers(3);
  const provided = envList('API_KEYS', []);
  let keys;
  if (provided.length > 0) {
    keys = provided;
  } else if (cfg.playerApiKey) {
    keys = [cfg.playerApiKey];
  } else {
    keys = createApiKeyPool(envInt('PLAYER_POOL_SIZE', 5), 'BOT', 'k6-exchange');
  }
  if (!keys.length) {
    throw new Error('No exchange API keys available; enable PROVISION or pass API_KEYS');
  }
  return { tickers: tickers, keys: keys };
}

export default function exchangeMixed(data) {
  const ctx = createExchangeContext(data, __VU, __ITER);
  const statuses = executeExchangeStep(ctx, workload);
  statuses.forEach((status) => {
    if (status === 429) {
      http429.add(1);
    } else if (status === undefined || status === 0) {
      logFailure('exchange', { status: String(status), body: '', url: '' });
    }
  });
}
