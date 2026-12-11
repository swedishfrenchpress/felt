import { DurableObject } from 'cloudflare:workers';
import { EsploraClient } from './esplora.mjs';
import { FaucetService } from './faucet.mjs';
import { SqlFaucetStore } from './sql-store.mjs';
import { renderStatusPage } from './status-page.mjs';
import { deriveFaucetWallet } from './wallet.mjs';

const MAX_BODY_BYTES = 4096;
const ALLOWED_ORIGINS = new Set(['https://feltwallet.com', 'https://www.feltwallet.com']);

function parsePositiveInt(value, fallback) {
  const n = Number(value);
  return Number.isInteger(n) && n > 0 ? n : fallback;
}

function configFromEnv(env) {
  const esploraUrls = env.ESPLORA_URLS
    ? String(env.ESPLORA_URLS)
        .split(',')
        .map((s) => s.trim())
        .filter(Boolean)
    : undefined;

  return {
    amountSats: parsePositiveInt(env.FAUCET_AMOUNT_SATS, 35_000),
    rateLimitIpMax: parsePositiveInt(env.RATE_LIMIT_IP_MAX, 2),
    rateLimitIpWindowMs:
      parsePositiveInt(env.RATE_LIMIT_IP_WINDOW_HOURS, 24) * 60 * 60 * 1000,
    rateLimitAddressWindowMs:
      parsePositiveInt(env.RATE_LIMIT_ADDRESS_WINDOW_HOURS, 24) * 60 * 60 * 1000,
    rateLimitDailyMax: parsePositiveInt(env.RATE_LIMIT_DAILY_MAX, 50),
    esploraUrls,
  };
}

function corsHeaders(request) {
  const origin = request.headers.get('origin');
  if (origin && ALLOWED_ORIGINS.has(origin)) {
    return {
      'Access-Control-Allow-Origin': origin,
      Vary: 'Origin',
    };
  }
  return {};
}

function jsonResponse(payload, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': 'no-store',
      ...extraHeaders,
    },
  });
}

function htmlResponse(html, status = 200) {
  return new Response(html, {
    status,
    headers: {
      'Content-Type': 'text/html; charset=utf-8',
      'Cache-Control': 'no-store',
    },
  });
}

function wantsHtml(request) {
  const accept = request.headers.get('accept') || '';
  return accept.includes('text/html');
}

export class FaucetDurableObject extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.env = env;
    this.store = new SqlFaucetStore(ctx.storage.sql);
    this.config = configFromEnv(env);
    this.esplora = new EsploraClient(this.config.esploraUrls);
    this.wallet = null;
    this.service = null;
  }

  #ensureService() {
    if (this.service) return this.service;
    const mnemonic = this.env.FAUCET_MNEMONIC;
    if (!mnemonic || !String(mnemonic).trim()) {
      throw new Error('FAUCET_MNEMONIC secret is not configured');
    }
    this.wallet = deriveFaucetWallet(String(mnemonic));
    this.service = new FaucetService({
      wallet: this.wallet,
      esplora: this.esplora,
      store: this.store,
      config: this.config,
    });
    return this.service;
  }

  async fetch(request) {
    const url = new URL(request.url);
    const cors = corsHeaders(request);

    if (request.method === 'OPTIONS') {
      return new Response(null, {
        status: 204,
        headers: {
          ...cors,
          'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
          'Access-Control-Allow-Headers': 'Content-Type',
        },
      });
    }

    let service;
    try {
      service = this.#ensureService();
    } catch {
      return jsonResponse(
        { error: 'not_configured', message: 'The faucet is not configured yet.' },
        503,
        cors,
      );
    }

    // Internal scheduled cron trigger: record a 5-minute health snapshot.
    if (request.method === 'POST' && url.pathname === '/__cron') {
      const health = await service.getHealth({ record: true });
      return jsonResponse({ ok: true, status: health.status }, 200);
    }

    if (request.method === 'GET' && url.pathname === '/health') {
      const health = await service.getHealth();
      return jsonResponse(health, 200, cors);
    }

    if (request.method === 'GET' && url.pathname === '/') {
      const health = await service.getHealth();
      if (wantsHtml(request)) {
        return htmlResponse(renderStatusPage(health), 200);
      }
      return jsonResponse(health, 200, cors);
    }

    if (request.method === 'POST' && url.pathname === '/claim') {
      const rawBody = await request.text();
      if (rawBody.length > MAX_BODY_BYTES) {
        return jsonResponse(
          { error: 'bad_request', message: 'Body too large.' },
          413,
          cors,
        );
      }
      let body;
      try {
        body = rawBody ? JSON.parse(rawBody) : {};
      } catch {
        return jsonResponse(
          { error: 'bad_request', message: 'Invalid JSON.' },
          400,
          cors,
        );
      }

      const ip =
        request.headers.get('cf-connecting-ip')?.trim() ||
        request.headers.get('x-forwarded-for')?.split(',')[0]?.trim() ||
        'unknown';

      const result = await service.claim({
        address: body?.address,
        ip,
      });
      return jsonResponse(result.body, result.status, {
        ...cors,
        ...(result.headers ?? {}),
      });
    }

    return jsonResponse({ error: 'not_found', message: 'Not found.' }, 404, cors);
  }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (
      request.method !== 'OPTIONS' &&
      !(
        (request.method === 'GET' && (url.pathname === '/health' || url.pathname === '/')) ||
        (request.method === 'POST' && url.pathname === '/claim')
      )
    ) {
      return jsonResponse({ error: 'not_found', message: 'Not found.' }, 404, corsHeaders(request));
    }

    const id = env.FAUCET.idFromName('signet-faucet');
    const stub = env.FAUCET.get(id);
    return stub.fetch(request);
  },

  async scheduled(_controller, env, ctx) {
    const id = env.FAUCET.idFromName('signet-faucet');
    const stub = env.FAUCET.get(id);
    ctx.waitUntil(
      stub.fetch(new Request('https://faucet.internal/__cron', { method: 'POST' })),
    );
  },
};
