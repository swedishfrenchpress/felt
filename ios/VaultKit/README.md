# VaultKit

The engine behind felt's quantum vault. It makes a vault, finds the vault's one spend by searching on the phone's
CPU, and checks that spend against a model of the script before it hands it back. It has no user interface, no
networking and no storage, and it never logs.

The vault is Espresso Systems' PQSB, "Practical Quantum Safe Bitcoin", the SegWit kind: a P2WSH output whose script
holds 79 hash commitments. It is spent by opening nine of them, after a search over transactions for one in which
nine of the vault's secrets happen to fit. Their repository is <https://github.com/EspressoSystems/PQSB>; VaultKit
follows its `docs/pins.md`, `docs/p2wsh.md`, `docs/security.md` and the paper.

**This is new and unaudited, like the scheme it implements. Do not put more in a vault than you can afford to lose.**

## Where the code comes from

Nothing in this package is copied or translated from Espresso's repository, which had no licence when it was
written. (Since 7 December 2026 their implementation and Lean proofs are MIT licensed.) VaultKit was
written from their documents, their paper, and public transactions (a spend on mainnet shows the exact script and
witness). Their tools are only run from the outside, to compare results: the tests make locks with their tool and
check that VaultKit builds the same bytes, and let their tool spend a VaultKit vault. Their source files were not
opened; the last section says what was learned from where.

