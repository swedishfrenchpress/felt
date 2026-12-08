# Unlocking felt's Quantum Vault with a Trezor

Updated: 8 December 2026
Branch: `t3/research-trezor-vault-unlock` (not in `main`, not released)

This document has two parts. **Part A** is what is built and how it works,
checked against the code on this branch. **Part B** is the research done
before building: the options considered, including ones that need custom
Trezor firmware. Figures in Part B for options 2 to 4 and for iPhone are
estimates, not measurements.

---

# Part A: What is built

## Status

- **Android only, over USB-C.** felt's Android app can lock a quantum vault to
  a Trezor and open it again with that Trezor. There is no iPhone version.
- **Tried on a Pixel 7a with a Trezor Safe 3, on regtest.** Not tried with a
  Model T, Safe 5 or Safe 7, and not on mainnet.
- **Stock Trezor firmware.** It uses `CipherKeyValue` (SLIP-0011), a message
  every current Trezor firmware already supports. Nothing is installed on the
  Trezor.
- **Experimental.** Hardware wallets are out of scope for felt's first version
  (`docs/product/PRODUCT.md`), so this lives on a branch.

## In one paragraph

While bitcoin is in a Trezor vault, felt keeps only public facts about the
vault (its address and script), so the phone cannot open it. To open it, the
Trezor turns its seed into 32 bytes for that one vault, after its PIN and a
confirm on its own screen. felt rebuilds the vault from those 32 bytes, checks
it matches the saved address, searches for the spend, signs it and sends the
bitcoin back to the wallet. The Trezor never sees where the bitcoin goes.

## The key the Trezor gives

The same numbers are used by the Android app
(`android/.../Core/Trezor/TrezorVaultSpec.kt`) and the Mac test tool
(`dev/trezor/felt-trezor-vault.py`):

| Part | Value |
|---|---|
| Message | `CipherKeyValue` (SLIP-0011), `encrypt=true`, `ask_on_encrypt=true`, `ask_on_decrypt=true` |
| BIP-32 path | `m/10016'/<coin>'/<vault number>'`, all hardened. `<coin>` is `0'` on mainnet, `1'` on signet and regtest |
| Key (the label the Trezor shows) | `felt Quantum Vault #<n>` on mainnet, `felt Quantum Vault #<n> (signet)` or `(regtest)` on test networks |
| Value | `SHA-256("felt quantum vault trezor v1/<network>/<n>")`, 32 bytes |
| Output | 32 bytes, passed to `Vault(entropy, level, network)` |

What this means in practice:

- **The label is part of the key.** Inside the Trezor, SLIP-0011 computes
  `HMAC-SHA512(child key, label + "E1" + "D1")` and uses the result to
  encrypt the value. A different label gives different bytes, so the label
  shown on the Trezor is the vault being opened.
- **The confirm cannot be skipped.** The confirm flags (`E1`, `D1`) are part
  of the same HMAC. Asking without them gives different bytes, which make a
  different vault.
- **Deterministic.** The same Trezor seed (and passphrase, if one is set),
  vault number, level and network always give the same vault. A unit test
  (`crossPlatformAddressMatchesMacSwiftCli`) checks that Android and the Mac
  tool build the same address from the same 32 bytes.
- **No elliptic-curve public key is exposed** on the way from the Trezor's
  seed to the vault: hardened BIP-32 derivation, SLIP-0011 and the vault's
  HKDF are all hash or symmetric functions.

## Setting up a vault

1. On the empty vault screen, the user picks **Trezor** (the other choice is
   **This phone**).
2. A sheet walks through plugging in, the PIN (typed on the Trezor) and the
   confirm. The key drawn on the sheet lights up a step at a time.
3. The Trezor returns the 32 bytes. felt builds the vault, keeps only what is
   public, and zeroes the 32 bytes.
4. **A vault number is used once.** Only this phone's record knows which
   numbers were used, so before a vault is offered felt asks the server
   whether its address was ever paid. A used number is passed over and the
   Trezor is asked for the next one, which it confirms again. If the server
   cannot answer, nothing is set up.

