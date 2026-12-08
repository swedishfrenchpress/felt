# Testing felt's Trezor Quantum Vault on macOS (USB-C)

This harness lets you plug a **Trezor Safe 3** or **Trezor Model T** into your Mac over USB-C and test the exact same deterministic SLIP-0011 `CipherKeyValue` vault derivation used by the Android app (`TrezorVaultSpec.kt`).

## Quick start (with `uv`)

`felt-trezor-vault.py` uses inline PEP 723 metadata, so `uv` pulls `trezorlib` automatically without modifying your system Python. On first run it builds the tiny `vault-cli` Swift bridge against `ios/VaultKit` (uses Apple Silicon hardware SHA-256).

### 1. Offline check (no Trezor needed)

```sh
uv run dev/trezor/felt-trezor-vault.py self-test
```

### 2. Detect your plugged-in Trezor Safe 3 or Model T

```sh
uv run dev/trezor/felt-trezor-vault.py info
```

### 3. Derive a watch-only Quantum Vault address

```sh
uv run dev/trezor/felt-trezor-vault.py address --network regtest --index 0 --level 72
```

Your Trezor displays `felt Quantum Vault #0 (regtest)` (or `felt Quantum Vault #0` on mainnet). Tap **Confirm** on the device.

> **Cross-platform check:** Plug the same Trezor into an Android phone running felt on the same network/index/level — both produce the exact same `bc1q` / `bcrt1q` vault address, and either device can unlock it.

### 4. End-to-end regtest unlock

With felt's local regtest running (`dev/regtest/regtest.sh`):

1. Fund the vault address printed in step 3 and mine 1 block.
2. Unlock, search, and broadcast back to a wallet address:

```sh
uv run dev/trezor/felt-trezor-vault.py unlock \
  --network regtest \
  --index 0 \
  --level 72 \
  --to <YOUR_REGTEST_ADDRESS> \
  --broadcast
```

## Shared derivation spec

- **BIP-32 hardened path:** `m/10016'/<coin>'/<index>'` (`0'` on mainnet, `1'` on signet/regtest)
- **Trezor `CipherKeyValue` prompt key:** `felt Quantum Vault #<index>` (mainnet) or `felt Quantum Vault #<index> (<network>)`
- **Trezor `CipherKeyValue` input value:** `SHA-256("felt quantum vault trezor v1/<network>/<index>")`
- **Flags:** `encrypt=true`, `ask_on_encrypt=true`, `ask_on_decrypt=true`
- **Output:** 32 deterministic bytes passed directly to `Vault(entropy:level:network:)`
