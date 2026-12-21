// Shared environment configuration for all k6 load tests.
// Every value can be overridden with an environment variable:
//   k6 run -e EXCHANGE_URL=http://localhost:8081 -e ADMIN_TOKEN=... load-tests/services/exchange.js

export function stripSlash(url) {
  return String(url || '').replace(/\/+$/, '');
}

export function envInt(name, fallback) {
  const raw = __ENV[name];
  if (raw === undefined || raw === '') {
    return fallback;
  }
  const value = parseInt(raw, 10);
  return isNaN(value) ? fallback : value;
}

export function envBool(name, fallback) {
  const raw = __ENV[name];
  if (raw === undefined || raw === '') {
    return fallback;
  }
  const value = String(raw).toLowerCase();
  if (value === '1' || value === 'true' || value === 'yes' || value === 'on') {
    return true;
  }
  if (value === '0' || value === 'false' || value === 'no' || value === 'off') {
    return false;
  }
  return fallback;
}

export function envList(name, fallback) {
  const raw = __ENV[name];
  if (!raw) {
    return fallback;
  }
  return String(raw)
    .split(',')
    .map((item) => item.trim())
    .filter((item) => item.length > 0);
}

export function envIntList(name, fallback) {
  return envList(name, fallback.map(String))
    .map((item) => Number(item))
    .filter((item) => !isNaN(item) && item > 0);
}

// Defaults match deploy/.env.example so tests work out of the box against
// `docker compose` started with the example .env. Override for any other stand.
export const cfg = {
  exchangeUrl: stripSlash(__ENV.EXCHANGE_URL || 'http://localhost:8081'),
  marketDataUrl: stripSlash(__ENV.MARKET_DATA_URL || 'http://localhost:8083'),
  notificationUrl: stripSlash(__ENV.NOTIFICATION_URL || 'http://localhost:8084'),
  memeUrl: stripSlash(__ENV.MEME_SERVICE_URL || 'http://localhost:8080'),
  crowdUrl: stripSlash(__ENV.CROWD_URL || 'http://localhost:8090'),
  hypeNewsUrl: stripSlash(__ENV.HYPE_NEWS_URL || 'http://localhost:8092'),
  memeSourceUrl: stripSlash(__ENV.MEME_SOURCE_URL || 'http://localhost:8082'),
  graphqlUrl: __ENV.GRAPHQL_URL || 'http://localhost:8085/graphql',
  marketMakerUrl: stripSlash(__ENV.MARKET_MAKER_URL || 'http://localhost:8093'),
  webUiUrl: stripSlash(__ENV.WEB_UI_URL || 'http://localhost:5173'),

  adminToken: __ENV.ADMIN_TOKEN || 'local-dev-admin-token-change-me-00000000',
  internalToken: __ENV.INTERNAL_TOKEN || 'local-dev-internal-token-change-me-00000000',
  mmApiKey: __ENV.MM_API_KEY || 'local-dev-mm-api-key-change-me-00000000',
  playerApiKey: __ENV.PLAYER_API_KEY || '',

  // Setup may create test instruments/memes/players when the stand is empty.
  // Set PROVISION=0 to disable any setup-side mutations.
  provision: envBool('PROVISION', true),
  testTickerPrefix: (__ENV.TEST_TICKER_PREFIX || 'LT').toUpperCase(),
};

export function profileDuration() {
  return __ENV.DURATION || '30s';
}

// Default thresholds for service-level tests. Individual scripts add stricter
// checks where appropriate.
export function serviceThresholds(extra) {
  return Object.assign(
    {
      http_req_failed: ['rate<0.01'],
      checks: ['rate>0.99'],
      http_req_duration: ['p(95)<1000', 'p(99)<2000'],
    },
    extra || {}
  );
}

// A constant-arrival-rate scenario driven by RATE (iterations/second) and
// DURATION. Keeps a fixed request rate regardless of response time.
export function arrivalScenario(exec, rate, extra) {
  const preAllocated = envInt('PRE_ALLOCATED_VUS', Math.max(5, Math.ceil(rate / 2)));
  const maxVUs = envInt('MAX_VUS', Math.max(50, preAllocated * 4));
  return Object.assign(
    {
      executor: 'constant-arrival-rate',
      exec: exec,
      rate: rate,
      timeUnit: '1s',
      duration: profileDuration(),
      preAllocatedVUs: preAllocated,
      maxVUs: maxVUs,
      gracefulStop: '10s',
    },
    extra || {}
  );
}

export function parseDurationSeconds(value) {
  const raw = String(value || '30s').trim();
  if (/^\d+$/.test(raw)) {
    return parseInt(raw, 10);
  }
  if (raw.endsWith('ms')) {
    return Math.ceil(parseInt(raw, 10) / 1000);
  }
  if (raw.endsWith('s')) {
    return parseInt(raw, 10);
  }
  if (raw.endsWith('m')) {
    return parseInt(raw, 10) * 60;
  }
  if (raw.endsWith('h')) {
    return parseInt(raw, 10) * 3600;
  }
  return 30;
}

export function secondsToDuration(totalSeconds) {
  return Math.max(0, Math.ceil(totalSeconds)) + 's';
}

// Build stages for a ramping-arrival-rate executor from a list of target RPS
// values. Each target gets a short linear ramp and then a hold of holdDuration.
export function rampStages(targets, rampDuration, holdDuration) {
  const stages = [];
  let previous = 0;
  targets.forEach((target) => {
    stages.push({ target: target, duration: rampDuration || '10s' });
    stages.push({ target: target, duration: holdDuration || '30s' });
    previous = target;
  });
  return { stages: stages, totalSeconds: targets.length * (parseDurationSeconds(rampDuration || '10s') + parseDurationSeconds(holdDuration || '30s')) };
}

export function maxOf(values, fallback) {
  return values.length ? Math.max.apply(null, values) : fallback;
}
