import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import test from 'node:test';
import * as btc from '@scure/btc-signer';
import { FaucetService } from '../src/faucet.mjs';
import { SqlFaucetStore } from '../src/sql-store.mjs';
import { buildDepositQrGrid, renderStatusPage } from '../src/status-page.mjs';
import {
  buildPayoutTransaction,
  deriveFaucetWallet,
  validateSignetAddress,
} from '../src/wallet.mjs';

const TEST_MNEMONIC =
  'abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about';
const SECOND_MNEMONIC =
  'legal winner thank year wave sausage worth useful legal winner thank yellow';

/** Adapts Node's built-in DatabaseSync to Cloudflare Durable Object `ctx.storage.sql`. */
function makeSqlStorage() {
  const db = new DatabaseSync(':memory:');
  return {
    exec(query, ...bindings) {
      if (bindings.length === 0 && query.includes(';') && !/^\s*SELECT/i.test(query)) {
        db.exec(query);
        return { toArray: () => [] };
      }
      const stmt = db.prepare(query);
      if (/^\s*SELECT/i.test(query)) {
        const rows = stmt.all(...bindings);
        return { toArray: () => rows };
      }
      stmt.run(...bindings);
      return { toArray: () => [] };
    },
  };
}

function makeConfig(overrides = {}) {
  return {
    amountSats: 35_000,
    rateLimitIpMax: 2,
    rateLimitIpWindowMs: 24 * 60 * 60 * 1000,
    rateLimitAddressWindowMs: 24 * 60 * 60 * 1000,
    rateLimitDailyMax: 50,
    ...overrides,
  };
}

test('derives deterministic BIP84 Signet address matching standard test vector', () => {
  const wallet = deriveFaucetWallet(TEST_MNEMONIC);
  assert.equal(wallet.address, 'tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl');
});

test('validates Signet addresses and rejects mainnet, invalid, and own address', () => {
  const faucetWallet = deriveFaucetWallet(TEST_MNEMONIC);
  const recipient = deriveFaucetWallet(SECOND_MNEMONIC).address;

  assert.equal(validateSignetAddress(recipient, faucetWallet.address).ok, true);
  assert.equal(
    validateSignetAddress('bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu', faucetWallet.address).ok,
    false,
  );
  assert.equal(validateSignetAddress(faucetWallet.address, faucetWallet.address).ok, false);
  assert.equal(validateSignetAddress('not-an-address', faucetWallet.address).ok, false);
  assert.equal(validateSignetAddress('', faucetWallet.address).ok, false);
});

test('builds a signed SegWit payout transaction with change output and exact fee rate', () => {
  const wallet = deriveFaucetWallet(TEST_MNEMONIC);
  const recipient = deriveFaucetWallet(SECOND_MNEMONIC).address;

  const built = buildPayoutTransaction({
    utxos: [
      {
        txid: '11'.repeat(32),
        vout: 0,
        value: 200_000,
        confirmed: true,
        ancestorDepth: 0,
      },
    ],
    toAddress: recipient,
    amountSats: 35_000,
    feeRateSatPerVb: 2,
    wallet,
  });

  assert.match(built.txid, /^[0-9a-f]{64}$/);
  assert.equal(built.changeVout, 1);
  assert.equal(built.changeSats + built.feeSats + 35_000, 200_000);

  const decoded = btc.Transaction.fromRaw(Buffer.from(built.hex, 'hex'));
  assert.equal(decoded.inputsLength, 1);
  assert.equal(decoded.outputsLength, 2);
  assert.equal(decoded.getOutput(0).amount, 35_000n);
  assert.equal(decoded.getOutput(1).amount, BigInt(built.changeSats));
  assert.ok(built.feeSats >= decoded.vsize * 2);
});

test('returns 503 empty when faucet has insufficient balance', async () => {
  const wallet = deriveFaucetWallet(TEST_MNEMONIC);
  const store = new SqlFaucetStore(makeSqlStorage());
  const esplora = {
    async getUtxos() {
      return [{ txid: 'cc'.repeat(32), vout: 0, value: 10_000, confirmed: true }];
    },
    async getFeeRate() {
      return 1;
    },
    async broadcastTx() {
      throw new Error('should not broadcast');
    },
  };
  const service = new FaucetService({ wallet, esplora, store, config: makeConfig() });
  const recipient = deriveFaucetWallet(SECOND_MNEMONIC).address;

  const result = await service.claim({ address: recipient, ip: '198.51.100.1' });
  assert.equal(result.status, 503);
  assert.equal(result.body.error, 'empty');
});

