import { buildPayoutTransaction, validateSignetAddress } from './wallet.mjs';
import { EsploraError } from './esplora.mjs';

const MAX_UNCONFIRMED_ANCESTORS = 20;
const MIN_FEE_BUFFER_SATS = 200;

export class FaucetService {
  constructor({ wallet, esplora, store, config, now = () => Date.now() }) {
    this.wallet = wallet;
    this.esplora = esplora;
    this.store = store;
    this.config = config;
    this.now = now;
    this.#queue = Promise.resolve();
  }

  #queue;

  #serialized(fn) {
    const next = this.#queue.then(fn, fn);
    this.#queue = next.then(
      () => {},
      () => {},
    );
    return next;
  }

  async getHealth({ record = false } = {}) {
    const startedAt = this.now();
    let balanceSats = null;
    let utxoCount = 0;
    let esploraOk = true;
    try {
      const esploraUtxos = await this.esplora.getUtxos(this.wallet.address);
      const utxos = this.store.reconcileUtxos(esploraUtxos);
      balanceSats = utxos.reduce((sum, u) => sum + u.value, 0);
      utxoCount = utxos.length;
    } catch {
      esploraOk = false;
    }
    const checkedAt = this.now();
    const latencyMs = Math.max(0, checkedAt - startedAt);
    const available = esploraOk && (balanceSats ?? 0) >= this.config.amountSats + MIN_FEE_BUFFER_SATS;
    const status = !esploraOk ? 'down' : available ? 'up' : 'empty';
    const payoutsLeft =
      balanceSats !== null
        ? Math.floor(balanceSats / (this.config.amountSats + MIN_FEE_BUFFER_SATS))
        : null;

    if (record && typeof this.store.recordHealthCheck === 'function') {
      this.store.recordHealthCheck({
        ts: checkedAt,
        status,
        balanceSats,
        latencyMs,
      });
    }

    const history =
      typeof this.store.getHealthHistory === 'function'
        ? this.store.getHealthHistory({ now: checkedAt })
        : { totalChecks: 0, uptimePct: null, cells: [] };

    return {
      ok: true,
      status,
      network: 'signet',
      depositAddress: this.wallet.address,
      payoutSats: this.config.amountSats,
      balanceSats,
      payoutsLeft,
      utxoCount,
      esploraOk,
      available,
      checkedAt,
      latencyMs,
      uptimePct: history.uptimePct,
      history: history.cells,
    };
  }

  async claim({ address, ip }) {
    const validation = validateSignetAddress(address, this.wallet.address);
    if (!validation.ok) {
      return {
        status: 400,
        body: { error: validation.error, message: validation.message },
      };
    }

    return this.#serialized(async () => {
      const now = this.now();
      const limit = this.store.checkRateLimit({
        ip,
        address: validation.address,
        now,
        ipMax: this.config.rateLimitIpMax,
        ipWindowMs: this.config.rateLimitIpWindowMs,
        addressWindowMs: this.config.rateLimitAddressWindowMs,
        dailyMax: this.config.rateLimitDailyMax,
      });
      if (!limit.ok) {
        return {
          status: 429,
          headers: { 'Retry-After': String(limit.retryAfterSeconds) },
          body: {
            error: limit.error,
            message: limit.message,
            retryAfterSeconds: limit.retryAfterSeconds,
          },
        };
      }

      let esploraUtxos;
      try {
        esploraUtxos = await this.esplora.getUtxos(this.wallet.address);
      } catch {
        return {
          status: 503,
          body: {
            error: 'upstream_unavailable',
            message: "Couldn't reach the Signet server. Try again in a moment.",
          },
        };
      }

      const utxos = this.store.reconcileUtxos(esploraUtxos);
      const spendable = utxos.filter((u) => (u.ancestorDepth ?? 0) < MAX_UNCONFIRMED_ANCESTORS);

      if (spendable.length === 0 && utxos.length > 0) {
        return {
          status: 503,
          body: {
            error: 'busy',
            message: 'Waiting for the next Signet block. Try again in a few minutes.',
          },
        };
      }

      const feeRate = await this.esplora.getFeeRate();

      let built;
      try {
        built = buildPayoutTransaction({
          utxos: spendable,
          toAddress: validation.address,
          amountSats: this.config.amountSats,
          feeRateSatPerVb: feeRate,
          wallet: this.wallet,
        });
      } catch (err) {
        if (err.code === 'empty') {
          return {
            status: 503,
            body: {
              error: 'empty',
              message: 'The faucet is empty right now.',
            },
          };
        }
        return {
          status: 500,
          body: {
            error: 'build_failed',
            message: "Couldn't build the faucet transaction.",
          },
        };
      }

      let txid;
      try {
        txid = await this.esplora.broadcastTx(built.hex);
      } catch (err) {
        if (err instanceof EsploraError && err.code === 'mempool_chain_limit') {
          return {
            status: 503,
            body: {
              error: 'busy',
              message: 'Waiting for the next Signet block. Try again in a few minutes.',
            },
          };
        }
        return {
          status: 502,
          body: {
            error: 'broadcast_failed',
            message: "Couldn't broadcast the faucet transaction. Try again in a moment.",
          },
        };
      }

      const changeUtxo =
        built.changeVout !== null
          ? {
              txid,
              vout: built.changeVout,
              value: built.changeSats,
              ancestorDepth: built.maxAncestorDepth + 1,
            }
          : null;

      this.store.recordClaim({
        ip,
        address: validation.address,
        now,
        spentOutpoints: built.spentOutpoints,
        changeUtxo,
      });

      return {
        status: 200,
        body: {
          txid,
          amountSats: this.config.amountSats,
          address: validation.address,
          feeSats: built.feeSats,
        },
      };
    });
  }
}
