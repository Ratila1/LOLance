// Shared HTTP/auth/setup helpers used by every k6 test.
import http from 'k6/http';
import { check, fail } from 'k6';
import { cfg, envList } from './config.js';

export function jsonHeaders(extra) {
  return Object.assign({ 'Content-Type': 'application/json', Accept: 'application/json' }, extra || {});
}

export function adminHeaders(extra) {
  return jsonHeaders(Object.assign({ 'X-Admin-Token': cfg.adminToken }, extra || {}));
}

export function internalHeaders(extra) {
  return jsonHeaders(Object.assign({ 'X-Internal-Token': cfg.internalToken }, extra || {}));
}

export function apiKeyHeaders(apiKey, extra) {
  return jsonHeaders(Object.assign({ 'X-API-Key': apiKey }, extra || {}));
}

export function parseJson(res) {
  if (!res || !res.body) {
    return null;
  }
  try {
    return JSON.parse(res.body);
  } catch (e) {
    return null;
  }
}

export function uuid() {
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    const v = c === 'x' ? r : (r & 0x3) | 0x8;
    return v.toString(16);
  });
}

export function uniqueSuffix() {
  return Date.now().toString(36) + '-' + Math.floor(Math.random() * 1e9).toString(36);
}

// Creates an exchange player via the admin API and returns { playerId, apiKey }.
// kind must be one of HUMAN, BOT, MARKET_MAKER (SYSTEM is rejected by the API).
export function createPlayer(displayNamePrefix, kind) {
  const displayName = (String(displayNamePrefix || 'k6') + '-' + uniqueSuffix()).slice(0, 64);
  const res = http.post(
    cfg.exchangeUrl + '/admin/players',
    JSON.stringify({ displayName: displayName, kind: kind || 'BOT' }),
    { headers: adminHeaders(), tags: { phase: 'setup', setup: 'create_player' } }
  );
  const body = parseJson(res);
  if (res.status !== 201 || !body || !body.apiKey) {
    fail(
      'POST ' + cfg.exchangeUrl + '/admin/players failed: HTTP ' + res.status +
        ' | ' + String(res.body).slice(0, 300) +
        ' (check ADMIN_TOKEN and exchange URL)'
    );
  }
  return body;
}

export function resolvePlayerApiKey(kind, prefix) {
  if (cfg.playerApiKey) {
    return cfg.playerApiKey;
  }
  return createPlayer(prefix || 'k6-player', kind || 'BOT').apiKey;
}

export function fetchInstruments(apiKey) {
  const params = { tags: { phase: 'setup', setup: 'instruments' } };
  if (apiKey) {
    params.headers = apiKeyHeaders(apiKey);
  }
  const res = http.get(cfg.exchangeUrl + '/api/instruments', params);
  if (res.status !== 200) {
    fail('GET /api/instruments failed: HTTP ' + res.status + ' | ' + String(res.body).slice(0, 300));
  }
  const body = parseJson(res);
  return Array.isArray(body) ? body : [];
}

export function tradingTickers(apiKey) {
  return fetchInstruments(apiKey)
    .filter((instrument) => String(instrument.status).toUpperCase() === 'TRADING')
    .map((instrument) => instrument.ticker)
    .filter((ticker) => !!ticker);
}

function resolveMarketMakerPlayerId() {
  const res = http.get(cfg.exchangeUrl + '/internal/reconcile/portfolios', {
    headers: internalHeaders(),
    tags: { phase: 'setup', setup: 'reconcile' },
  });
  if (res.status !== 200) {
    fail(
      'GET /internal/reconcile/portfolios failed: HTTP ' + res.status +
        ' | ' + String(res.body).slice(0, 300) +
        ' (needed to provision an instrument: check INTERNAL_TOKEN)'
    );
  }
  const entries = parseJson(res);
  if (!Array.isArray(entries)) {
    fail('Unexpected /internal/reconcile/portfolios body: ' + String(res.body).slice(0, 200));
  }
  const mm = entries.find((entry) => String(entry.kind).toUpperCase() === 'MARKET_MAKER');
  if (!mm) {
    fail('No MARKET_MAKER player found: exchange bootstrap did not create one');
  }
  return mm.playerId;
}