The curve arithmetic is [bitcoin-core/secp256k1](https://github.com/bitcoin-core/secp256k1) v0.8.0, MIT licence,
vendored unchanged in `Sources/CSecp256k1` (see `VENDORED.md` there). Everything else is this package's own.

## Using it

```swift
import VaultKit

// 1. Make a vault. Keep the 32 bytes in the Keychain; they are the vault.
var entropy = Data(count: 32)
_ = entropy.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, 32, $0.baseAddress!) }
let vault = try Vault(entropy: entropy, level: .level72, network: .bitcoin)
vault.address                                   // fund this, once

// 2. Later: the coin, from the raw funding transaction.
let funding = try VaultFunding(transaction: rawFundingTransaction, payingTo: vault)

// 3. Find the spend. Cancel the task to stop.
let size = try vault.spendVirtualSize(to: .address(destination))         // about 1,060 vB
let spend = try await vault.spend(funding: funding, to: .address(destination), fee: UInt64(size) * 2) { progress in
    // about ten times a second, from a search thread
    // progress.tries, progress.expectedTries, progress.triesPerSecond, progress.checkpoint,
    // progress.piecesByThread (pieces of 2^18 each thread has gone through), progress.foundBy (at the end)
}
spend.rawTransaction                            // checked; broadcast it once
spend.txid
```

| | |
|---|---|
| `Vault(entropy:level:network:)` | the vault of 32 bytes of entropy; the same bytes always give the same vault |
| `vault.address`, `witnessScript`, `scriptPubKey` | what to fund, and the script behind it |
| `VaultLevel.expectedTries`, `forgeryBits` | the average tries of a search, and the forger's bound in bits |
| `VaultFunding(transaction:payingTo:)` | the coin, read from the raw funding transaction |
| `VaultFunding(txid:vout:amount:)` | the coin from values you already trust |
| `vault.spend(funding:to:fee:options:progress:)` | the search; returns the checked raw transaction |
| `VaultSpendOptions(minimumFeeRate:threads:resumeFrom:)` | 1 sat/vB at the least by default; every core; a checkpoint to go on from |
| `vault.check(rawTransaction:funding:destination:fee:)` | the same check on any raw spend, for example a stored one before it is sent |
| `vault.spendVirtualSize(to:)` | to turn a fee rate into a fee |
| `vault.exportLockFile()` | the way out, below |
| `Vault.measureSearchSpeed(seconds:)` | tries per second on this device, measured |

### What the app has to get right

* **One vault, one payment in, one spend out.** A second payment to the same address cannot be released safely, and a
  second, different spend shows nine more openings: the security bound is for one. Show the address as single use.
  `VaultFunding(transaction:payingTo:)` refuses a funding transaction that pays the vault twice.
* **Never ask for a second spend with another destination or fee.** Asking again with the same funding, destination
  and fee is safe: the search is deterministic and returns the same bytes. Store the request before the first search
  and reuse it.
* **A broadcast that fails has still shown the openings** to the node it was sent to. `spend` therefore refuses
  beforehand what would not relay (a fee under 1 sat/vB, a payment under the dust limit, a script nodes do not relay
  to, an address of another network) and checks its result in full. What it cannot know is whether the coin is still
  unspent and whether the amount you gave is right. Read the coin from the raw funding transaction, and make sure it
  has a confirmation.
* **The fee cannot be raised afterwards.** Replacing the spend with one that pays more would be a second,
  different spend. Choose the fee with room to spare. If the spend still sits unconfirmed, send the very same
  bytes again, or let the wallet that receives the payment spend it onward with a higher fee (child pays for
  parent). The spend signals replaceability only because its sequence number carries the nonce.
* **Fresh entropy for every vault**, from the system's random number generator. Two vaults must not share entropy.
  The level and the network are part of the derivation, so the same bytes at another level or on another network
  give an unrelated vault, but do not rely on that.
* **The lock file is every secret in plain text.** Show or write it only when the owner asks, and never log it.
* **Searching.** The search runs on its own threads at user-initiated priority until it finds the spend or the task
  is cancelled. It does not survive the app being suspended. Keep the latest `progress.checkpoint` next to the
  stored request and pass it back in `VaultSpendOptions(resumeFrom:)`: the search then goes on where it stopped and
  still returns the same transaction. A checkpoint of another request is ignored.

## The levels

All three levels have the same script: 79 commitments, 9 positions, the first 4 pinned, 1,985 bytes, 201
operations. They differ in the exact length of the first position's short signature. A spend is 51 witness items
and about 1,060 virtual bytes.

| level | first length, then eight of 59 | forger's bound a try | tries on average |
|---|---|---|---|
| 64 | 58 bytes | 2^-64.09 | 57,000 (2^15.79) |
| 72 | 57 bytes | 2^-72.09 | 14.5 million (2^23.79) |
| 80 | 56 bytes | 2^-80.09 | 3.7 billion (2^31.79) |

The number of tries of one search is spread like a waiting time: half of all searches need less than 0.7 of the
average, one in ten more than 2.3 times, one in a hundred more than 4.6 times.

## How a vault is made (derivation, version 1)

This must never change: coins sit at the addresses it gives. `Tests/VaultKitTests/DerivationTests.swift` pins it
with vectors, and `Tests/VaultKitTests/Fixtures/derivation-reference.py` is the same derivation written a second
time, in Python, which the tests run and compare.

```
PRK          = HKDF-Extract(salt = "felt VaultKit v1", key = entropy)              SHA-256
block(l,i,n) = HKDF-Expand(PRK, info, 32 bytes)
info         = "felt VaultKit v1" || 00 || network || level || l || 00 || i || n
```

`network` is one byte (0 bitcoin, 1 signet, 2 regtest), `level` one byte (64, 72 or 80), `l` an ASCII label, `i`
and `n` four bytes each, most significant first. A uniform number below a bound is the first `block(l, i, n)`,
n = 0, 1, 2 and so on, that is below the bound after it is cut to the bound's number of bits.

1. **The order.** Start with the cells 0 to 78 in order. For i from 78 down to 1, exchange cell i with cell j, where
   j is uniform below i + 1 with label `order` and index i. Scalar k gets the cell at place k.
2. **The scalars.** With L = 2^247 - 1 (the largest distance any position accepts), cut the range from L + 1 to
   (q - 1) / 2 - L - 1 into 79 cells of equal width (the width rounded down). Scalar k is the lowest value of its
   cell, plus a margin of L + 1, plus a uniform number below the width less twice the margin, with label `scalar`
   and index k. Every scalar is then above L, has about 2^247 values of its own, any two are more than 2L apart,
   and any two sum to less than q - 2L: the windows around +s and -s of all scalars stay apart, also across zero
   and across q / 2. `Derivation.keepsSetupRule` checks this on every vault made or loaded.
3. **The ordinary key.** The first `block("key", 0, n)` that is above zero and below q.

Scalar k's opening is the signature (r, s_k) with SIGHASH_ALL, 60 bytes, where r is the first coordinate of G / 2.
Its commitment is HASH160 of the opening. The commitment of scalar 0 is pushed last, so it is the top of the pool.

## The search

A try is one transaction: version 2, one input, one output. The nonce is the locktime first (2^29 values from
500,000,000, all times in the past) and then the input's sequence number (bit 31 set, so it sets no relative time
lock). Nonces have an order, and the search returns the first one in that order that is a spend and may be
published, whatever the number of threads. That is what makes it repeatable.

