const SPENT_OUTPOINT_TTL_MS = 2 * 60 * 60 * 1000; // 2 hours
const PENDING_UTXO_TTL_MS = 2 * 60 * 60 * 1000; // 2 hours
const HEALTH_HISTORY_TTL_MS = 48 * 60 * 60 * 1000; // 48 hours

/**
 * SQLite-backed store compatible with Cloudflare Durable Objects'
 * `ctx.storage.sql` API (exec(query, ...bindings).toArray()).
 */
export class SqlFaucetStore {
  constructor(sql) {
    this.sql = sql;
    this.#initSchema();
  }

  #initSchema() {
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS ip_claims (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        ip TEXT NOT NULL,
        ts INTEGER NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_ip_claims_ip_ts ON ip_claims(ip, ts);

      CREATE TABLE IF NOT EXISTS address_claims (
        address TEXT PRIMARY KEY,
        ts INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS daily_claims (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        ts INTEGER NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_daily_claims_ts ON daily_claims(ts);

      CREATE TABLE IF NOT EXISTS spent_outpoints (
        outpoint TEXT PRIMARY KEY,
        ts INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS pending_utxos (
        outpoint TEXT PRIMARY KEY,
        txid TEXT NOT NULL,
        vout INTEGER NOT NULL,
        value INTEGER NOT NULL,
        ancestor_depth INTEGER NOT NULL,
        created_at INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS health_checks (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        ts INTEGER NOT NULL,
        status TEXT NOT NULL,
        balance_sats INTEGER,
        latency_ms INTEGER
      );
      CREATE INDEX IF NOT EXISTS idx_health_checks_ts ON health_checks(ts);
    `);
  }

  prune(now, { ipWindowMs, addressWindowMs }) {
    const dayAgo = now - 24 * 60 * 60 * 1000;
    this.sql.exec('DELETE FROM daily_claims WHERE ts <= ?', dayAgo);
    this.sql.exec('DELETE FROM ip_claims WHERE ts <= ?', now - ipWindowMs);
    this.sql.exec('DELETE FROM address_claims WHERE ts <= ?', now - addressWindowMs);
    this.sql.exec('DELETE FROM spent_outpoints WHERE ts <= ?', now - SPENT_OUTPOINT_TTL_MS);
    this.sql.exec('DELETE FROM pending_utxos WHERE created_at <= ?', now - PENDING_UTXO_TTL_MS);
  }

  recordHealthCheck({ ts, status, balanceSats, latencyMs }) {
    this.sql.exec(
      'INSERT INTO health_checks (ts, status, balance_sats, latency_ms) VALUES (?, ?, ?, ?)',
      ts,
      status,
      balanceSats ?? null,
      latencyMs ?? null,
    );
    this.sql.exec('DELETE FROM health_checks WHERE ts <= ?', ts - HEALTH_HISTORY_TTL_MS);
  }

  getHealthHistory({ now, windowMs = 24 * 60 * 60 * 1000, buckets = 36 }) {
    const start = now - windowMs;
    const rows = this.sql
      .exec('SELECT ts, status, balance_sats, latency_ms FROM health_checks WHERE ts > ? ORDER BY ts ASC', start)
      .toArray();

    const bucketMs = windowMs / buckets;
    const cells = Array.from({ length: buckets }, (_, index) => ({
      startTs: Math.round(start + index * bucketMs),
      endTs: Math.round(start + (index + 1) * bucketMs),
      status: 'idle',
      checks: 0,
    }));

    let totalChecks = 0;
    let upChecks = 0;

    for (const row of rows) {
      const ts = Number(row.ts);
      const status = String(row.status);
      totalChecks += 1;
      if (status === 'up') upChecks += 1;

      const idx = Math.min(buckets - 1, Math.max(0, Math.floor((ts - start) / bucketMs)));
      const cell = cells[idx];
      cell.checks += 1;
      // Worst status wins within a bucket so brief outages stay visible.
      if (status === 'down') {
        cell.status = 'down';
      } else if (status === 'empty' && cell.status !== 'down') {
        cell.status = 'empty';
      } else if (status === 'up' && cell.status === 'idle') {
        cell.status = 'up';
      }
    }

    const uptimePct = totalChecks > 0 ? Math.round((upChecks / totalChecks) * 1000) / 10 : null;
    return {
      totalChecks,
      uptimePct,
      cells,
    };
  }

  checkRateLimit({ ip, address, now, ipMax, ipWindowMs, addressWindowMs, dailyMax }) {
    this.prune(now, { ipWindowMs, addressWindowMs });

    const dailyRows = this.sql
      .exec('SELECT ts FROM daily_claims ORDER BY ts ASC')
      .toArray();
    if (dailyRows.length >= dailyMax) {
      const oldest = Number(dailyRows[0].ts);
      const retryAfterSeconds = Math.max(
        60,
        Math.ceil((oldest + 24 * 60 * 60 * 1000 - now) / 1000),
      );
      return {
        ok: false,
        error: 'daily_limit',
        message: 'Daily faucet limit reached. Try again later.',
        retryAfterSeconds,
      };
    }

    const addrKey = address.toLowerCase();
    const addrRows = this.sql
      .exec('SELECT ts FROM address_claims WHERE address = ?', addrKey)
      .toArray();
    if (addrRows.length > 0) {
      const lastTs = Number(addrRows[0].ts);
      if (now - lastTs < addressWindowMs) {
        const retryAfterSeconds = Math.max(
          1,
          Math.ceil((lastTs + addressWindowMs - now) / 1000),
        );
        return {
          ok: false,
          error: 'address_rate_limited',
          message: 'This address already received test bitcoin recently.',
          retryAfterSeconds,
        };
      }
    }

    const ipRows = this.sql
      .exec('SELECT ts FROM ip_claims WHERE ip = ? ORDER BY ts ASC', ip)
      .toArray();
    if (ipRows.length >= ipMax) {
      const oldest = Number(ipRows[0].ts);
      const retryAfterSeconds = Math.max(
        1,
        Math.ceil((oldest + ipWindowMs - now) / 1000),
      );
      return {
        ok: false,
        error: 'rate_limited',
        message: 'You already requested Signet bitcoin recently. Try again later.',
        retryAfterSeconds,
      };
    }

    return { ok: true };
  }

  reconcileUtxos(esploraUtxos) {
    const spentRows = this.sql.exec('SELECT outpoint FROM spent_outpoints').toArray();
    const spentSet = new Set(spentRows.map((r) => String(r.outpoint)));

    const pendingRows = this.sql
      .exec('SELECT outpoint, txid, vout, value, ancestor_depth FROM pending_utxos')
      .toArray();
    const pendingByKey = new Map(
      pendingRows.map((r) => [
        String(r.outpoint),
        {
          txid: String(r.txid),
          vout: Number(r.vout),
          value: Number(r.value),
          ancestorDepth: Number(r.ancestor_depth),
        },
      ]),
    );

    const esploraKeys = new Set(esploraUtxos.map((u) => `${u.txid}:${u.vout}`));
    const result = [];

    for (const utxo of esploraUtxos) {
      const key = `${utxo.txid}:${utxo.vout}`;
      if (spentSet.has(key)) continue;
      const pendingMatch = pendingByKey.get(key);
      result.push({
        txid: utxo.txid,
        vout: utxo.vout,
        value: utxo.value,
        confirmed: utxo.confirmed,
        ancestorDepth: utxo.confirmed ? 0 : (pendingMatch?.ancestorDepth ?? 1),
      });
    }

    for (const [key, pending] of pendingByKey.entries()) {
      if (spentSet.has(key)) continue;
      if (esploraKeys.has(key)) continue;
      result.push({
        txid: pending.txid,
        vout: pending.vout,
        value: pending.value,
        confirmed: false,
        ancestorDepth: pending.ancestorDepth,
      });
    }

    const confirmedKeys = esploraUtxos
      .filter((u) => u.confirmed)
      .map((u) => `${u.txid}:${u.vout}`);
    for (const key of confirmedKeys) {
      if (pendingByKey.has(key)) {
        this.sql.exec('DELETE FROM pending_utxos WHERE outpoint = ?', key);
      }
    }

    return result;
  }

  recordClaim({ ip, address, now, spentOutpoints, changeUtxo }) {
    const addrKey = address.toLowerCase();
    this.sql.exec(
      'INSERT INTO address_claims (address, ts) VALUES (?, ?) ON CONFLICT(address) DO UPDATE SET ts = excluded.ts',
      addrKey,
      now,
    );
    this.sql.exec('INSERT INTO ip_claims (ip, ts) VALUES (?, ?)', ip, now);
    this.sql.exec('INSERT INTO daily_claims (ts) VALUES (?)', now);

    for (const key of spentOutpoints) {
      this.sql.exec(
        'INSERT INTO spent_outpoints (outpoint, ts) VALUES (?, ?) ON CONFLICT(outpoint) DO UPDATE SET ts = excluded.ts',
        key,
        now,
      );
      this.sql.exec('DELETE FROM pending_utxos WHERE outpoint = ?', key);
    }

    if (changeUtxo) {
      const key = `${changeUtxo.txid}:${changeUtxo.vout}`;
      this.sql.exec(
        `INSERT INTO pending_utxos (outpoint, txid, vout, value, ancestor_depth, created_at)
         VALUES (?, ?, ?, ?, ?, ?)
         ON CONFLICT(outpoint) DO UPDATE SET
           value = excluded.value,
           ancestor_depth = excluded.ancestor_depth,
           created_at = excluded.created_at`,
        key,
        changeUtxo.txid,
        changeUtxo.vout,
        changeUtxo.value,
        changeUtxo.ancestorDepth,
        now,
      );
    }
  }
}