export function provisionInstrument(ticker) {
  const existing = http.get(cfg.exchangeUrl + '/api/instruments/' + encodeURIComponent(ticker), {
    tags: { phase: 'setup', setup: 'instrument_lookup' },
  });
  if (existing.status === 200) {
    return parseJson(existing);
  }
  if (existing.status !== 404) {
    fail('GET /api/instruments/' + ticker + ' failed: HTTP ' + existing.status);
  }
  const marketMakerPlayerId = resolveMarketMakerPlayerId();
  const payload = {
    ticker: ticker,
    memeId: uuid(),
    initialPriceMinor: 1000,
    totalShares: 100000,
    marketMakerPlayerId: marketMakerPlayerId,
  };
  const created = http.post(cfg.exchangeUrl + '/admin/instruments', JSON.stringify(payload), {
    headers: adminHeaders(),
    tags: { phase: 'setup', setup: 'provision_instrument' },
  });
  if (created.status === 201 || created.status === 200) {
    return parseJson(created);
  }
  if (created.status === 409) {
    // Concurrent/previous creation with a different payload: use what exists.
    const again = http.get(cfg.exchangeUrl + '/api/instruments/' + encodeURIComponent(ticker), {
      tags: { phase: 'setup', setup: 'instrument_lookup' },
    });
    if (again.status === 200) {
      return parseJson(again);
    }
  }
  fail(
    'Could not provision instrument ' + ticker + ': HTTP ' + created.status +
      ' | ' + String(created.body).slice(0, 300)
  );
}

// Returns at least `count` TRADING tickers:
//   1) TICKERS env (comma-separated), if provided;
//   2) otherwise existing TRADING instruments;
//   3) if fewer than needed and PROVISION=true, creates test instruments.
export function ensureTickers(count) {
  const wanted = Math.max(1, count || 1);
  const envTickers = envList('TICKERS', []);
  const result = envTickers.slice();
  const add = (ticker) => {
    if (ticker && result.indexOf(ticker) === -1) {
      result.push(ticker);
    }
  };

  if (result.length < wanted) {
    tradingTickers().forEach(add);
  }

  if (result.length < wanted && cfg.provision) {
    for (let i = 1; i <= wanted + 5 && result.length < wanted; i++) {
      const ticker = cfg.testTickerPrefix + String(i).padStart(2, '0');
      if (result.indexOf(ticker) !== -1) {
        continue;
      }
      const instrument = provisionInstrument(ticker);
      if (instrument && instrument.ticker) {
        add(instrument.ticker);
      }
    }
  }

  if (result.length === 0) {
    fail(
      'No TRADING instrument found at ' + cfg.exchangeUrl + '. ' +
        'Create one, pass -e TICKERS=A,B, or enable PROVISION=true (with ADMIN_TOKEN/INTERNAL_TOKEN).'
    );
  }
  return result.slice(0, wanted);
}

export function fetchMemes(limit) {
  const res = http.get(cfg.memeUrl + '/api/v1/memes?page=0&size=' + (limit || 20) + '&sort=viralityScore,desc', {
    tags: { phase: 'setup', setup: 'memes' },
  });
  if (res.status !== 200) {
    fail('GET /api/v1/memes failed: HTTP ' + res.status + ' | ' + String(res.body).slice(0, 300));
  }
  const page = parseJson(res);
  return page && Array.isArray(page.content) ? page.content : [];
}

