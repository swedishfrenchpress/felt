# felt Signet Faucet

Lightweight Bitcoin Signet faucet for felt, hosted on Cloudflare Workers with a
SQLite-backed Durable Object (runs on Cloudflare's Workers Free plan).

It derives a standard BIP84 Signet wallet (`m/84'/1'/0'/0/0`), queries public
Signet Esplora servers (`blockstream.info/signet/api`, with
`mempool.space/signet/api` as backup), and dispenses fixed payouts (default
35,000 sats) to valid Signet addresses. All claims serialize through a single
Durable Object so concurrent requests never double-spend the same UTXO.

## Endpoints

- `GET /health` — returns network, `depositAddress`, `payoutSats`, `balanceSats`,
  `utxoCount`, and `available`.
- `POST /claim` — JSON body `{"address":"tb1q..."}`. Returns
  `{"txid":"...","amountSats":35000,"address":"...","feeSats":...}`.

## Deploying to Cloudflare Workers

```bash
cd dev/faucet
npm install
npx wrangler login
npx wrangler deploy
npx wrangler secret put FAUCET_MNEMONIC
```

After deploying and setting `FAUCET_MNEMONIC` (a 12-word BIP39 seed phrase,
stored encrypted in Cloudflare Secrets and never committed to git), check
`GET https://faucet.feltwallet.com/health` for the `depositAddress` (`tb1q...`)
and send Signet coins to fund the faucet.

## Development

```bash
npm install
npm test
```
