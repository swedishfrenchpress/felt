#!/usr/bin/env bash
# Drives the local regtest network in docker-compose.yml.
#
#   ./regtest.sh up                  start the network and mine spendable coins
#   ./regtest.sh fund <address> [btc]  pay an address (default 0.001 BTC), unconfirmed
#   ./regtest.sh mine [blocks]       mine blocks (default 1), confirming what is pending
#   ./regtest.sh height              print the chain height the Esplora server sees
#   ./regtest.sh down                stop the network and delete its chain
set -euo pipefail
cd "$(dirname "$0")"

ESPLORA=http://localhost:3000

cli() {
  docker compose exec -T bitcoin bitcoin-cli -regtest -rpcuser=felt -rpcpassword=felt "$@"
}

wait_for_esplora() {
  local want
  want=$(cli getblockcount)
  for _ in $(seq 1 60); do
    if [ "$(curl -fsS "$ESPLORA/blocks/tip/height" 2>/dev/null || true)" = "$want" ]; then
      return 0
    fi
    sleep 1
  done
  echo "The Esplora server did not catch up to block $want." >&2
  return 1
}

case "${1:-}" in
  up)
    docker compose up -d
    for _ in $(seq 1 60); do
      cli getblockchaininfo >/dev/null 2>&1 && break
      sleep 1
    done
    cli loadwallet dev >/dev/null 2>&1 || cli createwallet dev >/dev/null 2>&1 || true
    if [ "$(cli getblockcount)" -lt 101 ]; then
      cli generatetoaddress 101 "$(cli getnewaddress)" >/dev/null
    fi
    wait_for_esplora
    echo "Regtest is up at block $(cli getblockcount). Esplora: $ESPLORA"
    ;;
  fund)
    address=${2:?usage: regtest.sh fund <address> [btc]}
    cli sendtoaddress "$address" "${3:-0.001}"
    ;;
  mine)
    cli generatetoaddress "${2:-1}" "$(cli getnewaddress)" >/dev/null
    wait_for_esplora
    echo "Now at block $(cli getblockcount)."
    ;;
  height)
    curl -fsS "$ESPLORA/blocks/tip/height"; echo
    ;;
  down)
    docker compose down -v
    ;;
  *)
    sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'
    exit 1
    ;;
esac