For each try the script will see ten signature digests of the transaction. A position passes when twice the
difference of its two digests lies in a narrow window around one of the 158 values +s and -s. The first position's
window is the narrowest, so almost every try ends there, after two digests. The C kernel
(`Sources/CVaultSolver`) hashes those two digests from cached SHA-256 midstates with the ARM SHA-256 instructions,
four tries side by side, drops most tries on the top 64 bits alone, and goes on to the other positions only for the
few that pass. A portable C path does the same without the instructions (an Intel simulator); the tests check that
all paths agree with a search written in plain Swift.

Every hit the kernel reports is decided again in Swift from scratch (`SpendPlan.evaluate`): the digests, the
openings, the pool rule for indexes and pins, and the rule on what may be published: only a spend that leaves a
forger the fewest arrangements there can be, 120. About one solution in twenty leaves more and is passed over.

### Speed

Measured on an Apple M1 Max, by the threads' own CPU time:

| | tries a second |
|---|---|
| one performance core | 9.6 million |
| one efficiency core | 4.7 million |
| portable C, one performance core | 0.67 million |

The limit is the SHA-256 instructions themselves: a core finishes one compression about every 21 ns however the
tries are arranged, and a try costs five. An iPhone has two performance and four efficiency cores of the same kind
or newer, which suggests about 38 million tries a second while it stays cool: level 72 in under a second, level 80
in about a minute and a half on average. This is an estimate from a Mac; `Vault.measureSearchSpeed()` measures the
real figure on the device. A debug build searches at the same speed as a release build: the kernel is compiled
with optimisation in both.

## The check

`ScriptModel` runs the witness script instruction by instruction on the witness of the finished transaction, read
back from its bytes: every hash, all 37 signature checks with real ECDSA verification, the exact length of each
short signature, each pin's tag. It applies the consensus limits and the limits under which nodes relay a P2WSH
spend (items of at most 80 bytes, at most 100 of them, a script of at most 3,600 bytes, low s, compressed keys,
shortest pushes and numbers). It knows only the instructions the lock is made of and refuses anything else.

`SpendCheck` then makes sure the transaction is the one that was asked for (this coin, this destination, the
amount less the fee, a locktime in the past), that the witness has the lock's shape, and that the spend leaves 120
arrangements. A spend that fails is never returned; `spend` throws `VaultError.checkFailed`, which is a bug to
report.

## The way out

`vault.exportLockFile()` writes the vault in the lock-file format of Espresso's tools. If VaultKit's search ever
cannot produce a spend on a phone, the vault can be spent on a computer with their tool:

```sh
cd $PQSB_HOME/pqai-btc-everything/implementation-app
python3 -m qsb2 p2wsh spend LOCK.json --outpoint TXID:VOUT --amount SATS --to ADDRESS --fee SATS --funding FUND.hex
```

