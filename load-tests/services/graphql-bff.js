// GraphQL BFF workload test.
//
// Exercises the single POST /graphql endpoint with queries spanning all
// downstream services (exchange, market-data, meme-service) plus two
// reaction mutations forwarded with X-Internal-Token.
//
// Auth headers are relayed by AuthContextInterceptor into downstream HTTP
// clients. Rotating BOT API keys across the exchange queries avoids the
// exchange per-player 10 rps limit at higher RATE values.
//
// Run:
//   k6 run -e RATE=30 -e DURATION=1m load-tests/services/graphql-bff.js
import http from 'k6/http';
import { check } from 'k6';
import { cfg, envInt, envList, arrivalScenario, serviceThresholds } from '../lib/config.js';
import {
  ensureTickers,
  ensureMemes,
  createApiKeyPool,
  jsonHeaders,
  apiKeyHeaders,
  internalHeaders,
  rotatingKey,
  pickWeighted,
  graphqlError,
} from '../lib/common.js';

const rate = envInt('RATE', 30);

export const options = {
  scenarios: {
    graphql_bff_api: arrivalScenario('graphqlBffApi', rate),
  },
  setupTimeout: '180s',
  thresholds: serviceThresholds(),
};

export function setup() {
  const tickers = ensureTickers(2);
  const memes = ensureMemes(3).memes;
  let keys = envList('API_KEYS', []);
  if (keys.length === 0 && cfg.playerApiKey) {
    keys = [cfg.playerApiKey];
  } else if (keys.length === 0) {
    keys = createApiKeyPool(envInt('PLAYER_POOL_SIZE', 5), 'BOT', 'k6-gql');
  }
  const probe = http.post(
    cfg.graphqlUrl,
    JSON.stringify({ query: '{ instruments { ticker } }' }),
    { headers: jsonHeaders(), tags: { phase: 'setup', setup: 'graphql_probe' } }
  );
  const probeErr = graphqlError(probe);
  if (probe.status !== 200 || probeErr) {
    throw new Error(
      'graphql-bff probe failed: HTTP ' + probe.status +
        ' error=' + (probeErr || 'none') +
        ' body=' + String(probe.body).slice(0, 300)
    );
  }
  return {
    tickers: tickers,
    memes: memes.map((m) => ({ id: String(m.id), ticker: m.ticker })),
    keys: keys,
  };
}