export function ensureMemes(count) {
  const wanted = Math.max(1, count || 1);
  let memes = fetchMemes(Math.max(20, wanted));
  if (memes.length >= wanted) {
    return { memes: memes.slice(0, wanted), provisioned: false };
  }
  let provisioned = false;
  if (cfg.provision) {
    let index = 1;
    let guard = 0;
    while (memes.length < wanted && guard < wanted + 5) {
      guard += 1;
      const ticker = (cfg.testTickerPrefix + 'M' + index).slice(0, 16);
      index += 1;
      const payload = {
        ticker: ticker,
        title: 'k6 load test meme ' + ticker,
        description: 'Created by load-tests setup',
        imagePath: '/api/v1/memes/placeholder',
        contentType: 'image/png',
        fileSizeBytes: 128,
        tags: ['loadtest'],
      };
      const res = http.post(cfg.memeUrl + '/api/v1/memes', JSON.stringify(payload), {
        headers: internalHeaders(),
        tags: { phase: 'setup', setup: 'provision_meme' },
      });
      if (res.status === 201 || res.status === 200) {
        provisioned = true;
      } else if (res.status !== 409) {
        // Do not fail setup on a single provisioning conflict/warning if memes already exist.
        if (res.status === 401 || res.status === 403) {
          fail(
            'POST /api/v1/memes failed: HTTP ' + res.status +
              ' | ' + String(res.body).slice(0, 300) +
              ' (check INTERNAL_TOKEN / ADMIN_TOKEN)'
          );
        }
      }
      memes = fetchMemes(Math.max(20, wanted));
    }
  }
  if (memes.length === 0) {
    fail(
      'No memes found at ' + cfg.memeUrl + '. ' +
        'Sync starter memes / create one, or enable PROVISION=true with INTERNAL_TOKEN.'
    );
  }
  return { memes: memes.slice(0, wanted), provisioned: provisioned };
}

export function extractMemeIds(memes) {
  return memes.map((m) => m.id).filter((id) => !!id);
}

export function extractMemeTickers(memes) {
  return memes.map((m) => m.ticker).filter((t) => !!t);
}

export function checkStatus(res, allowed, name) {
  return check(res, {
    [name || 'status is allowed']: (r) => allowed.indexOf(r.status) !== -1,
  });
}

export function logFailure(tag, res) {
  console.error(
    '[' + tag + '] HTTP ' + res.status + ' url=' + String(res.url || '') +
      ' body=' + String(res.body || '').slice(0, 400)
  );
}

export function parseRampTargets(name, fallback) {
  const values = envList(name, fallback.map(String))
    .map((item) => Number(item))
    .filter((item) => !isNaN(item) && item > 0);
  return values.length ? values : fallback;
}

export function randomInt(min, max) {
  return Math.floor(Math.random() * (max - min + 1)) + min;
}

// Picks an item from [{ weight, ... }]. Weights are relative, not percentages,
// so callers can add/remove cases without renormalising.
export function pickWeighted(items) {
  const total = items.reduce((sum, item) => sum + item.weight, 0);
  let roll = Math.random() * total;
  for (let i = 0; i < items.length; i++) {
    roll -= items[i].weight;
    if (roll <= 0) {
      return items[i];
    }
  }
  return items[items.length - 1];
}

// Spreads requests across a pool of API keys. The pool is created in setup();
// rotating per VU and iteration keeps each player under the exchange rate limit.
export function rotatingKey(keys, vu, iter) {
  if (!keys || keys.length === 0) {
    return '';
  }
  const index = (Math.abs(vu) * 7919 + iter) % keys.length;
  return keys[index];
}

export function createApiKeyPool(count, kind, prefix) {
  const keys = [];
  const total = Math.max(1, count || 1);
  for (let i = 0; i < total; i++) {
    keys.push(createPlayer((prefix || 'k6-player') + '-' + i, kind || 'BOT').apiKey);
  }
  return keys;
}

export function graphqlError(res) {
  const body = parseJson(res);
  if (!body || !Array.isArray(body.errors) || body.errors.length === 0) {
    return null;
  }
  return body.errors.map((e) => (e && e.message) || JSON.stringify(e)).join('; ');
}

export function isValidHttpStatus(status, allowed) {
  return allowed.indexOf(status) !== -1;
}