test('chains consecutive claims across unconfirmed change in SQLite without double-spending', async () => {
  const wallet = deriveFaucetWallet(TEST_MNEMONIC);
  const store = new SqlFaucetStore(makeSqlStorage());
  const broadcasted = [];
  const initialUtxos = [{ txid: 'aa'.repeat(32), vout: 0, value: 150_000, confirmed: true }];

  const esplora = {
    async getUtxos() {
      return initialUtxos;
    },
    async getFeeRate() {
      return 1;
    },
    async broadcastTx(hex) {
      const tx = btc.Transaction.fromRaw(Buffer.from(hex, 'hex'));
      broadcasted.push(tx);
      return tx.id;
    },
  };

  let clock = 1_700_000_000_000;
  const service = new FaucetService({
    wallet,
    esplora,
    store,
    config: makeConfig({ rateLimitIpMax: 5 }),
    now: () => clock,
  });

  const recipient1 = deriveFaucetWallet(SECOND_MNEMONIC).address;
  const recipient2 = 'tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx';

  const first = await service.claim({ address: recipient1, ip: '1.2.3.4' });
  assert.equal(first.status, 200);
  assert.equal(first.body.amountSats, 35_000);

  clock += 1000;
  const second = await service.claim({ address: recipient2, ip: '1.2.3.4' });
  assert.equal(second.status, 200);
  assert.notEqual(second.body.txid, first.body.txid);

  const secondTx = broadcasted[1];
  const spentTxid = Buffer.from(secondTx.getInput(0).txid).toString('hex');
  assert.equal(spentTxid, first.body.txid);
  assert.equal(secondTx.getInput(0).index, 1);
});

test('enforces per-IP, per-address, and daily rate limits in SQLite store', async () => {
  const wallet = deriveFaucetWallet(TEST_MNEMONIC);
  const store = new SqlFaucetStore(makeSqlStorage());
  const esplora = {
    async getUtxos() {
      return [{ txid: 'bb'.repeat(32), vout: 0, value: 300_000, confirmed: true }];
    },
    async getFeeRate() {
      return 1;
    },
    async broadcastTx(hex) {
      return btc.Transaction.fromRaw(Buffer.from(hex, 'hex')).id;
    },
  };

  const service = new FaucetService({
    wallet,
    esplora,
    store,
    config: makeConfig({
      rateLimitIpMax: 1,
      rateLimitIpWindowMs: 60_000,
      rateLimitAddressWindowMs: 60_000,
      rateLimitDailyMax: 2,
    }),
  });

  const recipient1 = deriveFaucetWallet(SECOND_MNEMONIC).address;
  const recipient2 = 'tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx';

  const health = await service.getHealth();
  assert.equal(health.depositAddress, wallet.address);
  assert.equal(health.balanceSats, 300_000);
  assert.equal(health.available, true);

  const ok = await service.claim({ address: recipient1, ip: '203.0.113.10' });
  assert.equal(ok.status, 200);

  const sameIp = await service.claim({ address: recipient2, ip: '203.0.113.10' });
  assert.equal(sameIp.status, 429);
  assert.equal(sameIp.body.error, 'rate_limited');

  const sameAddr = await service.claim({ address: recipient1, ip: '203.0.113.11' });
  assert.equal(sameAddr.status, 429);
  assert.equal(sameAddr.body.error, 'address_rate_limited');

  const secondIp = await service.claim({ address: recipient2, ip: '203.0.113.12' });
  assert.equal(secondIp.status, 200);

  // Daily cap (2) reached
  const thirdIp = await service.claim({
    address: 'tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7',
    ip: '203.0.113.13',
  });
  assert.equal(thirdIp.status, 429);
  assert.equal(thirdIp.body.error, 'daily_limit');
});

test('records 5-minute health checks and renders felt-styled status page with QR grid', async () => {
  const wallet = deriveFaucetWallet(TEST_MNEMONIC);
  const store = new SqlFaucetStore(makeSqlStorage());
  let esploraUp = true;
  let balance = 120_000;
  let clock = 1_700_000_000_000;

  const esplora = {
    async getUtxos() {
      if (!esploraUp) throw new Error('network error');
      return [{ txid: 'dd'.repeat(32), vout: 0, value: balance, confirmed: true }];
    },
    async getFeeRate() {
      return 1;
    },
    async broadcastTx() {
      throw new Error('unused');
    },
  };

  const service = new FaucetService({
    wallet,
    esplora,
    store,
    config: makeConfig(),
    now: () => clock,
  });

  await service.getHealth({ record: true });
  clock += 5 * 60 * 1000;
  balance = 5_000;
  await service.getHealth({ record: true });
  clock += 5 * 60 * 1000;
  esploraUp = false;
  await service.getHealth({ record: true });
  clock += 5 * 60 * 1000;
  esploraUp = true;
  balance = 350_000;
  const latest = await service.getHealth({ record: true });

  assert.equal(latest.status, 'up');
  assert.equal(latest.payoutsLeft, 9);
  assert.equal(latest.uptimePct, 50);
  assert.equal(latest.history.length, 36);

  const [n, hex] = buildDepositQrGrid(wallet.address);
  assert.equal(n, 29);
  assert.equal(hex.length, Math.ceil((n * n) / 4));

  const html = renderStatusPage(latest);
  assert.ok(html.includes('Faucet is <span class="state-word up">up.</span>'));
  assert.ok(html.includes('Refill the faucet'));
  assert.ok(html.includes('Copy address'));
  assert.ok(html.includes('<div class="num-balance">'));
  assert.ok(html.includes('.numbers .num-balance { grid-column: 1 / -1; }'));
  assert.ok(html.includes('minmax(max-content, 1fr)'));
  assert.ok(html.includes(wallet.address));
  assert.ok(html.includes(hex));
});
