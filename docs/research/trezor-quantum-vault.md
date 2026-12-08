# Research: Unlocking and Signing felt's Quantum Vault with a Trezor

Date: 8 December 2026
Branch: `t3/research-trezor-vault-unlock`

## Executive summary

**Is it possible, or is it too nuts?** It is genuinely possible, not crazy at all, with two clear answers depending on whether you require **stock Trezor firmware today** or are willing to target **custom firmware / Trezor's loadable app platform**:

1. **Connectivity (USB vs. Bluetooth on a phone):**
   - **Plugging a Trezor into an iPhone over USB-C does not work.** iOS blocks direct USB HID/WebUSB access for non-MFi accessories. A USB-C cable between a Trezor and an iPhone 15+ only supplies power.
   - **Connecting a Trezor to an iPhone over Bluetooth (BLE) works, specifically with Trezor Safe 7.** Safe 7 (codename `T3W1`) is the only Trezor with Bluetooth (BLE 5.0+), using the open-source **Trezor Host Protocol (THP)** (Noise XX + CPace + pairing credentials). Older models (Safe 5, Safe 3, Model T, Model One) have no Bluetooth and are watch-only on iOS.
   - **On Android (currently paused in felt), USB-C works natively** with every Trezor model via Android's USB Host API, and BLE works with Safe 7.