`EspressoToolTests.testTheirToolSpendsAVaultKitVault` does exactly this and passes the result to Bitcoin Core's
consensus library.

## Tests

```sh
swift test                              # everything this machine can run, about a minute
VAULTKIT_NO_REGTEST=1 swift test        # the same without touching the regtest network
VAULTKIT_LEVEL80=1 swift test --filter RegtestTests/testLevel80IsRelayedAndMined
VAULTKIT_SPEED=1 swift test -c release --filter SpeedTests
VAULTKIT_SOAK=1 swift test --filter SoakTests        # hundreds of vaults; one search checked nonce by nonce; minutes
```

Some tests compare against things outside the package and skip, with a message, when those are missing:

| needs | found by | tests |
|---|---|---|
| Espresso's PQSB tools, built | `PQSB_HOME`, default `~/Documents/GitHub/PQSB` | `EspressoToolTests`, `ConsensusTests` |
| `dev/pqsb/read-spend.py` of this repository | its place next to the package | `ConsensusTests` |
| felt's regtest network | `VAULTKIT_ESPLORA`, default `http://localhost:3000`, and `dev/regtest/regtest.sh` | `RegtestTests` |
| Python 3 | `python3` on the path | `DerivationTests.testASecondImplementationAgrees` |

`RegtestTests` funds two vaults and mines one block on each run.

The fixtures in `Tests/VaultKitTests/Fixtures` are public data: the two transactions of the mainnet spend of
3 December 2026, and three throwaway regtest locks made and spent by Espresso's tool
(`make-espresso-vectors.py` makes them again).

To check the iPhone build without a simulator:

```sh
xcodebuild -quiet -scheme VaultKit -destination 'generic/platform=iOS' -derivedDataPath .build/ios-derived build
```

## Things to know

* **Timing.** The 256-bit arithmetic in Swift and the search kernel are not constant time: how long a try takes
  depends on the secret scalars. The secrets never leave the device and the search does not talk to anyone, so this
  matters only to someone who can measure the device closely while it searches. The ordinary signature is made by
  secp256k1, which is constant time.
* **Memory.** The search's table of secrets is wiped when the search ends. A `Vault` value holds its secrets for as
  long as it lives; let it go when the work is done. `print` and `dump` of a vault show only its address.
* **Package flags.** `Package.swift` uses two unsafe flags: optimisation for the kernel in debug builds, and one
  warning switched off for the vendored library. Both are accepted for a package that is used by path, as here.
* **Size.** secp256k1 is built with the table sizes Bitcoin Core uses, about 1 MB in the app.

## What was learned from where

Espresso's source files (`qsb2/`, `solver/`) were not opened while this package was written. Everything came from:

* **Their documents and paper**: the idea, the four signature checks, the script's blocks and depths, the pool
  rule and the pins, the count of arrangements and the rule to publish only spends that leave 120, key generation,
  the nonce, the levels and their figures. Three ideas for the search also come from their notes on their own CPU
  solver (`docs/opt-cpu.md`): several tries at a time, a first test on the top bits of the digests, and threads
  that take pieces of work from a shared counter. The code for them here is this package's own.
* **Public transactions**: the exact bytes of the script and the order of the witness, from the mainnet spend
  `fa160ab0659890d7d6945f63fd84448b074f1592d476b4fed931254778cd57b4`.
* **Their lock files, read as data**: the eight fields of the JSON, that scalars are 64 hex digits, and that the
  first scalar's commitment is the one pushed last (found by hashing each scalar's opening and looking for it in
  the script).
* **Their command line, run as a black box**: `p2wsh new` and `p2wsh spend`, their `--help`, and the name of the
  file a spend is written to.

Where the documents leave something open, VaultKit made its own choice and says so: the exact cells of key
generation (their documents give the rule, not the numbers), the derivation from entropy, the order of the nonces,
and making the ordinary signature deterministic.
