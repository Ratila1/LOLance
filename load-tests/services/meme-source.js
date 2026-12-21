// meme-source HTTP workload test.
//
// Covers GET /health and GET /status. POST /sync triggers external Telegram /
// Reddit network sync (up to the source timeout), so it is disabled by default:
// set -e SYNC_PCT=5 to mix a small percentage of sync triggers in, or run
// -e RATE=1 -e SYNC_PCT=100 for a manual sync smoke test.
//
// Run:
//   k6 run -e RATE=50 -e DURATION=1m load-tests/services/meme-source.js
import http from 'k6/http';
import { check } from 'k6';
import { cfg, envInt, arrivalScenario, serviceThresholds } from '../lib/config.js';

const rate = envInt('RATE', 50);
const syncPct = Math.min(100, Math.max(0, envInt('SYNC_PCT', 0)));
const syncTimeout = __ENV.SYNC_TIMEOUT || '20s';

export const options = {
  scenarios: {
    meme_source_http: arrivalScenario('memeSourceHttp', rate),
  },
  setupTimeout: '60s',
  thresholds: serviceThresholds(),
};

export function setup() {
  ['/health', '/status'].forEach((path) => {
    const res = http.get(cfg.memeSourceUrl + path, {
      tags: { phase: 'setup', setup: path },
    });
    if (res.status !== 200) {
      throw new Error(
        'meme-source GET ' + path + ' failed: HTTP ' + res.status +
          ' body=' + String(res.body).slice(0, 200)
      );
    }
  });
  return {
    syncTimeout: syncTimeout,
  };
}

export default function memeSourceHttp(data) {
  if (syncPct > 0 && Math.random() * 100 < syncPct) {
    const source = Math.random() < 0.5 ? 'telegram' : 'reddit';
    const res = http.post(
      cfg.memeSourceUrl + '/sync?source=' + source,
      null,
      {
        headers: { Accept: 'application/json' },
        timeout: data.syncTimeout,
        tags: { operation: 'sync_' + source },
      }
    );
    check(res, { 'meme-source sync 200': (r) => r.status === 200 });
    return;
  }

  const path = Math.random() < 0.55 ? '/health' : '/status';
  const operation = path === '/health' ? 'health' : 'status';
  const res = http.get(cfg.memeSourceUrl + path, {
    headers: { Accept: 'application/json' },
    tags: { operation: operation },
  });
  check(res, { ['meme-source ' + operation + ' 200']: (r) => r.status === 200 });
}
