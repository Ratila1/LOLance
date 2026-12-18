import http from 'k6/http'
import { check } from 'k6'
import { Counter } from 'k6/metrics'

/**
 * Step-load max-RPS benchmark for memeservice.
 *
 * Uses `ramping-arrival-rate` with zero `sleep()` so k6 sends an exact target RPS
 * at each stage until the service hits its saturation point.
 *
 * Env vars:
 *   BASE_URL       Target service URL (default: http://localhost:8080)
 *   INTERNAL_TOKEN X-Internal-Token for reaction POSTs
 *   TARGET         mixed (default) | read | spec | ui
 *   MAX_VUS        Max concurrent VUs k6 may allocate (default: 500)
 *   STAGE_DURATION Duration of each RPS step (default: 15s)
 *   MEME_ID        Optional fixed meme UUID (otherwise sampled from /api/v1/memes)
 *
 * Examples:
 *   k6 run -e BASE_URL=http://localhost:8080 -e INTERNAL_TOKEN=... -e TARGET=mixed load-tests/memeservice-max-rps.js
 *   k6 run -e BASE_URL=http://localhost:8080 -e TARGET=read load-tests/memeservice-max-rps.js
 *   k6 run -e BASE_URL=http://localhost:8080 -e INTERNAL_TOKEN=... -e TARGET=spec load-tests/memeservice-max-rps.js
 *   k6 run -e BASE_URL=http://localhost:8080 -e INTERNAL_TOKEN=... -e TARGET=ui load-tests/memeservice-max-rps.js
 */

const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '')
const INTERNAL_TOKEN = __ENV.INTERNAL_TOKEN || ''
const TARGET_MEME_ID = __ENV.MEME_ID || ''
const TARGET = (__ENV.TARGET || 'mixed').toLowerCase()
const MAX_VUS = Number(__ENV.MAX_VUS || 500)
const STAGE_DURATION = __ENV.STAGE_DURATION || '15s'
const PEAK_RPS = __ENV.PEAK_RPS ? Number(__ENV.PEAK_RPS) : 0

const STAGE_PLANS = {
  read: {
    startRate: 50,
    stages: [
      { duration: STAGE_DURATION, target: 100 },
      { duration: STAGE_DURATION, target: 200 },
      { duration: STAGE_DURATION, target: 300 },
      { duration: STAGE_DURATION, target: 450 },
      { duration: STAGE_DURATION, target: 600 },
    ],
  },
  spec: {
    startRate: 200,
    stages: [
      { duration: STAGE_DURATION, target: 500 },
      { duration: STAGE_DURATION, target: 1000 },
      { duration: STAGE_DURATION, target: 1500 },
      { duration: STAGE_DURATION, target: 2000 },
    ],
  },
  ui: {
    startRate: 50,
    stages: [
      { duration: STAGE_DURATION, target: 100 },
      { duration: STAGE_DURATION, target: 200 },
      { duration: STAGE_DURATION, target: 300 },
      { duration: STAGE_DURATION, target: 500 },
    ],
  },
  mixed: {
    startRate: 50,
    stages: [
      { duration: STAGE_DURATION, target: 150 },
      { duration: STAGE_DURATION, target: 300 },
      { duration: STAGE_DURATION, target: 500 },
      { duration: STAGE_DURATION, target: 800 },
    ],
  },
}

const basePlan = STAGE_PLANS[TARGET] || STAGE_PLANS.mixed
const plan =
  PEAK_RPS > 0
    ? {
        startRate: Math.max(50, Math.round(PEAK_RPS * 0.2)),
        stages: [0.4, 0.6, 0.8, 1.0].map((ratio) => ({
          duration: STAGE_DURATION,
          target: Math.max(50, Math.round(PEAK_RPS * ratio)),
        })),
      }
    : basePlan
const okRequests = new Counter('memeservice_ok_requests')

export const options = {
  scenarios: {
    max_rps: {
      executor: 'ramping-arrival-rate',
      exec: 'runStep',
      startRate: plan.startRate,
      timeUnit: '1s',
      preAllocatedVUs: Math.min(MAX_VUS, 100),
      maxVUs: MAX_VUS,
      stages: plan.stages,
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<500', 'p(99)<1200'],
  },
}

export function setup() {
  if (TARGET_MEME_ID) {
    return { memeIds: [TARGET_MEME_ID] }
  }

  const res = http.get(`${BASE_URL}/api/v1/memes?page=0&size=20&sort=viralityScore,desc`)
  if (res.status !== 200) {
    throw new Error(`Setup failed: GET /api/v1/memes returned ${res.status}`)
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

function doRead(data) {
  if (Math.random() < 0.5) {
    const res = http.get(`${BASE_URL}/api/v1/memes?page=0&size=20&sort=viralityScore,desc`, {
      tags: { endpoint: 'feed' },
    })
    const ok = check(res, { 'feed 200': (r) => r.status === 200 })
    if (ok) okRequests.add(1)
    return
  }

  const memeId = pickMemeId(data)
  const res = http.get(`${BASE_URL}/api/v1/memes/${memeId}/detail?historyLimit=20`, {
    tags: { endpoint: 'detail' },
  })
  const ok = check(res, { 'detail 200': (r) => r.status === 200 })
  if (ok) okRequests.add(1)
}

function doSpecReaction(data) {
  const memeId = pickMemeId(data)
  const payload = JSON.stringify({
    type: Math.random() < 0.8 ? 'LIKE' : 'REPOST',
    count: 1,
    source: 'k6-max-rps',
  })
  const res = http.post(`${BASE_URL}/api/memes/${memeId}/reactions`, payload, {
    headers: reactionHeaders(),
    tags: { endpoint: 'spec_reactions' },
  })
  const ok = check(res, { 'spec reactions 202': (r) => r.status === 202 })
  if (ok) okRequests.add(1)
}

function doUiReaction(data) {
  const memeId = pickMemeId(data)
  const payload = JSON.stringify({ views: 1, likes: 1, reposts: 0 })
  const res = http.post(`${BASE_URL}/api/v1/memes/${memeId}/reactions`, payload, {
    headers: reactionHeaders(),
    tags: { endpoint: 'ui_reactions' },
  })
  const ok = check(res, { 'ui reactions 200': (r) => r.status === 200 })
  if (ok) okRequests.add(1)
}

export function runStep(data) {
  if (TARGET === 'read') {
    doRead(data)
    return
  }
  if (TARGET === 'spec') {
    doSpecReaction(data)
    return
  }
  if (TARGET === 'ui') {
    doUiReaction(data)
    return
  }

  // mixed: 70% read (feed/detail), 25% spec reactions (Kafka buffer), 5% UI reactions (direct DB)
  const roll = Math.random()
  if (roll < 0.7) {
    doRead(data)
  } else if (roll < 0.95) {
    doSpecReaction(data)
  } else {
    doUiReaction(data)
  }
}
