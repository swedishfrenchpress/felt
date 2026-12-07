# VaultKit for Android

The engine behind felt's quantum vault, in Kotlin. It makes a vault, finds the vault's one spend by searching on the
phone's CPU, and checks that spend against a model of the script before it hands it back. It has no user interface,
no networking and no storage, and it never logs.

It is a port of the iPhone engine, the Swift package at `ios/VaultKit`, and is held to it by tests: the same 32
bytes give the same vault, and the same request gives the same transaction, byte for byte. Read that package's
README for the scheme itself (Espresso Systems' PQSB, the SegWit lock with pins), the derivation in words, the
levels and the rules. This file says what is different here.

**This is new and unaudited, like the scheme it implements. Do not put more in a vault than you can afford to lose.**

It is a plain JVM library with its own Gradle project, so it builds and tests on a computer, without the app, an
emulator or a phone:

```sh
cd android/vaultkit
./gradlew test
```

## Where the code comes from

Everything here is felt's own, written from `ios/VaultKit`, which is felt's own too. Nothing is copied or
translated from Espresso's repository, which had no licence when this was written (since 7 December 2026 their
implementation and Lean proofs are MIT licensed); their tools are only run from the outside by some tests, to
compare results.

The curve arithmetic is [ACINQ's secp256k1-kmp](https://github.com/ACINQ/secp256k1-kmp) 0.24.0, Apache License
2.0, pinned to that exact version. It is bitcoin-core/secp256k1 0.8.0 (MIT licence) behind JNI: the same release of
the same library the iPhone engine vendors. It is the only dependency. The hashes are the platform's SHA-256 and
this library's own RIPEMD-160, HMAC and HKDF.

The fast search kernel is the iPhone engine's C code, used in place from `ios/VaultKit/Sources/CVaultSolver`, with
a small file of JNI in `native/` to reach it.

## Using it

```kotlin
import com.swedishfrenchpress.felt.vaultkit.*

// 1. The 32 bytes of the wallet's vault number 0, from its 12 words. They are the vault.
val entropy = VaultEntropy.fromWords(mnemonic, VaultNetwork.BITCOIN, index = 0)
val vault = Vault(entropy, VaultLevel.LEVEL_72, VaultNetwork.BITCOIN)
vault.address                                   // fund this, once

// 2. Later: the coin, from the raw funding transaction.
val funding = VaultFunding.fromTransaction(rawFundingTransaction, payingTo = vault)

// 3. Find the spend. The call blocks; cancelling the coroutine stops the search.
val to = VaultDestination.Address(destination)
val size = vault.spendVirtualSize(to)           // about 1,060 vB
val spend = runInterruptible(Dispatchers.Default) {
    vault.spend(funding, to, fee = size.toULong() * 2uL) { progress ->
        // about ten times a second, from a search thread
        // progress.tries, progress.expectedTries, progress.triesPerSecond, progress.checkpoint
    }
}
spend.rawTransaction                            // checked; broadcast it once
spend.txid
```

| | |
|---|---|
| `VaultEntropy.fromWords(mnemonic, network, index)` | the app's part of the derivation: the 32 bytes of a wallet's vault |
| `Vault(entropy, level, network)` | the vault of 32 bytes of entropy; the same bytes always give the same vault |
| `vault.address`, `witnessScript`, `scriptPubKey` | what to fund, and the script behind it |
| `VaultLevel.expectedTries`, `forgeryBits` | the average tries of a search, and the forger's bound in bits |
| `VaultFunding.fromTransaction(raw, payingTo)` | the coin, read from the raw funding transaction |
| `VaultFunding.of(txid, vout, amount)` | the coin from values you already trust |
| `vault.spend(funding, destination, fee, options, progress)` | the search; returns the checked raw transaction |
| `VaultSpendOptions(minimumFeeRate, threads, resumeFrom)` | 1 sat/vB at the least by default; every core; a checkpoint to go on from |
| `vault.check(rawTransaction, funding, destination, fee)` | the same check on any raw spend, for example a stored one before it is sent |
| `vault.spendVirtualSize(destination)` | to turn a fee rate into a fee |
| `vault.exportLockFile()` | the way out: the vault as a lock file Espresso's tool spends |
| `VaultSearchCheckpoint.encode()`, `decode(text)` | a checkpoint as a line of text, to store |
| `Vault.measureSearchSpeed(seconds)` | tries per second on this device, measured |
| `Vault.usesHardwareSha256` | whether the search runs on the processor's SHA-256 instructions (the native kernel) |

Amounts and counts are `ULong`, output numbers and nonces `UInt`, as in BDK's Kotlin API. What is refused is thrown
as a `VaultError`: `FeeTooLow(minimum)`, `PaymentTooSmall(minimum)`, `AddressOnAnotherNetwork` and so on, each with
a plain message.

### Putting it in the app

The library is a Gradle build of its own. The app can take it in as an included build:

```kotlin
// android/settings.gradle.kts
includeBuild("vaultkit")

// android/app/build.gradle.kts
dependencies {
    implementation("com.swedishfrenchpress.felt:vaultkit")
    implementation("fr.acinq.secp256k1:secp256k1-kmp-jni-android:0.24.0")   // the native curve code for phones
}
```

The second line is needed: this library only names the curve library's API, and the native code is chosen by
whoever uses it (`secp256k1-kmp-jni-android` in the app, the artifacts for computers in the tests here). Two things
to know about that version:

* secp256k1-kmp 0.24.0 is built with Kotlin 2.3.10, so it brings `kotlin-stdlib` 2.3.10 into the app. This library
  is compiled with Kotlin 2.2.21, the app's compiler, which reads it without complaint.
* `secp256k1-kmp-jni-jvm`, the artifact that gathers the native code for computers, is published for Java 21 and
  up. The tests here take its three parts instead, which are not.

That is enough for a working vault: the search then runs on the kernel written in Kotlin. For the fast kernel the
app also builds this library's native code, by naming its CMake file:

```kotlin
// android/app/build.gradle.kts
android {
    defaultConfig { ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") } }
    externalNativeBuild { cmake { path = file("../vaultkit/native/CMakeLists.txt") } }
}
```

That packs `libvaultkit.so` into the app, and the engine finds it on its own: `Vault.usesHardwareSha256` is then
true on a phone whose processor has the SHA-256 instructions, and the search is about fourteen times faster. Where
the library or the instructions are missing the Kotlin kernel is used, with the same results. The code shrinker
needs no rule from the app: the library carries its own, which keeps the names the C code looks for.

The library uses nothing of Java that Android 8 (API 26, the app's minimum) does not have. A plain JVM build
cannot say so by itself, so that was checked once against Android's list of what arrived in which version.

### Threads

`vault.spend` blocks its caller until the search is over, and runs the search on threads of its own, one for each
core unless `threads` says otherwise. Never call it on the main thread. It is stopped by interrupting the calling
thread; it then waits until every search thread has ended and throws `InterruptedException`. Inside
`runInterruptible` that is what cancelling the coroutine does. `progress` is called from a search thread, one call
at a time; hand the value to the main thread before touching the screen. An exception thrown by `progress` ends the
search and comes out of `spend`.

Android stops an app's work soon after it leaves the screen. A level 72 search is over in seconds to a few minutes
(see the speeds below); a longer one needs a foreground service, or the checkpoint: keep the latest
`progress.checkpoint` next to the stored request, and pass it back in `VaultSpendOptions(resumeFrom = ...)`.

### What the app has to get right

The rules of the iPhone engine hold here word for word; its README has them in full. In short:

* **One vault, one payment in, one spend out.** Show the address as single use.
* **Never ask for a second spend with another destination or fee.** Store the request (coin, destination, fee)
  before the first search and reuse it. Asking again with the same request is safe: the search is deterministic.
* **Store the spend once it is found, and send those bytes.** Do not search again when the bytes are at hand.
* **A broadcast that fails has still shown the openings.** Read the coin from the raw funding transaction, and make
  sure it has a confirmation.
* **The fee cannot be raised afterwards.** Choose it with room to spare.
* **The lock file is every secret in plain text.** Show or write it only when the owner asks, and never log it.
* **A checkpoint is trusted.** It says "the first so many transactions hold no spend". Store it as the engine gave
  it. One that claims more than was searched makes the search pass over the true spend and return a later one.

## The same as on iPhone

The same 12 words have to open the same vault on either phone, and both phones have to find the same spend: two
different spends of one vault would show eighteen openings where the security bound is for nine. The tests pin:

| | |
|---|---|
| the app's entropy | ten vectors made with Python's `hmac` and `hashlib`, and with the iPhone app's own call |
| the derivation | the iPhone engine's eighteen vectors (address and a hash of every secret), its vault in detail, and its second implementation in Python |
| the script | Espresso's three lock files of the iPhone engine's fixtures, the mainnet spend of 3 December 2026, nine fresh locks from their tool |
| the spend | thirteen requests and the iPhone engine's spends for them, byte for byte: six at level 64, six at level 72, one at level 80 |
| what is passed over | 303 transactions of forty vaults in which every position has an opening, each decided as the iPhone engine decides it: 120 spends, 183 that may not be published |
| the lock file | the same file as the iPhone engine writes, by its hash |

`ios/VaultKit/Tests/VaultKitTests/KotlinFixtureTests.swift` writes the two fixture files from the iPhone engine:

```sh
cd ios/VaultKit
VAULTKIT_KOTLIN_FIXTURES=$PWD/../../android/vaultkit/src/test/resources/fixtures/swift-spends.json \
VAULTKIT_KOTLIN_HITS=$PWD/../../android/vaultkit/src/test/resources/fixtures/swift-hits.json \
swift test --filter KotlinFixtureTests
```

## The search

The search is the iPhone engine's: nonces in the same order (the locktime first, then the sequence number), cut
into pieces that threads take from a shared counter, and the first nonce in order that is a spend and may be
published wins, whatever the number of threads and the size of a piece (2^18 for the native kernel, as on iPhone,
and 2^15 for the Kotlin kernel, so that a slow core never holds up a spend a fast one has found for long). Every hit of the inner loop is decided again from scratch
(`SpendPlan.evaluate`) and the finished bytes are checked (`SpendCheck`, `ScriptModel`) before anything is
returned.

The inner loop sits behind a small interface, `SearchKernel`: it is handed the table of the vault's windows and the
ten digests' midstates, and asked for the first hit in a stretch of locktimes. There are two:

* `KotlinKernel` runs anywhere: SHA-256 from the cached midstates, one try at a time, on plain integers.
* `NativeKernel` is the C kernel of the iPhone engine through JNI: the ARM SHA-256 instructions, four tries side
  by side. `native/vaultkit_jni.c` carries the numbers across, which are laid out alike on both sides (four 64-bit
  limbs, least significant first), and asks the processor whether it has the instructions before one is used.

`Kernels.best` picks the native one when its library is loaded and the processor can run it. Both report the same
hits; the tests hold them against each other, and against the iPhone engine's list of hits.

### Speed

Measured on an Apple M1 Max, OpenJDK 17, with `VAULTKIT_SPEED=1 ./gradlew test --tests '*SpeedTest' --tests '*NativeKernelTest'`:

| | tries a second |
|---|---|
| Kotlin kernel, one performance core | 0.70 million |
| Kotlin kernel, one efficiency core | 0.26 million |
| Kotlin kernel, every core (8 performance, 2 efficiency) | 4 to 5 million |
| native kernel, one performance core | 9.8 million |
| native kernel, every core | 70 to 78 million |

The Kotlin kernel is as fast as the iPhone engine's portable C (0.67 million), and the native kernel as fast as the
iPhone engine itself (9.6 million): it is the same code. The level 80 spend of the fixtures, 4.65 billion tries in,
was found from the first nonce in 68 seconds on the native kernel.

What that suggests for a mid-range Android phone is an estimate, not a measurement: nothing here was run on a
phone. Such a phone has four cores somewhat under half as fast as an M1 performance core and four much slower
ones, and Android's compiler makes slower code of a loop like this than the JVM on a Mac does. That puts the Kotlin
kernel at somewhere between half a million and one million tries a second on all cores, less once the phone warms
up. With the SHA-256 instructions the same phone should reach ten to twenty million.

| level | tries on average | Kotlin kernel, on average | native kernel, on average |
|---|---|---|---|
| 64 | 57,000 | at once | at once |
| 72 | 14.5 million | 15 to 30 seconds | about a second |
| 80 | 3.7 billion | one to two hours | three to six minutes |

The number of tries of one search is spread like a waiting time: half of all searches need less than 0.7 of the
average, one in ten more than 2.3 times, one in a hundred more than 4.6 times. So level 72 is usable with the
Kotlin kernel alone, with the occasional search of a minute or two. Level 80 is not: it needs the native kernel,
and even then a search of several minutes that has to survive the app leaving the screen.
`Vault.measureSearchSpeed()` gives the real figure on a device.

## The check

As on iPhone. `ScriptModel` runs the witness script instruction by instruction on the witness of the finished
transaction, read back from its bytes, with every hash and all 37 signature checks done for real, and applies the
consensus limits and the limits under which nodes relay a P2WSH spend. `SpendCheck` then makes sure the transaction
is the one that was asked for (this coin, this destination, the amount less the fee, a locktime in the past), that
the witness has the lock's shape, and that the spend leaves 120 arrangements. A spend that fails is never returned;
`spend` throws `VaultError.CheckFailed`, which is a bug to report.

## The way out

`vault.exportLockFile()` writes the vault in the lock-file format of Espresso's tools, the same file the iPhone
engine writes. If the search ever cannot produce a spend on a phone, the vault can be spent on a computer with
their tool:

```sh
cd $PQSB_HOME/pqai-btc-everything/implementation-app
python3 -m qsb2 p2wsh spend LOCK.json --outpoint TXID:VOUT --amount SATS --to ADDRESS --fee SATS --funding FUND.hex
```

`EspressoToolTest.theirToolSpendsAVaultKitVault` does exactly this and passes the result to Bitcoin Core's
consensus library.

## Tests

```sh
./gradlew test                                       # everything this machine can run, under a minute
native/build-host.sh                                 # builds the native kernel for this computer's JVM; then:
./gradlew test                                       # the same on the native kernel, and the native kernel's own tests
VAULTKIT_KERNEL=kotlin ./gradlew test                # on the Kotlin kernel all the same
VAULTKIT_SLOW=1 ./gradlew test                       # also the two longer level 72 searches, and level 80 in full
VAULTKIT_SPEED=1 ./gradlew test --tests '*SpeedTest' # tries a second
```

Some tests compare against things outside this folder. Each is skipped, with a message that begins with SKIPPED,
when what it needs is missing:

| needs | found by | tests |
|---|---|---|
| Espresso's PQSB tools, built | `PQSB_HOME`, default `~/Documents/GitHub/PQSB` | `EspressoToolTest`, `ConsensusTest` |
| `dev/pqsb/read-spend.py` of this repository | two folders above this one | `ConsensusTest.feltsReaderPassesOurSpends`, `AddressTest` |
| Python 3 | `python3` on the path | the second implementations in `DerivationTest` and `VaultEntropyTest` |
| the iPhone engine's fixtures | `ios/VaultKit` of this repository | `EspressoVectorTest.theFixturesAreTheIPhoneEnginesOwn` |
| the native kernel, built for this computer | `native/build-host.sh` (a C compiler and a JDK) | `NativeKernelTest` |

Nothing here uses a phone, an emulator or the regtest network.

## Things to know

* **Timing.** The arithmetic and the search kernel are not constant time: how long a try takes depends on the
  secret scalars. The secrets never leave the device and the search does not talk to anyone, so this matters only
  to someone who can measure the device closely while it searches. The ordinary signature is made by secp256k1,
  which is constant time.
* **Memory.** The search's table of secrets is overwritten when the search ends. Beyond that the JVM gives no way
  to wipe a secret: a `Vault` holds its scalars as `BigInteger` values until the garbage collector takes them, and
  may leave copies behind. Let a vault go when the work is done. `toString` of a vault shows only its address.
* **The native kernel has not run on a phone.** Its C code is the iPhone engine's, its JNI file is tested on a
  Mac's JVM, and it compiles for the four Android processor families with the NDK. Nothing here was run on a
  device or an emulator, so the first run on a phone is still to be made, and `usesHardwareSha256` and
  `measureSearchSpeed` are the things to look at then.
* **Level 80 in full was searched on the native kernel only.** The iPhone engine's level 80 spend lies 4.65
  billion tries in, across nine sequence numbers. With the native kernel the search from the first nonce ends on
  the same bytes. With the Kotlin kernel the tests check the bytes at that nonce and a search taken up a little in
  front of it; the two kernels are held against each other on shorter stretches.
* **The words.** `VaultEntropy.normalize` lowercases and single-spaces a phrase as the iPhone app does. The two
  platforms lowercase plain ASCII letters alike, which is all a seed phrase holds.