What felt stores for a Trezor vault: its address, its script, its number, its
level, the Trezor's name and an estimate of the spend's size. No secrets.

## Opening a vault

1. The user taps to move the bitcoin back. The same sheet asks for the
   Trezor, its PIN and a confirm. The Trezor shows the vault's label, for
   example `felt Quantum Vault #2 (regtest)`, and the sheet shows the same
   label so the two can be compared.
2. The Trezor returns the same 32 bytes. felt rebuilds the vault and zeroes
   the 32 bytes.
3. **Wrong Trezor check.** felt compares the rebuilt vault's script with the
   saved one. A different Trezor, or the right one with a different
   passphrase, is refused with "That Trezor does not match this vault" before
   any search starts (`wrongTrezorOrPassphraseIsRejectedBeforeSearch`).
4. felt searches for the spend on the phone, signs it, and sends it to the
   wallet's own receive address. At level 72, one run on the Pixel 7a took
   36.2 million tries in 1.11 s across 8 lanes, one per core. The average at
   level 72 is about 14.5 million tries, so each unlock takes a different
   time.

## What it protects, and what it does not

**Protects while the bitcoin sits in the vault.** The phone holds nothing that
can open the vault. A stolen phone, malware on it, or a leaked backup of
felt's own wallet words is not enough. Opening the vault needs the Trezor, its
PIN and a confirm on its screen.

**Does not protect the moment of opening.** Once the Trezor has given the 32
bytes, the phone works out the vault's secrets, chooses where the bitcoin
goes and signs. The Trezor does not show the destination or the fee. Malware
on the phone at that moment could send the vault's bitcoin elsewhere. This is
weaker than an ordinary Trezor payment, where the Trezor shows the address
before you approve. Option 3 in Part B is the design that would close this
gap; it needs custom Trezor firmware or Trezor's app platform.

**Memory.** The 32 bytes are zeroed as soon as the vault is built from them.
The vault's 79 secrets are held in the app's memory while the spend is made
and are not separately zeroed; they are released when the app frees them.

## Recovery

- The vault comes from the Trezor's seed, so a Trezor restored from its
  recovery words (with the same passphrase, if any) gives the same vaults.
- **In the app**, a vault that still holds bitcoin is found again when the
  same felt wallet is restored and a Trezor vault is set up: felt recognises
  the payment in the wallet's own history and shows that vault instead of
  passing over its number. A different felt wallet would pass over it as
  used. Not yet tried on a new phone.
- **Without the app**, the Mac tool (`dev/trezor/README.md`) can open any
  Trezor vault with the Trezor alone, given its number and level.

## Which Trezors

- **Expected to work over USB-C:** Trezor Model T, Safe 3 and Safe 5. Only the
  Safe 3 has been tried.
- **Refused:** Trezor Model One when it asks for its PIN, because it takes
  the PIN on the phone rather than on the device.
- **Passphrases** work only when typed on the Trezor itself.
- **Safe 7** is recognised over USB but has not been tried.

## How it is built

- `Core/Trezor/` talks to the Trezor directly: Android's USB host API, the
  Trezor wire framing (Codec v1) and the few protobuf messages the flow needs.
  No library is added.
- `Core/Vault/VaultManager.kt` sets up and opens Trezor vaults, and does the
  used-number and wrong-Trezor checks.
- `ui/vault/TrezorVaultSheet.kt` is the sheet with the key drawing.
- `dev/trezor/` is the Mac test tool, using `trezorlib` and the iPhone
  `VaultKit`.

---

# Part B: Research before building

## Summary

1. **Connectivity (USB vs. Bluetooth on a phone):**
   - **Plugging a Trezor into an iPhone over USB-C does not work.** iOS blocks direct USB HID/WebUSB access for non-MFi accessories. A USB-C cable between a Trezor and an iPhone 15+ only supplies power.
   - **Connecting a Trezor to an iPhone over Bluetooth (BLE) works, specifically with Trezor Safe 7.** Safe 7 (codename `T3W1`) is the only Trezor with Bluetooth (BLE 5.0+), using the open-source **Trezor Host Protocol (THP)** (Noise XX + CPace + pairing credentials). Older models (Safe 5, Safe 3, Model T, Model One) have no Bluetooth and are watch-only on iOS.
   - **On Android, USB-C works natively** with Trezor models via Android's USB Host API (this is what Part A uses), and BLE works with Safe 7.

