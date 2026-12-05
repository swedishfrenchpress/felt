#!/usr/bin/env bash
# A rehearsal of a quantum-safe (PQSB) vault with play money, on felt's local
# regtest network. No real bitcoin is involved.
#
#   ./try-on-regtest.sh <address to pay>     for example felt's Receive address on Regtest
#
# It makes a throwaway vault, pays it 50,000 sat from the regtest node, builds
# the vault's spend to the address you gave, broadcasts it and mines a block.
#
# Needs the regtest network (../regtest/regtest.sh up) and the PQSB tools,
# built, in ~/Documents/GitHub/PQSB (or the folder named by PQSB_HOME).
set -euo pipefail

TO=${1:?usage: try-on-regtest.sh <address to pay, starting bcrt1>}
LEVEL=${LEVEL:-72}
HERE=$(cd "$(dirname "$0")" && pwd)
REGTEST="$HERE/../regtest/regtest.sh"
APP="${PQSB_HOME:-$HOME/Documents/GitHub/PQSB}/pqai-btc-everything/implementation-app"
ESPLORA=http://localhost:3000

[ -d "$APP/qsb2" ] || { echo "The PQSB tools are not at $APP." >&2; exit 1; }
curl -fsS "$ESPLORA/blocks/tip/height" >/dev/null || { echo "The regtest network is not running. Start it with ../regtest/regtest.sh up" >&2; exit 1; }

VAULT=$(mktemp -d "${TMPDIR:-/tmp}/felt-pqsb-vault.XXXXXX")
cd "$APP"

echo "1. Making a vault at level $LEVEL (its secrets go in a throwaway folder)."
python3 -m qsb2 p2wsh new "$VAULT/LOCK.json" --network regtest --level "$LEVEL" > "$VAULT/new.txt"
ADDRESS=$(grep -o 'bcrt1[a-z0-9]*' "$VAULT/new.txt" | head -1)
echo "   The vault's address: $ADDRESS"

echo "2. Paying the vault 50,000 sat from the regtest node."
TXID=$("$REGTEST" fund "$ADDRESS" 0.0005 </dev/null)
# The server takes a few seconds to learn of a new transaction.
for _ in $(seq 1 30); do
  curl -fsS "$ESPLORA/tx/$TXID/hex" > "$VAULT/FUND.hex" 2>/dev/null && break
  sleep 1
done
[ -s "$VAULT/FUND.hex" ] || { echo "The server never showed the payment." >&2; exit 1; }
VOUT=$(curl -fsS "$ESPLORA/tx/$TXID" | python3 -c "import json,sys; t=json.load(sys.stdin); print([i for i,o in enumerate(t['vout']) if o.get('scriptpubkey_address')=='$ADDRESS'][0])")
echo "   Paid in transaction $TXID (output $VOUT)."

echo "3. Building the vault's spend to $TO. This is the search; it takes a moment."
python3 -m qsb2 p2wsh spend "$VAULT/LOCK.json" --outpoint "$TXID:$VOUT" --amount 50000 --to "$TO" --fee 2200 --funding "$VAULT/FUND.hex" | tail -2

echo "4. Broadcasting it through the same server felt uses."
SPEND=$(tr -d '\n\r ' < "$VAULT/LOCK.spend.hex" | curl -fsS -X POST --data-binary @- "$ESPLORA/tx")
echo "   Sent: $SPEND"
echo "   felt shows it as Receiving Bitcoin, Pending, within about ten seconds."

echo "5. Press Return to mine a block and confirm it."
read -r _ || true
"$REGTEST" mine 1 </dev/null
echo "Done. 47,800 sat arrived at $TO (50,000 less the 2,200 sat fee)."
rm -rf "$VAULT"