2. **Unlocking / signing the vault:**
   - **Works today on 100% stock Trezor firmware (Option 1 — Hardware Vault Unlocker via `CipherKeyValue`):** The Trezor acts as the cold root custodian of the vault's 32-byte `entropy` using SLIP-0011 (`CipherKeyValue`). While bitcoin sits in the vault, the phone holds **zero secrets** and cannot open it. To unlock, you connect the Trezor (BLE on iPhone Safe 7, or USB-C on Android), tap Confirm on the Trezor screen, and the Trezor deterministically releases the 32-byte vault entropy into the phone's RAM so `VaultKit` can run the SHA-256 search at full phone speed and broadcast the single-use spend. Works on both Universal and Bitcoin-only stock firmware, requires no extra backups beyond the Trezor seed, and preserves post-quantum root derivation. *Trade-off:* during the unlock moment the phone sees the vault's secrets and chooses the destination address without Trezor screen verification of the destination.
   - **Does NOT work on stock firmware (Option 2 — Stock `SignTx` on `ordinaryKey`):** Trezor's stock Bitcoin signer cannot sign arbitrary 1,985-byte P2WSH scripts with 9 `OP_CODESEPARATOR` instructions, and cannot be tricked into signing the trailing `ordinaryKey` as a fake P2WPKH input.
   - **The "holy grail" (Option 3 — Split-Search Hardware Signing, needs Trezor `extapp` or custom firmware):** The Trezor gives the phone only the public `witnessScript` (1,985 bytes) plus the **top 48 bits** of each of the 79 secret scalars (474 bytes), keeping 208 secret bits per scalar inside the Trezor. The iPhone runs the 14.5M / 3.7B search at 38M tries/s, hands back the single winning nonce `(sequenceIndex, locktime)`, and the Trezor verifies the destination address on its own touchscreen, checks the single nonce in ~165 ms, and returns the finished witness. Full hardware-wallet destination verification + full phone search speed.
   - **Full on-device search on Trezor (Option 4 — needs custom firmware / `extapp`):** Feasible for Level 72 (~45–95 s on Safe 7's 160 MHz STM32U5G hardware SHA-256 peripheral), impractical for Level 80 (~3.5–7 hours on a 330 mAh battery). Strictly dominated by Option 3.

---

## 1. Phone connectivity: USB-C vs. Bluetooth

| Connection | iPhone (iOS) | Android | Supported Trezors |
|---|---|---|---|
| **USB-C wired** | **No** (power/charging only; iOS blocks USB HID / WebUSB without MFi) | **Yes** (native `android.hardware.usb`) | Android: all models (Model One, Model T, Safe 3, Safe 5, Safe 7) |
| **Bluetooth (BLE 5.0+)** | **Yes** (native `CoreBluetooth` + THP) | **Yes** (`BluetoothGatt` + THP) | **Trezor Safe 7 only** (`T3W1`) |

### Trezor Host Protocol (THP) over BLE
Verified against `trezor/trezor-firmware` (`docs/common/thp/specification.md`):
- **Transport:** BLE 5.0+ (BLE 4.x rejected), Secure Simple Pairing with Numeric Comparison, LE Privacy enabled by default (rotating resolvable addresses), 244-byte BLE packets.
- **Framing & Security:** Channel multiplexing, segmentation, Alternating Bit Protocol (ABP) with ACKs, **Noise XX** encrypted channel, **CPace** pairing (QR / NFC / Code Entry), and persistent **pairing credentials** (can be stored in the iOS Keychain so reconnecting does not re-pair every time).
- **Third-party native iOS integration:** THP is completely open-source and implemented in Rust inside `trezor-firmware` (and community FFI wrappers like `hw-core`). A native SwiftUI app like felt can talk directly to a Trezor Safe 7 over `CoreBluetooth` without routing through Trezor Suite.

### Note on Trezor Safe 7's "quantum-ready" marketing
Trezor markets the Safe 7 as "quantum-ready". Specifically:
- Its immutable **boardloader** verifies bootloader/firmware updates with **SLH-DSA-128** (SPHINCS+, hash-based, stateless).
- Its **device attestation** uses **ML-DSA-44** (Dilithium).
- This means the Safe 7 can safely accept future post-quantum firmware updates. It does **not** mean stock Safe 7 firmware can natively sign Espresso PQSB Bitcoin vaults today.

---

## 2. How felt's Quantum Vault works (relevant constraints)

From `docs/product/VAULT.md` and `ios/VaultKit`:
- **Lock:** P2WSH output (`OP_0 <sha256(witnessScript)>`). The `witnessScript` is **1,985 bytes** and **201 non-push opcodes** (right at Bitcoin's `MAX_OPS_PER_SCRIPT = 201` consensus ceiling).
- **Secrets:** Everything derives deterministically from 32 bytes of `entropy` via HKDF-SHA256 (`VaultKit/Derivation.swift`):
  - 79 secret scalars `s_0 ... s_78` (uniformly placed in separated cells across `(L, q/2 - L)`), each producing a 60-byte ECDSA opening `(r, s_k)` and a 20-byte `HASH160` commitment embedded in the script.
  - 1 `ordinarySecretKey` whose 33-byte `ordinaryPublicKey` sits at the end of the script (`<ordinaryKey> OP_CHECKSIG`).
- **Spend search:** Varies `nLockTime` (2^29 values) and `nSequence` (2^31 values) to find a transaction whose 10 BIP-143 sighash digests (`z_0 ... z_9`, separated by 9 `OP_CODESEPARATOR`s) satisfy `|2(z_{i+1} - z_i) ± s_k| ∈ range[i]` for 9 distinct entries, matching the 4-pin pool rule and leaving the minimum 120 arrangements:
  - **Level 72:** ~14.5M tries on average (<1 s on iPhone; ~38M tries/s across 6 ARM cores).
  - **Level 80:** ~3.7B tries on average (~1.5 min on iPhone).
- **Ordinary signature:** Computed **once**, *after* the search finds the winning nonce, over `digests[9]` (the BIP-143 sighash whose `scriptCode` is the 37 bytes after the 9th `OP_CODESEPARATOR`: `OP_CHECKSIGVERIFY OP_CHECKSIGVERIFY <33B ordinaryKey> OP_CHECKSIG`).
- **Single-use:** Every vault is funded once and drained in one spend. Never reused.

---

## 3. Four possible Trezor integration architectures

### Option 1: Trezor as Hardware Vault Unlocker (`CipherKeyValue` / SLIP-0011) — **WORKS TODAY ON STOCK FIRMWARE**

Instead of deriving the vault's 32-byte `entropy` from felt's hot 12-word phone seed (`VaultManager.entropy`), felt delegates vault entropy derivation to the Trezor using its built-in `CipherKeyValue` protobuf message (SLIP-0011).

**Verified directly in `trezor/trezor-firmware`:**
- `core/src/apps/workflow_handlers.py` (line 115): `MessageType.CipherKeyValue` is registered **above** `if not utils.BITCOIN_ONLY:`, meaning it works on **both Universal and Bitcoin-only stock firmware** across Model T, Safe 3, Safe 5, and Safe 7.
- `core/src/apps/misc/cipher_key_value.py`:
  - Derives a child key from `msg.address_n` (a hardened BIP-32 path, e.g., `m/10016'/0'/0'`).
  - Computes `data = HMAC-SHA512(seckey, msg.key + ("E1"|"E0") + ("D1"|"D0"))`.
  - Uses `key = data[:32]` and deterministic `iv = data[32:48]` (when `msg.iv` is omitted) to AES-256-CBC encrypt `msg.value` (32 bytes, a multiple of 16).
  - Prompts on the Trezor screen with `description = msg.key` (e.g. `"felt Quantum Vault #0"`) whenever `ask_on_encrypt=True`.
  - Because `E1`/`D1` are hashed into the key, a malicious host cannot silently bypass the confirmation prompt by passing `ask_on_encrypt=False` — doing so produces a completely different 32-byte output.

**Protocol flow:**
1. **Create vault:** Connect Trezor → send `CipherKeyValue(address_n=m/10016'/0'/<index>', key="felt Quantum Vault #<index>", value=SHA256("felt quantum vault v1/<network>/<index>"), encrypt=True, ask_on_encrypt=True, ask_on_decrypt=True)` → user taps Confirm on Trezor → Trezor returns 32 deterministic bytes (`entropy`).
2. Phone constructs `Vault(entropy:level:network:)`, saves **only** the public vault `address` (and metadata `index`, `level`, Trezor device fingerprint) as a watch-only vault, and wipes `entropy` and `Vault` from RAM.
3. **At rest:** The phone holds **zero vault secrets**. Even if the phone is stolen or its Keychain is compromised, the vault cannot be opened without the physical Trezor (and PIN/passphrase).
4. **Unlock / spend:** User taps "Move back to wallet" → connects Trezor (BLE on iPhone Safe 7, or USB-C on Android) → Trezor prompts `"felt Quantum Vault #0"` → user confirms → Trezor returns the exact same 32-byte `entropy` → phone runs `VaultKit`'s ARM SHA-256 search at full speed, signs, broadcasts, and wipes RAM.
5. **Recovery:** Restoring the Trezor's BIP-39 or SLIP-39 recovery seed on a replacement Trezor deterministically reproduces the exact same 32-byte `entropy` for every vault index. No extra lock-file backup is required.

**Post-quantum check on root derivation:**
- Hardened BIP-32 derivation (`m/10016'/...`) uses only `HMAC-SHA512` (no elliptic curve point multiplication).
- SLIP-0011 uses `HMAC-SHA512` + `AES-256-CBC`.
- `VaultKit` uses `HKDF-SHA256`.
- Zero elliptic-curve public keys are ever revealed or exposed on-chain for the vault's root derivation. The entire key chain from the Trezor's master seed to the vault's 79 commitments is symmetric/hash-based. *(Note: do **not** substitute `SignMessage` for `CipherKeyValue`, because ECDSA signatures reveal the child public key, breaking post-quantum secrecy of the vault root.)*

**Honest security limitation:**
- During the unlock window, the vault's 32-byte `entropy` enters the phone's RAM so the phone can run the search. The Trezor's master seed never leaves the Trezor, and the vault is single-use, so other vaults and regular accounts remain isolated.
- However, the Trezor does **not** verify the Bitcoin spend destination address or fee on its screen. If the phone itself is actively compromised with malware at the exact moment you unlock, malware could redirect that vault's spend to an attacker's address. (In threat-model terms: this gives you **cold at-rest protection + physical 2FA unlock + Trezor seed backup**, not full untrusted-host transaction verification.)

---

### Option 2: Stock Trezor Signs `ordinaryKey` via `SignTx` — **BLOCKED ON STOCK FIRMWARE**

Because `ordinaryKey` sits at the end of `LockScript.build` and is only signed *once* after the search finishes, it is tempting to ask: *"Can the phone run the search with the 79 scalars and ask stock Trezor `SignTx` to produce just the final ECDSA signature?"*

**Why this fails on stock Trezor firmware** (verified in `common/protob/messages-bitcoin.proto` and `core/src/apps/bitcoin/sign_tx/bitcoin.py`):
1. **`InputScriptType` is a closed set:** `SPENDADDRESS (0)`, `SPENDMULTISIG (1)`, `EXTERNAL (2)`, `SPENDWITNESS (3)`, `SPENDP2SHWITNESS (4)`, `SPENDTAPROOT (5)`.
2. **`sign_segwit_input` only builds three witnesses:** `write_witness_p2tr`, `write_witness_multisig`, and `write_witness_p2wpkh`. There is no arbitrary P2WSH `witnessScript` or `OP_CODESEPARATOR` slicing support.
3. **Why a "fake P2WPKH `scriptCode` trick" also fails:**
   - Even if you appended `OP_CODESEPARATOR OP_DUP OP_HASH160 <hash160(pk)> OP_EQUALVERIFY OP_CHECKSIG` to make the final BIP-143 `scriptCode` identical to a P2WPKH input, felt's script is already at **201 opcodes** (`MAX_OPS_PER_SCRIPT`), so adding 4 opcodes violates Bitcoin consensus unless you redesign the PQSB lock layout.
   - Even with a redesigned script, Trezor's `SignTx` requires `prev_tx` for SegWit inputs (CVE-2020-14100 fix) and checks that `prev_tx.outputs[vout].script_pubkey` matches `OP_0 <20-byte hash>`, rejecting the vault's P2WSH `OP_0 <32-byte hash>`.
4. **Why `SignMessage` cannot help:** `SignMessage` prefixes `\x18Bitcoin Signed Message:\n` and double-SHA256-hashes the payload; it will never sign a raw 32-byte BIP-143 sighash.

---

### Option 3: Split-Search Hardware Signing (Phone searches with 48-bit prefixes, Trezor verifies & signs) — **BEST SECURITY, NEEDS `extapp` OR CUSTOM FIRMWARE**

A key cryptographic property of PQSB (`ShortSignature.range` in `ios/VaultKit/Sources/VaultKit/Script.swift`):
- Position 0 checks whether `|2(z_1 - z_0) ± s_k|` falls in `[2^223, 2^231 - 1]` (Level 72) or `[2^215, 2^223 - 1]` (Level 80).
- Positions 1..8 check `[2^239, 2^247 - 1]`.
- That means filtering candidate nonces only depends on the **top ~41 bits** of each 256-bit scalar `s_k`!

**Split protocol:**
1. **Setup (Trezor → Phone, ~2.5 KB over BLE):** Trezor derives the vault inside its MCU/secure environment, computes the 79 commitments, and exports to the phone **only**:
   - The public `witnessScript` (1,985 bytes — just `HASH160` commitments + `ordinaryPublicKey`), and
   - The **top 48 bits** of each of the 79 scalars (79 × 6 = 474 bytes).
   - Each scalar retains **208 secret bits** inside the Trezor (>104 bits of Grover resistance, stronger than the 160-bit `HASH160` commitments themselves).
2. **Search (Phone only, full speed):** The iPhone runs `CVaultSolver` at ~38M tries/s (Level 72 in <1 s, Level 80 in ~1.5 min) using the 48-bit prefixes. False-positive rate at the boundary is tiny (<0.5%).
3. **Verify & Sign (Phone → Trezor → Phone, ~165 ms):**
   - Phone sends the single candidate `(funding_prev_tx, destination, fee, sequenceIndex, locktime)` to the Trezor.
   - Trezor parses `funding_prev_tx` (verifying the P2WSH output matches this vault and reading the exact input amount), then displays on its **trusted touchscreen**:
     > *"Unlock Quantum Vault: Send 0.05 BTC to bc1q...? Fee: 2,120 sat"*
   - User taps Confirm.
   - Trezor computes the 10 BIP-143 digests for that **one nonce** (~5 ms on STM32U5G), verifies all 9 exact 256-bit `fit()` matches, pool/pin rules, and 120 arrangements, runs 18 secp256k1 point recoveries for `keyA`/`keyB` (~150 ms), signs `ordinaryKey` (~10 ms), and returns the 51-item witness (~2.5 KB over BLE).

**Why this is the cleanest true cold-storage architecture:**
- Full 79-scalar preimages and `ordinarySecretKey` **never leave the Trezor**.
- The Trezor independently verifies the destination address, output amount, and fee on its own screen before releasing the 9 openings.
- Level 80 still finishes in ~1.5 minutes (iPhone speed) instead of hours, and consumes negligible Trezor battery.

**What blocks shipping Option 3 today:**
- Running custom code on a Trezor Safe 7 currently requires unlocking the bootloader (`trezorctl device unlock-bootloader`), which wipes the device and **permanently invalidates factory hardware attestation** (Trezor Suite warns "unofficial device" forever).
- **However**, `trezor/trezor-firmware` already contains an external loadable app subsystem (`core/src/apps/extapp/`, gated behind `utils.USE_APP_LOADING`, with `ExtAppLoad` / `ExtAppMessage` protobuf messages). If SatoshiLabs opens signed/curated external apps on Safe 7, a small PQSB Split-Signer `extapp` becomes deployable without unlocking the bootloader or breaking attestation.

---

### Option 4: Full On-Device Search on Trezor — **FEASIBLE FOR LEVEL 72 ONLY, NEEDS CUSTOM FIRMWARE / `extapp`**

For comparison, Foundation Devices demonstrated PQSB signing directly on their **Passport Prime** (500 MHz ARM Cortex-A5 running Rust KeyOS, December 2026). How does Trezor Safe 7 compare?

- **Trezor Safe 7 hardware:** STMicroelectronics **STM32U5G** (160 MHz ARM Cortex-M33, up to 2.5–3 MB SRAM, up to 4 MB Flash), dual secure elements (TROPIC01 + OPTIGA Trust M), 330 mAh LiFePO4 battery.
- **Memory:** `VaultKit`'s solver table (`vk_table` in `ios/VaultKit/Sources/CVaultSolver/include/vaultsolver.h`) is only **~13.3 KB**. RAM is not a constraint.
- **SHA-256 compute:** STM32U5's hardware `HASH` peripheral runs SHA-256 at **66 clock cycles per 64-byte block** (~2.42M compressions/s peak at 160 MHz). Each PQSB try (position 0 filter) needs **5 SHA-256 compressions** (`VaultKit/README.md`), giving a theoretical ceiling of ~485k tries/s and a realistic throughput (accounting for midstate CSR save/restore and loop overhead) of **~150k–300k tries/s** (or ~30k–50k tries/s in pure software C):
  - **Level 72** (14.5M tries avg): **~45–95 seconds** with hardware `HASH` (workable, especially plugged into USB power).
  - **Level 80** (3.7B tries avg): **~3.5–7 hours** with hardware `HASH` (impractical on a 330 mAh battery or an active BLE session).
- Because Option 3 (Split-Search) needs the exact same firmware/`extapp` path while delivering Level 72 in <1 s and Level 80 in ~1.5 min with identical destination verification, there is little reason to run the brute-force loop on the Trezor MCU.

---

## 4. Comparison summary

| Architecture | Stock Trezor firmware? | iPhone BLE (Safe 7) | Android USB (all models) | Level 72 time | Level 80 time | Secrets off phone at rest? | Trezor verifies destination on screen? |
|---|---|---|---|---|---|---|---|
| **1. `CipherKeyValue` Unlocker** | **Yes** (Universal & BTC-only) | **Yes** | **Yes** | < 1 s | ~1.5 min | **Yes** | No |
| **2. Stock `SignTx` on `ordinaryKey`** | Blocked | N/A | N/A | N/A | N/A | N/A | N/A |
| **3. Split-Search Signer** | Needs `extapp` or custom FW | **Yes** | **Yes** | < 1 s | ~1.5 min | **Yes** (and during spend) | **Yes** |
| **4. Full On-Device Search** | Needs `extapp` or custom FW | **Yes** | **Yes** | ~45–95 s | ~3.5–7 hr | **Yes** (and during spend) | **Yes** |

---

## 5. Practical recommendation & next steps if we prototype this

If we want to build a real proof-of-concept in this worktree:

1. **Start with Option 1 (`CipherKeyValue` Hardware Vault Unlocker) over BLE (Safe 7 on iOS) / USB (Android or macOS CLI):**
   - Zero custom firmware needed — works with an off-the-shelf Trezor Safe 7 right now.
   - Clean fit for `VaultKit`: `Vault(entropy:level:network:)` already takes a raw 32-byte `Data` (`entropy`), completely decoupled from the wallet's 12-word mnemonic! Only `VaultManager` needs a hardware-backed vault source alongside (or in place of) the hot-seed vault.
   - **Fastest validation step (1 day):** Write a small Python script using `trezorlib` (`trezorctl` library) against a real Trezor (USB or Safe 7 BLE) that calls `CipherKeyValue` → feeds the 32-byte output to `VaultKit` (or `derivation-reference.py`) → funds and spends a regtest vault.
   - **iOS integration path:** Embed Trezor's Rust THP crate (or `hw-core` via XCFramework/UniFFI) paired with a thin Swift `CoreBluetooth` transport, storing the THP pairing credential in Keychain.
2. **Track Trezor `extapp` (`USE_APP_LOADING`) for Option 3 (Split-Search Signer):**
   - If SatoshiLabs opens third-party/community `extapp` signing for Safe 7, Option 3 upgrades the security model from "cold at rest, phone-assisted unlock" to **full cold-storage PQSB signing with on-device destination verification**, while keeping iPhone search speeds for both Level 72 and Level 80.
3. **Product scope note (`docs/product/PRODUCT.md`):**
   - Hardware wallets are currently listed under "Out of scope for the first version" in `docs/product/PRODUCT.md`. Any implementation here should stay experimental / behind a feature flag or prototype branch until product scope is updated.
