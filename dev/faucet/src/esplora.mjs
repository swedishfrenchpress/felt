const DEFAULT_ESPLORA_URLS = [
  'https://blockstream.info/signet/api',
  'https://mempool.space/signet/api',
];

const REQUEST_TIMEOUT_MS = 12_000;

export class EsploraError extends Error {
  constructor(message, { status, body, code } = {}) {
    super(message);
    this.name = 'EsploraError';
    this.status = status;
    this.body = body;
    this.code = code ?? 'esplora_error';
  }
}

export class EsploraClient {
  constructor(urls = DEFAULT_ESPLORA_URLS) {
    this.urls = urls.map((u) => u.replace(/\/+$/, ''));
  }

  async #fetchWithFailover(path, init = {}) {
    let lastError;
    for (const base of this.urls) {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
      try {
        const res = await fetch(`${base}${path}`, {
          ...init,
          signal: controller.signal,
        });
        if (res.ok) {
          return res;
        }
        const body = await res.text().catch(() => '');
        // For tx broadcast, a 400 from the mempool is a definitive rejection,
        // except when it's a rate limit / transient 5xx.
        if (res.status >= 400 && res.status < 500 && res.status !== 429) {
          const code = body.includes('too-long-mempool-chain')
            ? 'mempool_chain_limit'
            : 'broadcast_rejected';
          throw new EsploraError(body || `Esplora HTTP ${res.status}`, {
            status: res.status,
            body,
            code,
          });
        }
        lastError = new EsploraError(body || `Esplora HTTP ${res.status}`, {
          status: res.status,
          body,
        });
      } catch (err) {
        if (err instanceof EsploraError && err.code !== 'esplora_error') {
          throw err;
        }
        lastError = err;
      } finally {
        clearTimeout(timer);
      }
    }
    throw lastError ?? new EsploraError('All Esplora servers failed');
  }

  async getUtxos(address) {
    const res = await this.#fetchWithFailover(`/address/${encodeURIComponent(address)}/utxo`);
    const raw = await res.json();
    if (!Array.isArray(raw)) {
      throw new EsploraError('Invalid UTXO response from Esplora');
    }
    return raw.map((item) => ({
      txid: item.txid,
      vout: item.vout,
      value: item.value,
      confirmed: Boolean(item.status?.confirmed),
    }));
  }

  async getFeeRate() {
    try {
      const res = await this.#fetchWithFailover('/fee-estimates');
      const estimates = await res.json();
      const candidate = estimates['1'] ?? estimates['2'] ?? estimates['6'] ?? 1;
      const numeric = Number(candidate);
      if (!Number.isFinite(numeric) || numeric <= 0) return 1;
      return Math.max(1, Math.min(5, Math.ceil(numeric)));
    } catch {
      return 1;
    }
  }

  async broadcastTx(hex) {
    const res = await this.#fetchWithFailover('/tx', {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain' },
      body: hex,
    });
    const txid = (await res.text()).trim();
    if (!/^[0-9a-f]{64}$/i.test(txid)) {
      throw new EsploraError(`Unexpected broadcast response: ${txid}`);
    }
    return txid;
  }
}
