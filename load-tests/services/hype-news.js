// hype-news API workload test.
//
// Exercises the public cursor-paginated GET /news feed, admin news publishing
// and, optionally, the artificial latency config endpoint. Each VU keeps its
// own last cursor so cursor reads page forward and reset when exhausted.
//
// Run:
//   k6 run -e RATE=20 -e DURATION=1m load-tests/services/hype-news.js
// Include latency config writes:
//   k6 run -e RATE=20 -e HYPE_CONFIG_WRITE=true -e HYPE_LATENCY_MS=0 load-tests/services/hype-news.js
import http from 'k6/http';
import { check } from 'k6';
import { cfg, envBool, envInt, arrivalScenario, serviceThresholds } from '../lib/config.js';
import { adminHeaders, jsonHeaders, parseJson, pickWeighted, uniqueSuffix } from '../lib/common.js';

const rate = envInt('RATE', 20);

export const options = {
  scenarios: {
    hype_news_api: arrivalScenario('hypeNewsApi', rate),
  },
  setupTimeout: '60s',
  thresholds: serviceThresholds({
    'checks{scenario:hype_news_api}': ['rate>0.99'],
  }),
};

export function setup() {
  const health = http.get(cfg.hypeNewsUrl + '/actuator/health', {
    tags: { phase: 'setup', setup: 'health' },
  });
  if (health.status !== 200) {
    throw new Error(
      'hype-news /actuator/health failed: HTTP ' + health.status +
        ' body=' + String(health.body).slice(0, 200)
    );
  }
  const feed = http.get(cfg.hypeNewsUrl + '/news?limit=20', {
    tags: { phase: 'setup', setup: 'feed' },
  });
  if (feed.status !== 200) {
    throw new Error(
      'hype-news GET /news failed: HTTP ' + feed.status + ' body=' + String(feed.body).slice(0, 200)
    );
  }
  return {
    configWrite: envBool('HYPE_CONFIG_WRITE', false),
    latencyMs: envInt('HYPE_LATENCY_MS', 0),
  };
}

// One cursor per VU runtime (k6 isolates module scope per VU).
let lastCursor = null;

export default function hypeNewsApi(data) {
  const types = ['TRENDING', 'MENTIONED', 'BANNED'];
  const writeOps = [
    { weight: 50, name: 'feed_first' },
    { weight: 15, name: 'feed_cursor' },
    { weight: 10, name: 'feed_limit_50' },
    { weight: 15, name: 'admin_create_news' },
    { weight: 10, name: 'health' },
  ];
  if (data.configWrite) {
    writeOps[3].weight = 10;
    writeOps.push({ weight: 5, name: 'admin_config' });
  }
  const op = pickWeighted(writeOps);

  if (op.name === 'health') {
    const res = http.get(cfg.hypeNewsUrl + '/actuator/health', { tags: { operation: op.name } });
    check(res, { 'hype-news health 200': (r) => r.status === 200 });
    return;
  }
  if (op.name === 'admin_config') {
    const res = http.post(
      cfg.hypeNewsUrl + '/admin/config',
      JSON.stringify({ latencyMs: data.latencyMs }),
      { headers: adminHeaders(), tags: { operation: op.name } }
    );
    check(res, { 'hype-news admin config 200': (r) => r.status === 200 });
    return;
  }
  if (op.name === 'admin_create_news') {
    const type = types[Math.floor(Math.random() * types.length)];
    const suffix = uniqueSuffix();
    const payload = {
      externalMemeId: 'k6-' + suffix,
      type: type,
      description: 'k6 load test news ' + suffix,
      headline: 'k6 headline ' + suffix,
    };
    const res = http.post(cfg.hypeNewsUrl + '/admin/news', JSON.stringify(payload), {
      headers: adminHeaders(),
      tags: { operation: op.name },
    });
    check(res, { 'hype-news admin create news 200': (r) => r.status === 200 });
    return;
  }

  let url = cfg.hypeNewsUrl + '/news?limit=20';
  if (op.name === 'feed_limit_50') {
    url = cfg.hypeNewsUrl + '/news?limit=50';
  } else if (op.name === 'feed_cursor' && lastCursor) {
    url = cfg.hypeNewsUrl + '/news?limit=20&after=' + encodeURIComponent(lastCursor);
  }
  const res = http.get(url, {
    headers: { Accept: 'application/json' },
    tags: { operation: op.name },
  });
  check(res, { ['hype-news ' + op.name + ' 200']: (r) => r.status === 200 });
  if (res.status === 200) {
    const body = parseJson(res);
    if (body && body.nextCursor) {
      lastCursor = body.nextCursor;
    } else {
      lastCursor = null;
    }
  }
}
