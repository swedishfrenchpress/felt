#!/usr/bin/env python3
# /// script
# requires-python = ">=3.10"
# dependencies = [
#   "trezor>=0.20.2",
# ]
# ///
"""
felt Trezor Quantum Vault CLI (macOS USB-C test harness).

Talks to a real Trezor Safe 3 (T2B1) or Trezor Model T (T2T1) over USB-C using
SLIP-0011 CipherKeyValue with the exact same derivation spec as felt's Android
app (`TrezorVaultSpec.kt`), then invokes felt's native VaultKit engine to
derive the watch-only vault address or search for and broadcast the spend.

Run with uv (installs trezorlib automatically in an isolated environment):
    uv run dev/trezor/felt-trezor-vault.py info
    uv run dev/trezor/felt-trezor-vault.py address --network regtest --index 0 --level 72
    uv run dev/trezor/felt-trezor-vault.py unlock --network regtest --index 0 --level 72 --to bcrt1q... --broadcast
    uv run dev/trezor/felt-trezor-vault.py self-test
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import os
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

HARDENED = 0x80000000
PURPOSE = 10016
VALUE_DOMAIN = "felt quantum vault trezor v1"

DEFAULT_ESPLORA = {
    "bitcoin": "https://blockstream.info/api",
    "signet": "https://mempool.space/signet/api",
    "regtest": "http://localhost:3000",
}

REPO_ROOT = Path(__file__).resolve().parents[2]
CLI_PACKAGE_DIR = REPO_ROOT / "dev" / "trezor" / "vault-cli"


# ---------------------------------------------------------------------------
# Spec: MUST match Android `TrezorVaultSpec.kt` byte-for-byte
# ---------------------------------------------------------------------------


def vault_coin_type(network: str) -> int:
    if network == "bitcoin":
        return 0
    if network in ("signet", "regtest"):
        return 1
    raise ValueError(f"Unsupported network: {network}")


def vault_bip32_path(network: str, index: int) -> list[int]:
    if index < 0:
        raise ValueError("Vault index must be non-negative")
    return [
        HARDENED | PURPOSE,
        HARDENED | vault_coin_type(network),
        HARDENED | index,
    ]


def vault_display_key(network: str, index: int) -> str:
    if index < 0:
        raise ValueError("Vault index must be non-negative")
    if network == "bitcoin":
        return f"felt Quantum Vault #{index}"
    return f"felt Quantum Vault #{index} ({network})"


def vault_input_value(network: str, index: int) -> bytes:
    if index < 0:
        raise ValueError("Vault index must be non-negative")
    preimage = f"{VALUE_DOMAIN}/{network}/{index}".encode("utf-8")
    return hashlib.sha256(preimage).digest()


# ---------------------------------------------------------------------------
# Trezor USB-C interaction via trezorlib
# ---------------------------------------------------------------------------


APP_NAME = "felt"


def _import_trezorlib() -> tuple[Any, Any, Any, Any]:
    """trezorlib 0.20 and later: a client per device, and a session per wallet."""
    try:
        from trezorlib import misc as trezor_misc
        from trezorlib.client import get_default_client, get_default_session
        from trezorlib.transport import enumerate_devices
    except ImportError as exc:
        raise SystemExit(
            "trezorlib 0.20 or later is required to talk to a Trezor over USB.\n"
            "Run via: uv run dev/trezor/felt-trezor-vault.py <command>"
        ) from exc
    return enumerate_devices, get_default_client, get_default_session, trezor_misc


def _on_button(_request: Any) -> None:
    print("Look at your Trezor.", file=sys.stderr)


def _no_host_pin(_request: Any) -> str:
    raise SystemExit(
        "This Trezor asks for its PIN on the computer, which this tool does not do. "
        "Use a Safe 3 or a Model T, which take the PIN on the device."
    )


def _open_client(get_default_client: Any, transport: Any) -> Any:
    return get_default_client(
        APP_NAME,
        transport,
        button_callback=_on_button,
        pin_callback=_no_host_pin,
    )


def derive_entropy_from_trezor(network: str, index: int) -> tuple[bytes, str]:
    enumerate_devices, get_default_client, get_default_session, trezor_misc = _import_trezorlib()
    devices = list(enumerate_devices())
    if not devices:
        raise SystemExit(
            "No Trezor detected over USB. Plug in your Trezor Safe 3 or Model T and try again."
        )

    client = _open_client(get_default_client, devices[0])
    features = client.features
    if getattr(features, "bootloader_mode", False):
        raise SystemExit(
            "Trezor is in bootloader mode. Unplug and reconnect it normally."
        )
    if not getattr(features, "initialized", False):
        raise SystemExit("Trezor is not initialized. Set it up before using it.")

    model_name = (
        getattr(features, "internal_model", None)
        or getattr(features, "model", None)
        or "Trezor"
    )
    label = getattr(features, "label", None) or ""
    device_desc = f"{model_name} ({label})" if label else str(model_name)

    path = vault_bip32_path(network, index)
    key = vault_display_key(network, index)
    value = vault_input_value(network, index)

    print(f"Connected to {device_desc}.", file=sys.stderr)
    print(f"Confirm on your Trezor: {key}", file=sys.stderr)

    # Asks for the PIN, and for the passphrase if one is switched on, on the device.
    session = get_default_session(client)
    try:
        ciphered = trezor_misc.encrypt_keyvalue(
            session,
            n=path,
            key=key,
            value=value,
            ask_on_encrypt=True,
            ask_on_decrypt=True,
        )
    finally:
        session.close()
    if len(ciphered) != 32:
        raise SystemExit(f"Unexpected entropy length from Trezor: {len(ciphered)} bytes")
    return bytes(ciphered), device_desc


# ---------------------------------------------------------------------------
# VaultKit Swift CLI bridge
# ---------------------------------------------------------------------------


def ensure_vault_cli_binary() -> Path:
    bin_path = CLI_PACKAGE_DIR / ".build" / "release" / "felt-vault-cli"
    if bin_path.exists():
        return bin_path
    print("Building felt-vault-cli (first run only)...", file=sys.stderr)
    subprocess.run(
        ["swift", "build", "-c", "release", "--package-path", str(CLI_PACKAGE_DIR)],
        check=True,
    )
    if not bin_path.exists():
        raise SystemExit(f"Expected binary not found at {bin_path}")
    return bin_path


def run_vault_cli(args: list[str], entropy: bytes) -> dict[str, Any]:
    binary = ensure_vault_cli_binary()
    proc = subprocess.run(
        [str(binary), *args],
        input=entropy.hex().encode("ascii"),
        stdout=subprocess.PIPE,
        check=True,
    )
    return json.loads(proc.stdout.decode("utf-8"))


# ---------------------------------------------------------------------------
# Esplora helpers (for regtest / signet / mainnet testing)
# ---------------------------------------------------------------------------


def esplora_get_json(base_url: str, path: str) -> Any:
    url = base_url.rstrip("/") + path
    with urllib.request.urlopen(url, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))


def esplora_broadcast(base_url: str, raw_hex: str) -> str:
    url = base_url.rstrip("/") + "/tx"
    req = urllib.request.Request(
        url,
        data=raw_hex.encode("ascii"),
        method="POST",
        headers={"Content-Type": "text/plain"},
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            return resp.read().decode("utf-8").strip()
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        raise SystemExit(f"Broadcast failed ({exc.code}): {body}") from exc


def find_vault_utxo(base_url: str, address: str) -> dict[str, Any]:
    utxos = esplora_get_json(base_url, f"/address/{address}/utxo")
    if not utxos:
        raise SystemExit(f"No UTXOs found at {address} on {base_url}.")
    if len(utxos) > 1:
        raise SystemExit(
            f"Warning: {len(utxos)} UTXOs found at {address}. A quantum vault is single-use; pass --txid/--vout/--amount explicitly."
        )
    utxo = utxos[0]
    if not utxo.get("status", {}).get("confirmed", False):
        raise SystemExit(
            f"Funding UTXO {utxo['txid']}:{utxo['vout']} is not confirmed yet. Wait for 1 block."
        )
    return utxo


# ---------------------------------------------------------------------------
# CLI commands
# ---------------------------------------------------------------------------


def cmd_info(_args: argparse.Namespace) -> None:
    enumerate_devices, get_default_client, _, _ = _import_trezorlib()
    devices = list(enumerate_devices())
    if not devices:
        print("No Trezor devices connected over USB.")
        return
    for idx, transport in enumerate(devices):
        f = _open_client(get_default_client, transport).features
        print(
            json.dumps(
                {
                    "index": idx,
                    "path": transport.get_path(),
                    "model": getattr(f, "model", None),
                    "internal_model": getattr(f, "internal_model", None),
                    "label": getattr(f, "label", None),
                    "firmware": f"{f.major_version}.{f.minor_version}.{f.patch_version}",
                    "initialized": getattr(f, "initialized", None),
                    "unlocked": getattr(f, "unlocked", None),
                    "pin_protection": getattr(f, "pin_protection", None),
                    "passphrase_protection": getattr(f, "passphrase_protection", None),
                    "bootloader_mode": getattr(f, "bootloader_mode", None),
                },
                indent=2,
            )
        )


def _obtain_entropy(args: argparse.Namespace) -> tuple[bytes, str]:
    if getattr(args, "mock_entropy_hex", None):
        raw = bytes.fromhex(args.mock_entropy_hex)
        if len(raw) != 32:
            raise SystemExit("--mock-entropy-hex must be 64 hex chars (32 bytes)")
        return raw, "mock"
    return derive_entropy_from_trezor(args.network, args.index)


def cmd_address(args: argparse.Namespace) -> None:
    entropy, device = _obtain_entropy(args)
    try:
        cli_args = [
            "address",
            "--network",
            args.network,
            "--level",
            str(args.level),
        ]
        if args.to:
            cli_args += ["--to", args.to]
        result = run_vault_cli(cli_args, entropy)
    finally:
        # Best-effort drop reference immediately.
        del entropy
    result["device"] = device
    result["vaultIndex"] = args.index
    result["bip32Path"] = f"m/{PURPOSE}'/{vault_coin_type(args.network)}'/{args.index}'"
    result["trezorPromptKey"] = vault_display_key(args.network, args.index)
    print(json.dumps(result, indent=2))


def cmd_unlock(args: argparse.Namespace) -> None:
    esplora = args.esplora or DEFAULT_ESPLORA[args.network]
    entropy, device = _obtain_entropy(args)
    try:
        addr_info = run_vault_cli(
            ["address", "--network", args.network, "--level", str(args.level), "--to", args.to],
            entropy,
        )
        address = addr_info["address"]
        vsize = int(addr_info["spendVirtualSize"])
        print(f"Vault address ({device}): {address}", file=sys.stderr)

        if args.txid is not None and args.vout is not None and args.amount is not None:
            txid, vout, amount = args.txid, args.vout, args.amount
        else:
            utxo = find_vault_utxo(esplora, address)
            txid = utxo["txid"]
            vout = int(utxo["vout"])
            amount = int(utxo["value"])
            print(f"Found confirmed coin: {txid}:{vout} ({amount} sat)", file=sys.stderr)

        fee = args.fee if args.fee is not None else math.ceil(max(args.fee_rate, 2.0) * vsize)
        spend = run_vault_cli(
            [
                "spend",
                "--network",
                args.network,
                "--level",
                str(args.level),
                "--txid",
                txid,
                "--vout",
                str(vout),
                "--amount",
                str(amount),
                "--to",
                args.to,
                "--fee",
                str(fee),
            ],
            entropy,
        )
    finally:
        del entropy

    spend["vaultAddress"] = address
    spend["device"] = device
    if args.broadcast:
        broadcast_txid = esplora_broadcast(esplora, spend["rawTransactionHex"])
        spend["broadcastTxid"] = broadcast_txid
        print(f"Broadcasted spend txid: {broadcast_txid}", file=sys.stderr)
    print(json.dumps(spend, indent=2))


def cmd_self_test(_args: argparse.Namespace) -> None:
    """Offline vector & spend check (no physical Trezor required)."""
    assert vault_bip32_path("bitcoin", 0) == [0x80002720, 0x80000000, 0x80000000]
    assert vault_bip32_path("regtest", 3) == [0x80002720, 0x80000001, 0x80000003]
    assert vault_display_key("bitcoin", 0) == "felt Quantum Vault #0"
    assert vault_display_key("regtest", 0) == "felt Quantum Vault #0 (regtest)"
    assert len(vault_input_value("regtest", 0)) == 32

    # Deterministic mock entropy simulating a CipheredKeyValue output.
    mock_entropy = hashlib.sha256(b"felt-trezor-self-test-entropy").digest()
    addr_info = run_vault_cli(
        ["address", "--network", "regtest", "--level", "64"],
        mock_entropy,
    )
    assert addr_info["address"].startswith("bcrt1q"), f"Bad address: {addr_info}"
    assert len(addr_info["scriptPubKey"]) == 68, f"Expected P2WSH scriptPubKey: {addr_info}"

    # Build and verify a complete Level 64 PQSB spend (fast, ~57k tries, <10 ms).
    spend = run_vault_cli(
        [
            "spend",
            "--network",
            "regtest",
            "--level",
            "64",
            "--txid",
            "11" * 32,
            "--vout",
            "0",
            "--amount",
            "50000",
            "--to",
            "bcrt1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080",
            "--fee",
            "2500",
        ],
        mock_entropy,
    )
    assert spend["amountPaid"] == 47500
    assert spend["arrangements"] == 120
    assert len(spend["rawTransactionHex"]) > 2000

    print(
        json.dumps(
            {
                "status": "ok",
                "regtestLevel64Address": addr_info["address"],
                "hardwareSHA256": addr_info["hardwareSHA256"],
                "spendTxid": spend["txid"],
                "spendVirtualSize": spend["virtualSize"],
                "spendTries": spend["tries"],
            },
            indent=2,
        )
    )


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Test harness for unlocking felt's Quantum Vault with a USB-C Trezor."
    )
    sub = parser.add_subparsers(dest="command", required=True)

    sub.add_parser("info", help="List connected USB-C Trezor devices.")

    p_addr = sub.add_parser("address", help="Derive a watch-only Quantum Vault address from your Trezor.")
    p_addr.add_argument("--network", choices=["bitcoin", "signet", "regtest"], default="regtest")
    p_addr.add_argument("--index", type=int, default=0)
    p_addr.add_argument("--level", type=int, choices=[64, 72, 80], default=72)
    p_addr.add_argument("--to", help="Optional destination address for exact spend vsize estimate.")
    p_addr.add_argument("--mock-entropy-hex", help="Skip USB Trezor and use 64 hex chars of test entropy.")

    p_unlock = sub.add_parser("unlock", help="Unlock and search/spend a Trezor-locked Quantum Vault.")
    p_unlock.add_argument("--network", choices=["bitcoin", "signet", "regtest"], default="regtest")
    p_unlock.add_argument("--index", type=int, default=0)
    p_unlock.add_argument("--level", type=int, choices=[64, 72, 80], default=72)
    p_unlock.add_argument("--to", required=True, help="Destination Bitcoin address.")
    p_unlock.add_argument("--txid", help="Funding transaction ID (auto-fetched via Esplora if omitted).")
    p_unlock.add_argument("--vout", type=int, help="Funding output index.")
    p_unlock.add_argument("--amount", type=int, help="Funding output amount in satoshis.")
    p_unlock.add_argument("--fee", type=int, help="Exact spend fee in satoshis.")
    p_unlock.add_argument("--fee-rate", type=float, default=2.0, help="Fee rate in sat/vB (minimum 2.0).")
    p_unlock.add_argument("--esplora", help="Custom Esplora base URL.")
    p_unlock.add_argument("--broadcast", action="store_true", help="Broadcast the finished spend via Esplora.")
    p_unlock.add_argument("--mock-entropy-hex", help="Skip USB Trezor and use 64 hex chars of test entropy.")

    sub.add_parser("self-test", help="Run an offline end-to-end derivation and spend check without a Trezor.")

    args = parser.parse_args()
    dispatch = {
        "info": cmd_info,
        "address": cmd_address,
        "unlock": cmd_unlock,
        "self-test": cmd_self_test,
    }
    dispatch[args.command](args)


if __name__ == "__main__":
    main()