2. **Unlocking / signing the vault:**
   - **Works today on stock Trezor firmware (Option 1, Hardware Vault Unlocker via `CipherKeyValue`):** built, see Part A.
   - **Does not work on stock firmware (Option 2, stock `SignTx` on `ordinaryKey`):** Trezor's stock Bitcoin signer cannot sign arbitrary 1,985-byte P2WSH scripts with 9 `OP_CODESEPARATOR` instructions, and cannot be tricked into signing the trailing `ordinaryKey` as a fake P2WPKH input.
   - **Best security (Option 3, Split-Search Hardware Signing, needs Trezor `extapp` or custom firmware):** The Trezor gives the phone only the public `witnessScript` (1,985 bytes) plus the **top 48 bits** of each of the 79 secret scalars (474 bytes), keeping 208 secret bits per scalar inside the Trezor. The phone runs the search, hands back the single winning nonce `(sequenceIndex, locktime)`, and the Trezor verifies the destination address on its own screen, checks the single nonce in about 165 ms, and returns the finished witness. Full hardware-wallet destination verification and full phone search speed.
   - **Full on-device search on Trezor (Option 4, needs custom firmware or `extapp`):** Feasible for Level 72 (about 45 to 95 s on Safe 7's 160 MHz STM32U5G hardware SHA-256 peripheral), impractical for Level 80 (about 3.5 to 7 hours on a 330 mAh battery). Strictly dominated by Option 3.

## 1. Phone connectivity: USB-C vs. Bluetooth

| Connection | iPhone (iOS) | Android | Supported Trezors |
|---|---|---|---|
| **USB-C wired** | **No** (power/charging only; iOS blocks USB HID / WebUSB without MFi) | **Yes** (native `android.hardware.usb`) | Android: Core models (Model T, Safe 3, Safe 5, Safe 7). Part A refuses Model One |
| **Bluetooth (BLE 5.0+)** | **Yes** (native `CoreBluetooth` + THP) | **Yes** (`BluetoothGatt` + THP) | **Trezor Safe 7 only** (`T3W1`) |

### Trezor Host Protocol (THP) over BLE
Read in `trezor/trezor-firmware` (`docs/common/thp/specification.md`):
- **Transport:** BLE 5.0+ (BLE 4.x rejected), Secure Simple Pairing with Numeric Comparison, LE Privacy enabled by default (rotating resolvable addresses), 244-byte BLE packets.
- **Framing and security:** Channel multiplexing, segmentation, Alternating Bit Protocol (ABP) with ACKs, **Noise XX** encrypted channel, **CPace** pairing (QR / NFC / Code Entry), and persistent **pairing credentials** (can be stored in the iOS Keychain so reconnecting does not re-pair every time).
- **Third-party native iOS integration:** THP is open source and implemented in Rust inside `trezor-firmware` (and community FFI wrappers like `hw-core`). A native SwiftUI app like felt can talk directly to a Trezor Safe 7 over `CoreBluetooth` without routing through Trezor Suite.

### Note on Trezor Safe 7's "quantum-ready" marketing
Trezor markets the Safe 7 as "quantum-ready". Specifically:
- Its immutable **boardloader** verifies bootloader/firmware updates with **SLH-DSA-128** (SPHINCS+, hash-based, stateless).
- Its **device attestation** uses **ML-DSA-44** (Dilithium).
- This means the Safe 7 can safely accept future post-quantum firmware updates. It does **not** mean stock Safe 7 firmware can natively sign Espresso PQSB Bitcoin vaults today.

## 2. How felt's Quantum Vault works (relevant constraints)

From `docs/product/VAULT.md` and `ios/VaultKit` (Android's `vaultkit` produces the same bytes):
- **Lock:** P2WSH output (`OP_0 <sha256(witnessScript)>`). The `witnessScript` is **1,985 bytes** and **201 non-push opcodes** (right at Bitcoin's `MAX_OPS_PER_SCRIPT = 201` consensus ceiling).
- **Secrets:** Everything derives deterministically from 32 bytes of `entropy` via HKDF-SHA256 (`VaultKit/Derivation.swift`):
  - 79 secret scalars `s_0 ... s_78` (uniformly placed in separated cells across `(L, q/2 - L)`), each producing a 60-byte ECDSA opening `(r, s_k)` and a 20-byte `HASH160` commitment embedded in the script.
  - 1 `ordinarySecretKey` whose 33-byte `ordinaryPublicKey` sits at the end of the script (`<ordinaryKey> OP_CHECKSIG`).
- **Spend search:** Varies `nLockTime` (2^29 values) and `nSequence` (2^31 values) to find a transaction whose 10 BIP-143 sighash digests (`z_0 ... z_9`, separated by 9 `OP_CODESEPARATOR`s) satisfy `|2(z_{i+1} - z_i) ± s_k| ∈ range[i]` for 9 distinct entries, matching the 4-pin pool rule and leaving the minimum 120 arrangements:
  - **Level 72:** about 14.5M tries on average (under 1 s on iPhone at about 38M tries/s across 6 ARM cores; one run on a Pixel 7a took 36.2M tries in 1.11 s).
  - **Level 80:** about 3.7B tries on average (about 1.5 min on iPhone).
- **Ordinary signature:** Computed **once**, *after* the search finds the winning nonce, over `digests[9]` (the BIP-143 sighash whose `scriptCode` is the 37 bytes after the 9th `OP_CODESEPARATOR`: `OP_CHECKSIGVERIFY OP_CHECKSIGVERIFY <33B ordinaryKey> OP_CHECKSIG`).
- **Single-use:** Every vault is funded once and drained in one spend. Never reused.

## 3. Four possible Trezor integration architectures

### Option 1: Trezor as Hardware Vault Unlocker (`CipherKeyValue` / SLIP-0011). Built, see Part A

Instead of deriving the vault's 32-byte `entropy` from felt's 12-word phone seed (`VaultManager.entropy`), felt asks the Trezor for it with the built-in `CipherKeyValue` protobuf message (SLIP-0011).

**Read in `trezor/trezor-firmware`:**
- `core/src/apps/workflow_handlers.py` (line 115): `MessageType.CipherKeyValue` is registered **above** `if not utils.BITCOIN_ONLY:`, meaning it is available on **both Universal and Bitcoin-only stock firmware** across Model T, Safe 3, Safe 5, and Safe 7.
- `core/src/apps/misc/cipher_key_value.py`:
  - Derives a child key from `msg.address_n` (a hardened BIP-32 path).
  - Computes `data = HMAC-SHA512(seckey, msg.key + ("E1"|"E0") + ("D1"|"D0"))`.
  - Uses `key = data[:32]` and deterministic `iv = data[32:48]` (when `msg.iv` is omitted) to AES-256-CBC encrypt `msg.value` (32 bytes, a multiple of 16).
  - Prompts on the Trezor screen with `description = msg.key` whenever `ask_on_encrypt=True`.
  - Because `E1`/`D1` are hashed into the key, a malicious host cannot silently bypass the confirmation prompt by passing `ask_on_encrypt=False`: doing so produces a completely different 32-byte output.

The flow as built, with the exact path, label and value, is in Part A.

**Honest security limitation:** see "What it protects, and what it does not" in Part A. In threat-model terms, Option 1 gives **cold protection at rest, a physical second factor to open, and a Trezor seed backup**, not full untrusted-host transaction verification.

### Option 2: Stock Trezor Signs `ordinaryKey` via `SignTx`. Blocked on stock firmware

Because `ordinaryKey` sits at the end of `LockScript.build` and is only signed *once* after the search finishes, it is tempting to ask: *"Can the phone run the search with the 79 scalars and ask stock Trezor `SignTx` to produce just the final ECDSA signature?"*

**Why this fails on stock Trezor firmware** (read in `common/protob/messages-bitcoin.proto` and `core/src/apps/bitcoin/sign_tx/bitcoin.py`):
1. **`InputScriptType` is a closed set:** `SPENDADDRESS (0)`, `SPENDMULTISIG (1)`, `EXTERNAL (2)`, `SPENDWITNESS (3)`, `SPENDP2SHWITNESS (4)`, `SPENDTAPROOT (5)`.
2. **`sign_segwit_input` only builds three witnesses:** `write_witness_p2tr`, `write_witness_multisig`, and `write_witness_p2wpkh`. There is no arbitrary P2WSH `witnessScript` or `OP_CODESEPARATOR` slicing support.
3. **Why a "fake P2WPKH `scriptCode` trick" also fails:**
   - Even if you appended `OP_CODESEPARATOR OP_DUP OP_HASH160 <hash160(pk)> OP_EQUALVERIFY OP_CHECKSIG` to make the final BIP-143 `scriptCode` identical to a P2WPKH input, felt's script is already at **201 opcodes** (`MAX_OPS_PER_SCRIPT`), so adding 4 opcodes violates Bitcoin consensus unless you redesign the PQSB lock layout.
   - Even with a redesigned script, Trezor's `SignTx` requires `prev_tx` for SegWit inputs (CVE-2020-14100 fix) and checks that `prev_tx.outputs[vout].script_pubkey` matches `OP_0 <20-byte hash>`, rejecting the vault's P2WSH `OP_0 <32-byte hash>`.
4. **Why `SignMessage` cannot help:** `SignMessage` prefixes `\x18Bitcoin Signed Message:\n` and double-SHA256-hashes the payload; it will never sign a raw 32-byte BIP-143 sighash.

### Option 3: Split-Search Hardware Signing (phone searches with 48-bit prefixes, Trezor verifies and signs). Best security, needs `extapp` or custom firmware

A key cryptographic property of PQSB (`ShortSignature.range` in `ios/VaultKit/Sources/VaultKit/Script.swift`):
- Position 0 checks whether `|2(z_1 - z_0) ± s_k|` falls in `[2^223, 2^231 - 1]` (Level 72) or `[2^215, 2^223 - 1]` (Level 80).
- Positions 1..8 check `[2^239, 2^247 - 1]`.
- That means filtering candidate nonces only depends on the **top ~41 bits** of each 256-bit scalar `s_k`.

**Split protocol:**
1. **Setup (Trezor to phone, about 2.5 KB over BLE):** Trezor derives the vault inside its MCU/secure environment, computes the 79 commitments, and exports to the phone **only**:
   - The public `witnessScript` (1,985 bytes: just `HASH160` commitments and `ordinaryPublicKey`), and
   - The **top 48 bits** of each of the 79 scalars (79 × 6 = 474 bytes).
   - Each scalar retains **208 secret bits** inside the Trezor (over 104 bits of Grover resistance, stronger than the 160-bit `HASH160` commitments themselves).
2. **Search (phone only, full speed):** The phone runs the solver using the 48-bit prefixes. False-positive rate at the boundary is tiny (under 0.5%).
3. **Verify and sign (phone to Trezor and back, about 165 ms):**
   - Phone sends the single candidate `(funding_prev_tx, destination, fee, sequenceIndex, locktime)` to the Trezor.
   - Trezor parses `funding_prev_tx` (verifying the P2WSH output matches this vault and reading the exact input amount), then displays on its trusted screen something like:
     > *"Unlock Quantum Vault: Send 0.05 BTC to bc1q...? Fee: 2,120 sat"*
   - User taps Confirm.
   - Trezor computes the 10 BIP-143 digests for that **one nonce** (about 5 ms on STM32U5G), verifies all 9 exact 256-bit `fit()` matches, pool/pin rules, and 120 arrangements, runs 18 secp256k1 point recoveries for `keyA`/`keyB` (about 150 ms), signs `ordinaryKey` (about 10 ms), and returns the 51-item witness (about 2.5 KB over BLE).

**Why this is the cleanest true cold-storage architecture:**
- Full 79-scalar preimages and `ordinarySecretKey` **never leave the Trezor**.
- The Trezor independently verifies the destination address, output amount, and fee on its own screen before releasing the 9 openings.
- Level 80 still finishes at phone speed instead of hours, and uses negligible Trezor battery.

**What blocks shipping Option 3 today:**
- Running custom code on a Trezor Safe 7 currently requires unlocking the bootloader (`trezorctl device unlock-bootloader`), which wipes the device and **permanently invalidates factory hardware attestation** (Trezor Suite warns "unofficial device" forever).
- **However**, `trezor/trezor-firmware` already contains an external loadable app subsystem (`core/src/apps/extapp/`, gated behind `utils.USE_APP_LOADING`, with `ExtAppLoad` / `ExtAppMessage` protobuf messages). If SatoshiLabs opens signed or curated external apps on Safe 7, a small PQSB split-signer `extapp` becomes deployable without unlocking the bootloader or breaking attestation.

### Option 4: Full On-Device Search on Trezor. Feasible for Level 72 only, needs custom firmware or `extapp`

For comparison, Foundation Devices reported PQSB signing directly on their **Passport Prime** (500 MHz ARM Cortex-A5 running Rust KeyOS, December 2026). How does Trezor Safe 7 compare?

- **Trezor Safe 7 hardware:** STMicroelectronics **STM32U5G** (160 MHz ARM Cortex-M33, up to 2.5 to 3 MB SRAM, up to 4 MB Flash), dual secure elements (TROPIC01 + OPTIGA Trust M), 330 mAh LiFePO4 battery.
- **Memory:** `VaultKit`'s solver table (`vk_table` in `ios/VaultKit/Sources/CVaultSolver/include/vaultsolver.h`) is only **about 13.3 KB**. RAM is not a constraint.
- **SHA-256 compute:** STM32U5's hardware `HASH` peripheral runs SHA-256 at **66 clock cycles per 64-byte block** (about 2.42M compressions/s peak at 160 MHz). Each PQSB try (position 0 filter) needs **5 SHA-256 compressions** (`VaultKit/README.md`), giving a theoretical ceiling of about 485k tries/s and an estimated realistic throughput of **about 150k to 300k tries/s** (or about 30k to 50k tries/s in pure software C):
  - **Level 72** (14.5M tries average): **about 45 to 95 seconds** with hardware `HASH` (workable, especially on USB power).
  - **Level 80** (3.7B tries average): **about 3.5 to 7 hours** with hardware `HASH` (impractical on a 330 mAh battery or an active BLE session).
- Because Option 3 needs the same firmware or `extapp` path while searching at phone speed with the same destination verification, there is little reason to run the search on the Trezor.

## 4. Comparison summary

| Architecture | Stock Trezor firmware? | iPhone BLE (Safe 7) | Android USB | Level 72 time | Level 80 time | Secrets off phone at rest? | Trezor verifies destination on screen? |
|---|---|---|---|---|---|---|---|
| **1. `CipherKeyValue` unlocker (built, Android)** | **Yes** (Universal and BTC-only) | Possible, not built | **Yes**, built | about 1 s | about 1.5 min (iPhone estimate) | **Yes** | No |
| **2. Stock `SignTx` on `ordinaryKey`** | Blocked | N/A | N/A | N/A | N/A | N/A | N/A |
| **3. Split-search signer** | Needs `extapp` or custom FW | Yes | Yes | about 1 s | about 1.5 min | **Yes** (and during spend) | **Yes** |
| **4. Full on-device search** | Needs `extapp` or custom FW | Yes | Yes | about 45 to 95 s | about 3.5 to 7 hr | **Yes** (and during spend) | **Yes** |

## 5. Next steps

1. **Try what is built on more hardware:** a Model T and a Safe 5 over USB-C,
   moving to a new phone, and mainnet with a small amount.
2. **iPhone:** only a Safe 7 over Bluetooth can work. That means Trezor's
   Rust THP crate (or `hw-core`) behind a thin Swift `CoreBluetooth`
   transport, with the THP pairing credential in the Keychain.
3. **Track Trezor `extapp` (`USE_APP_LOADING`) for Option 3.** If SatoshiLabs
   opens external apps on Safe 7, Option 3 moves felt from "cold at rest,
   phone-assisted unlock" to full cold-storage PQSB signing with the
   destination checked on the Trezor.
