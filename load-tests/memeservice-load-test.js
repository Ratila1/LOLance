import http from 'k6/http'
import { check, sleep } from 'k6'
import { Counter } from 'k6/metrics'

/**
 * k6 load test for memeservice.
 *
 * Modes:
 *   MODE=constant (default): fixed SPEC_RPS and UI_RPS for DURATION.
 *   MODE=step: ramping-arrival-rate to find the service ceiling without k6 VU starvation.
 *
 * Examples:
 *   # Find ceiling for buffered reactions (Kafka path) only:
 *   k6 run -e BASE_URL=http://localhost:8080 -e INTERNAL_TOKEN=... -e MODE=step -e UI_RPS=0 load-tests/memeservice-load-test.js
 *
 *   # Find ceiling for direct DB reactions only:
 *   k6 run -e BASE_URL=http://localhost:8080 -e INTERNAL_TOKEN=... -e MODE=step -e SPEC_RPS=0 load-tests/memeservice-load-test.js
 *
 * WARNING: Write scenarios mutate DB counters/snapshots and publish Kafka events.
 */

const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '')
const INTERNAL_TOKEN = __ENV.INTERNAL_TOKEN || ''
const TARGET_MEME_ID = __ENV.MEME_ID || ''
const READ_ONLY = __ENV.READ_ONLY === 'true'
const MODE = (__ENV.MODE || 'constant').toLowerCase()

const SPEC_RPS = __ENV.SPEC_RPS !== undefined ? Number(__ENV.SPEC_RPS) : 50
const UI_RPS = __ENV.UI_RPS !== undefined ? Number(__ENV.UI_RPS) : 15
const READ_VUS = __ENV.READ_VUS !== undefined ? Number(__ENV.READ_VUS) : 25
const MAX_VUS = __ENV.MAX_VUS !== undefined ? Number(__ENV.MAX_VUS) : 300
const DURATION = __ENV.DURATION || '45s'

const reactionsSent = new Counter('memeservice_reactions_sent')

function buildWriteScenarios() {
  if (READ_ONLY) return {}

  const scenarios = {}

  if (SPEC_RPS > 0) {
    scenarios.spec_reactions_kafka_buffer =
      MODE === 'step'
        ? {
            executor: 'ramping-arrival-rate',
            exec: 'sendSpecReaction',
            startRate: 100,
            timeUnit: '1s',
            preAllocatedVUs: 50,
            maxVUs: MAX_VUS,
            stages: [
              { duration: '15s', target: 300 },
              { duration: '15s', target: 600 },
              { duration: '15s', target: 1000 },
              { duration: '15s', target: 1500 },
            ],
          }
        : {
            executor: 'constant-arrival-rate',
            exec: 'sendSpecReaction',
            rate: SPEC_RPS,
            timeUnit: '1s',
            duration: DURATION,
            preAllocatedVUs: Math.min(MAX_VUS, Math.max(20, Math.ceil(SPEC_RPS / 4))),
            maxVUs: MAX_VUS,
          }
  }

  if (UI_RPS > 0) {
    scenarios.ui_reactions_direct_db =
      MODE === 'step'
        ? {
            executor: 'ramping-arrival-rate',
            exec: 'sendUiReaction',
            startRate: 50,
            timeUnit: '1s',
            preAllocatedVUs: 30,
            maxVUs: MAX_VUS,
            stages: [
              { duration: '15s', target: 150 },
              { duration: '15s', target: 300 },
              { duration: '15s', target: 500 },
              { duration: '15s', target: 800 },
            ],
          }
        : {
            executor: 'constant-arrival-rate',
            exec: 'sendUiReaction',
            rate: UI_RPS,
            timeUnit: '1s',
            duration: DURATION,
            preAllocatedVUs: Math.min(MAX_VUS, Math.max(10, Math.ceil(UI_RPS / 3))),
            maxVUs: MAX_VUS,
          }
  }

  return scenarios
}