const OPERATIONS = [
  {
    name: 'instruments',
    weight: 10,
    auth: 'key',
    query: 'query Instruments { instruments { ticker memeId status lastPriceMinor totalShares listedAt } }',
  },
  {
    name: 'instrument',
    weight: 8,
    auth: 'key',
    query: 'query Instrument($ticker: String!) { instrument(ticker: $ticker) { ticker memeId status lastPriceMinor totalShares listedAt } }',
    vars: (data) => ({ ticker: data.tickers[0] }),
  },
  {
    name: 'quotes',
    weight: 8,
    auth: 'key',
    query: 'query Quotes { quotes { ticker lastPriceMinor } }',
  },
  {
    name: 'orderBook',
    weight: 10,
    auth: 'key',
    query: 'query OrderBook($ticker: String!) { orderBook(ticker: $ticker, depth: 10) { ticker lastPriceMinor bids { priceMinor quantity } asks { priceMinor quantity } asOf } }',
    vars: (data) => ({ ticker: data.tickers[Math.floor(Math.random() * data.tickers.length)] }),
  },
  {
    name: 'portfolio',
    weight: 8,
    auth: 'key',
    query: 'query Portfolio { portfolio { playerId displayName balanceMinor reservedMinor positions { ticker quantity reservedQuantity avgPriceMinor } } }',
  },
  {
    name: 'myOrders',
    weight: 7,
    auth: 'key',
    query: 'query MyOrders { myOrders(page: 0, size: 20) { orderId ticker side type quantity priceMinor filledQuantity avgFillPriceMinor status createdAt updatedAt } }',
  },
  {
    name: 'me',
    weight: 4,
    auth: 'key',
    query: 'query Me { me { playerId displayName kind email } }',
  },
  {
    name: 'marketQuotes',
    weight: 8,
    auth: 'key',
    query: 'query MarketQuotes { marketQuotes { ticker lastPriceMinor change1mPct change15mPct volume15m asOf } }',
  },
  {
    name: 'marketCandles',
    weight: 7,
    auth: 'key',
    query: 'query MarketCandles($ticker: String!) { marketCandles(ticker: $ticker, interval: "1m", limit: 20) { ticker interval openTime open high low close volume trades } }',
    vars: (data) => ({ ticker: data.tickers[0] }),
  },
  {
    name: 'marketHype',
    weight: 7,
    auth: 'key',
    query: 'query MarketHype($ticker: String!) { marketHype(ticker: $ticker, window: "15m") { ticker window index eventsCount ratePerMin velocity trend totals { views likes reposts } computedAt } }',
    vars: (data) => ({ ticker: data.tickers[0] }),
  },
  {
    name: 'marketHypeBatch',
    weight: 5,
    auth: 'key',
    query: 'query MarketHypeBatch($tickers: [String!]!) { marketHypeBatch(tickers: $tickers, window: "15m") { items { ticker window index velocity trend } } }',
    vars: (data) => ({ tickers: data.tickers }),
  },
  {
    name: 'marketHypeSeries',
    weight: 4,
    auth: 'key',
    query: 'query MarketHypeSeries($ticker: String!) { marketHypeSeries(ticker: $ticker, window: "1h", step: "1m") { ticker step points { t value } } }',
    vars: (data) => ({ ticker: data.tickers[0] }),
  },
  {
    name: 'marketTopMovers',
    weight: 5,
    auth: 'key',
    query: 'query MarketTopMovers { marketTopMovers(window: "15m", by: "price", limit: 10, offset: 0) { window items { ticker changePct lastPriceMinor hypeIndex velocity trend } } }',
  },
  {
    name: 'marketLeaderboard',
    weight: 4,
    auth: 'key',
    query: 'query MarketLeaderboard { marketLeaderboard(limit: 20) { asOf entries { rank playerId displayName portfolioValueMinor cashMinor positionsValueMinor } } }',
  },
  {
    name: 'memes',
    weight: 10,
    auth: 'none',
    query: 'query Memes { memes(page: 0, size: 20, sort: "viralityScore,desc") { content { id ticker title viralityScore trendPhase status viewsCount likesCount repostsCount } totalElements totalPages number size } }',
  },
  {
    name: 'meme',
    weight: 8,
    auth: 'none',
    query: 'query Meme($idOrTicker: String!) { meme(idOrTicker: $idOrTicker) { id ticker title viralityScore trendPhase status viewsCount likesCount repostsCount tags createdAt updatedAt } }',
    vars: (data) => ({ idOrTicker: data.memes[Math.floor(Math.random() * data.memes.length)].ticker }),
  },
  {
    name: 'memeDetail',
    weight: 6,
    auth: 'none',
    query: 'query MemeDetail($id: ID!) { memeDetail(id: $id, historyLimit: 10) { meme { id ticker title viralityScore } history { id viralityScore velocity syntheticViews syntheticReactions phase recordedAt } } }',
    vars: (data) => ({ id: data.memes[Math.floor(Math.random() * data.memes.length)].id }),
  },
  {
    name: 'memeAnalytics',
    weight: 4,
    auth: 'none',
    query: 'query MemeAnalytics($id: ID!) { memeAnalytics(id: $id, historyLimit: 10) { memeId ticker viewsCount likesCount repostsCount commentsCount viralityScore trendPhase forecastScore forecastDirection history { id viralityScore velocity phase recordedAt } } }',
    vars: (data) => ({ id: data.memes[Math.floor(Math.random() * data.memes.length)].id }),
  },
  {
    name: 'news',
    weight: 4,
    auth: 'none',
    query: 'query News { news(page: 0, size: 20) { content { newsId externalMemeId memeId ticker newsType headline description publishedAt } totalElements totalPages number size } }',
  },
  {
    name: 'publishMemeReaction',
    weight: 2,
    auth: 'internal',
    query: 'mutation PublishMemeReaction($idOrTicker: String!) { publishMemeReaction(idOrTicker: $idOrTicker, input: { type: VIEW, count: 1, source: "k6" }) }',
    vars: (data) => ({ idOrTicker: data.memes[Math.floor(Math.random() * data.memes.length)].ticker }),
  },
  {
    name: 'recordMemeReactions',
    weight: 2,
    auth: 'internal',
    query: 'mutation RecordMemeReactions($id: ID!) { recordMemeReactions(id: $id, input: { views: 1, likes: 0, reposts: 0 }) { memeId ticker viewsCount likesCount repostsCount } }',
    vars: (data) => ({ id: data.memes[Math.floor(Math.random() * data.memes.length)].id }),
  },
];

export default function graphqlBffApi(data) {
  const op = pickWeighted(OPERATIONS);
  const variables = op.vars ? op.vars(data) : {};
  const headers = jsonHeaders();
  if (op.auth === 'key') {
    const key = rotatingKey(data.keys, __VU, __ITER);
    Object.assign(headers, apiKeyHeaders(key));
  } else if (op.auth === 'internal') {
    Object.assign(headers, internalHeaders());
  }

  const res = http.post(
    cfg.graphqlUrl,
    JSON.stringify({ operationName: null, query: op.query, variables: variables }),
    { headers: headers, tags: { operation: op.name } }
  );
  const httpOk = check(res, { 'graphql http 200': (r) => r.status === 200 });
  if (!httpOk) {
    console.error(
      '[graphql:' + op.name + '] HTTP ' + res.status + ' body=' + String(res.body || '').slice(0, 400)
    );
    return;
  }
  const gqlError = graphqlError(res);
  if (gqlError) {
    console.error('[graphql:' + op.name + '] errors=' + String(gqlError).slice(0, 400));
  }
  check(res, { ['graphql ' + op.name + ' no errors']: () => !gqlError });
}
