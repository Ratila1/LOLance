// memeservice API workload test.
//
// Covers public catalog/read routes, image, legacy reaction endpoint and the
// spec endpoints. Reaction writes are sent with X-Internal-Token because
// meme.reactions.require-token defaults to true.
//
// Run:
//   k6 run -e RATE=30 -e DURATION=1m load-tests/services/memeservice.js
import http from 'k6/http';
import { check } from 'k6';
import { cfg, envInt, arrivalScenario, serviceThresholds } from '../lib/config.js';
import {
  ensureMemes,
  extractMemeIds,
  extractMemeTickers,
  internalHeaders,
  parseJson,
  pickWeighted,
} from '../lib/common.js';

const rate = envInt('RATE', 30);

export const options = {
  scenarios: {
    memeservice_api: arrivalScenario('memeserviceApi', rate),
  },
  setupTimeout: '120s',
  thresholds: serviceThresholds({
    'checks{scenario:memeservice_api}': ['rate>0.99'],
  }),
};

export function setup() {
  const { memes } = ensureMemes(5);
  const ids = extractMemeIds(memes);
  const tickers = extractMemeTickers(memes);
  if (ids.length === 0 || tickers.length === 0) {
    throw new Error('memeservice setup found no meme IDs/tickers');
  }
  return { ids: ids, tickers: tickers };
}

function pick(list) {
  return list[Math.floor(Math.random() * list.length)];
}

export default function memeserviceApi(data) {
  const id = pick(data.ids);
  const ticker = pick(data.tickers);
  const batchTickers = data.tickers.slice(0, Math.min(5, data.tickers.length)).join(',');

  const op = pickWeighted([
    { weight: 20, name: 'list_memes' },
    { weight: 10, name: 'search_memes' },
    { weight: 10, name: 'spec_meme_by_ticker' },
    { weight: 10, name: 'spec_memes_batch' },
    { weight: 5, name: 'news' },
    { weight: 12, name: 'meme_detail' },
    { weight: 8, name: 'meme_analytics' },
    { weight: 8, name: 'meme_virality' },
    { weight: 5, name: 'meme_image' },
    { weight: 4, name: 'record_reactions' },
    { weight: 4, name: 'spec_reaction' },
    { weight: 4, name: 'get_meme' },
  ]);

  let res;
  if (op.name === 'list_memes') {
    res = http.get(
      cfg.memeUrl + '/api/v1/memes?page=0&size=20&sort=' + encodeURIComponent('viralityScore,desc'),
      { tags: { operation: op.name } }
    );
    check(res, { 'memeservice list memes 200': (r) => r.status === 200 });
  } else if (op.name === 'search_memes') {
    res = http.get(cfg.memeUrl + '/api/v1/memes/search?q=mem&page=0&size=20', {
      tags: { operation: op.name },
    });
    check(res, { 'memeservice search memes 200': (r) => r.status === 200 });
  } else if (op.name === 'spec_meme_by_ticker') {
    res = http.get(cfg.memeUrl + '/api/memes/' + encodeURIComponent(ticker), {
      tags: { operation: op.name },
    });
    check(res, { 'memeservice spec meme by ticker 200': (r) => r.status === 200 });
  } else if (op.name === 'spec_memes_batch') {
    res = http.get(cfg.memeUrl + '/api/memes/batch?tickers=' + encodeURIComponent(batchTickers), {
      tags: { operation: op.name },
    });
    check(res, { 'memeservice spec memes batch 200': (r) => r.status === 200 });
  } else if (op.name === 'news') {
    res = http.get(cfg.memeUrl + '/api/news?page=0&size=20', {
      tags: { operation: op.name },
    });
    check(res, { 'memeservice news 200': (r) => r.status === 200 });
  } else if (op.name === 'meme_detail') {
    res = http.get(cfg.memeUrl + '/api/v1/memes/' + encodeURIComponent(id) + '/detail?historyLimit=20', {
      tags: { operation: op.name },
    });
    check(res, { 'memeservice meme detail 200': (r) => r.status === 200 });
  } else if (op.name === 'meme_analytics') {
    res = http.get(cfg.memeUrl + '/api/v1/memes/' + encodeURIComponent(id) + '/analytics?historyLimit=20', {
      tags: { operation: op.name },
    });
    check(res, { 'memeservice meme analytics 200': (r) => r.status === 200 });
  } else if (op.name === 'meme_virality') {
    res = http.get(cfg.memeUrl + '/api/v1/memes/' + encodeURIComponent(id) + '/virality?limit=50', {
      tags: { operation: op.name },
    });
    check(res, { 'memeservice meme virality 200': (r) => r.status === 200 });
  } else if (op.name === 'meme_image') {
    res = http.get(cfg.memeUrl + '/api/v1/memes/' + encodeURIComponent(id) + '/image', {
      tags: { operation: op.name },
      responseCallback: http.expectedStatuses(200, 404),
    });
    check(res, { 'memeservice meme image 200 or 404': (r) => r.status === 200 || r.status === 404 });
  } else if (op.name === 'record_reactions') {
    res = http.post(
      cfg.memeUrl + '/api/v1/memes/' + encodeURIComponent(id) + '/reactions',
      JSON.stringify({ views: 1, likes: 0, reposts: 0 }),
      { headers: internalHeaders(), tags: { operation: op.name } }
    );
    check(res, { 'memeservice record reactions 200': (r) => r.status === 200 });
  } else if (op.name === 'spec_reaction') {
    res = http.post(
      cfg.memeUrl + '/api/memes/' + encodeURIComponent(ticker) + '/reactions',
      JSON.stringify({ type: 'VIEW', count: 1, source: 'k6' }),
      { headers: internalHeaders(), tags: { operation: op.name } }
    );
    check(res, { 'memeservice spec reaction 202': (r) => r.status === 202 });
  } else {
    res = http.get(cfg.memeUrl + '/api/v1/memes/' + encodeURIComponent(id), {
      tags: { operation: op.name },
    });
    check(res, { 'memeservice get meme 200': (r) => r.status === 200 });
  }

  if (res && res.status >= 400 && !(op.name === 'meme_image' && res.status === 404)) {
    console.error(
      '[memeservice:' + op.name + '] HTTP ' + res.status + ' body=' + String(res.body || '').slice(0, 300)
    );
  }
  if (res && res.status === 200 && op.name !== 'meme_image') {
    parseJson(res);
  }
}