export const options = {
  scenarios: {
    ...(READ_VUS > 0
      ? {
          read_feed_and_detail: {
            executor: 'ramping-vus',
            exec: 'readFeedAndDetail',
            startVUs: 1,
            stages: [
              { duration: '15s', target: Math.max(1, Math.ceil(READ_VUS * 0.4)) },
              { duration: '30s', target: READ_VUS },
              { duration: '15s', target: 0 },
            ],
          },
        }
      : {}),
    ...buildWriteScenarios(),
  },
  thresholds: {
    http_req_failed: ['rate<0.02'],
    http_req_duration: ['p(95)<500', 'p(99)<1200'],
    'http_req_duration{endpoint:feed}': ['p(95)<400'],
    'http_req_duration{endpoint:detail}': ['p(95)<400'],
    'http_req_duration{endpoint:spec_reactions}': ['p(95)<500'],
    'http_req_duration{endpoint:ui_reactions}': ['p(95)<500'],
  },
}

export function setup() {
  if (TARGET_MEME_ID) {
    return { memeIds: [TARGET_MEME_ID] }
  }

  const res = http.get(`${BASE_URL}/api/v1/memes?page=0&size=20&sort=viralityScore,desc`)
  check(res, {
    'setup: feed returned 200': (r) => r.status === 200,
  })

  if (res.status !== 200) {
    throw new Error(`Failed to fetch memes in setup: status=${res.status}`)
  }

  const body = res.json()
  const content = Array.isArray(body?.content) ? body.content : []
  const memeIds = content.map((m) => m.id).filter(Boolean)

  if (memeIds.length === 0) {
    throw new Error('No active memes found in memeservice. Seed at least one meme or pass MEME_ID.')
  }

  return { memeIds }
}

function pickMemeId(data) {
  const ids = data.memeIds
  return ids[Math.floor(Math.random() * ids.length)]
}

function reactionHeaders() {
  const headers = { 'Content-Type': 'application/json' }
  if (INTERNAL_TOKEN) {
    headers['X-Internal-Token'] = INTERNAL_TOKEN
  }
  return headers
}

export function readFeedAndDetail(data) {
  const feedRes = http.get(`${BASE_URL}/api/v1/memes?page=0&size=20&sort=viralityScore,desc`, {
    tags: { endpoint: 'feed' },
  })
  check(feedRes, {
    'feed 200': (r) => r.status === 200,
  })

  const memeId = pickMemeId(data)
  const detailRes = http.get(`${BASE_URL}/api/v1/memes/${memeId}/detail?historyLimit=20`, {
    tags: { endpoint: 'detail' },
  })
  check(detailRes, {
    'detail 200': (r) => r.status === 200,
  })

  sleep(0.3)
}

export function sendSpecReaction(data) {
  const memeId = pickMemeId(data)
  const payload = JSON.stringify({
    type: Math.random() < 0.8 ? 'LIKE' : 'REPOST',
    count: 1,
    source: 'k6-load-test',
  })

  const res = http.post(`${BASE_URL}/api/memes/${memeId}/reactions`, payload, {
    headers: reactionHeaders(),
    tags: { endpoint: 'spec_reactions' },
  })

  check(res, {
    'spec reactions accepted (202)': (r) => r.status === 202,
  })
  if (res.status === 202) {
    reactionsSent.add(1)
  }
}

export function sendUiReaction(data) {
  const memeId = pickMemeId(data)
  const payload = JSON.stringify({
    views: 1,
    likes: 1,
    reposts: 0,
  })

  const res = http.post(`${BASE_URL}/api/v1/memes/${memeId}/reactions`, payload, {
    headers: reactionHeaders(),
    tags: { endpoint: 'ui_reactions' },
  })

  check(res, {
    'ui reactions ok (200)': (r) => r.status === 200,
  })
  if (res.status === 200) {
    reactionsSent.add(1)
  }
}
