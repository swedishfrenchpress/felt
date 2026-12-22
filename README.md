<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/readme/icon-dark.png">
    <img src="docs/readme/icon.png" width="96" alt="felt's app icon: a lowercase f drawn in fused grid cells">
  </picture>
</p>

# felt

A simple Bitcoin wallet with a quantum vault built in. Native on iPhone and
Android.

[Website](https://www.feltwallet.com/),
[iPhone on TestFlight](https://testflight.apple.com/join/4KSKmFhw),
[Android APK](https://github.com/swedishfrenchpress/felt/releases/latest).

<p align="center">
  <img src="docs/readme/wallet.png" width="260" alt="The Wallet tab: the balance, the quantum vault and recent activity">
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/readme/vault.png" width="260" alt="Opening the vault: nine of the 79 secrets lit, and one lane of finished work for each of the phone's six cores">
</p>

felt holds on chain bitcoin and nothing else: one seed phrase, one balance, an
address to receive on, and a way to send. You hold the keys. There are no
accounts, no mints and no Lightning.

It also has a quantum vault: a place inside the wallet where bitcoin is locked
mostly by hashes, so that forging a signature, as a quantum computer could, is
no longer enough to take it. The phone makes the vault and opens it again by
itself. No computer is needed.

**felt is experimental.** The vault is new, unaudited research. Only put in an
amount you could lose.

## What it does

- **Receive.** The Receive tab shows an address ready to be paid, as a QR code
  with the whole address under it. Copy it or share it. When a payment arrives,
  its amount takes the QR code's place.
- **Send.** Type an amount, paste or scan an address, pick how fast it should
  confirm (about 10 minutes, 1 hour or 1 day), review, and send.
- **See what happened.** The Wallet tab shows the balance and recent activity.
  Each payment opens to its details and a block explorer link. Tapping the
  balance switches it between bitcoin, your currency, and hidden. On iPhone a
  Live Activity follows a payment to six confirmations.
- **Protect bitcoin in the quantum vault.** Move bitcoin from the balance into
  the vault and move it back later. See [The quantum vault](#the-quantum-vault).
- **Back up and restore.** A 12-word seed phrase covers everything, the vault
  included. On iPhone it can also be saved to iCloud Keychain. App lock uses
  Face ID, a fingerprint or the passcode.
- **Choose your server.** felt asks a public server about your addresses and
  switches to a second one when the first does not answer. You can pick another
  from a list or use your own, which keeps your addresses to yourself.
- **Choose your network.** Bitcoin or Signet, in every build. Developers also
  get Regtest in the Simulator.
- **Choose a look.** On iPhone, the Tulip theme draws every block as a bud or a
  bloom, with an app icon to match.

## The quantum vault

Bitcoin is normally guarded by a signature. A large enough quantum computer
could forge one. A vault adds a guard of hashes, which are not known to fall to
quantum computers: its script commits to 79 secrets, and a spend must reveal
the nine that happen to fit that exact transaction. A spend still carries one
ordinary signature, which stays hidden until then, and forging it is not
enough.

The design is PQSB, Practical Quantum Safe Bitcoin, by
[Espresso Systems](https://github.com/EspressoSystems/PQSB). It is an ordinary
Bitcoin script that today's nodes relay and mine, so it needs no change to
Bitcoin.

### Using it

1. On the Wallet tab, tap **Quantum vault**.
2. Tap **Move bitcoin in**, type an amount (10,000 sat or more) and send. This
   is the ordinary Send screen with the vault as the recipient.
3. Wait for one block, about ten minutes. The vault goes from "Moving in" to
   "Protected".
4. Tap **Move back to wallet**. The phone searches for the one transaction that
   opens the vault, then sends it. Keep felt open while it searches, or pause
   and resume later. The vault's card grows to show the tries so far, the
   phone's speed and the average; Details for nerds adds the 256-square ledger
   and live core strips.
5. Wait for one more block. The bitcoin is back in the wallet, less the network
   fee.

While it waits, the vault's screen says in plain words what is happening. Once
the bitcoin is moving back out, **Checked by Espresso** shows what Espresso
Systems' own public list says about the spend, and links to their explorer so
you can check it somewhere that is not felt.

### What to know

- **A vault is used once.** Bitcoin moves in all at once and back out all at
  once. felt makes a new vault for the next time, by itself.
- **Moving back costs more.** The transaction that opens a vault is about seven
  times the size of an ordinary payment: about 2,120 sat at 2 sat/vB. The fee
  is fixed before the search and cannot be raised afterwards.
- **The least a vault takes is 10,000 sat,** so that what comes back is worth
  the fee.
- **Your 12 words cover the vault.** Its secrets are worked out from the words,
  and what it holds is read from the wallet's own payments.
- **Only bitcoin in the vault is protected.** In the wallet it is ordinary
  bitcoin.
- **Level 80 security.** felt uses level 80, Espresso's default and stated
  minimum for SegWit with real value: about 3.7 billion tries on average to
  open, and at most a 1 in 2^80 chance per try for a forger once the spend is
  public while it waits for a block.
- **The proof does not cover every choice.** felt, like Espresso's own lock,
  varies the transaction's locktime and sequence number to search. Their paper
  states its bound for a different kind of nonce. See
  [where felt differs from the paper](docs/product/VAULT.md#where-felt-differs-from-the-paper).

### What has been shown

- felt's first vault on Bitcoin mainnet, from a real iPhone, on 6 December
  2026: 17,866 sat moved in in block 978,957 and back out in block 978,959.
  Espresso's explorer lists the spend and passes it on every check it runs:
  <https://quantum.espressosys.com/#28968c13bb8b774b37125fb3805c62f81e406d366b1f4a09466c29059ce9e2fd>
- Two full level 72 cycles on Bitcoin mainnet from a real Android phone
  (OnePlus 15, Android 17), on 8 December 2026, including uninstalling while
  the second move-in was still unconfirmed, restoring from the 12 words alone,
  finding the spend in 0.26 seconds (10.1 million tries on 8 cores), and moving
  back. Both spends passed Espresso's consensus verifier and the first was
  indexed on Espresso's explorer as `p2wsh-pins`, level 72 (72.09 bits).
- Spends made by felt's engine are accepted by Bitcoin Core's consensus
  library, and refused when changed by one satoshi.
- Espresso's own tool can spend a vault made by felt's engine.

### What it is not

- **Not audited.** Neither the design nor felt's engine.
- **Not Espresso's code, and not endorsed by them.** felt's engine was written
  for felt from their published design. Nothing of theirs is copied into it.

The full description, with the numbers, is in
[`docs/product/VAULT.md`](docs/product/VAULT.md).

## How it works

Both apps use the [Bitcoin Dev Kit](https://github.com/bitcoindevkit/bdk)
through its Swift and Kotlin bindings. Addresses are native SegWit (BIP84). The
seed is 12 words with no passphrase, kept in the iOS Keychain or the Android
Keystore.

Chain data comes from an Esplora server: `blockstream.info` by default, with
`mempool.space` as its backup. A server you set yourself is never swapped for
another.

The vault's engine is felt's own, once for each platform:

- [`ios/VaultKit`](ios/VaultKit) is a Swift package with a small C search
  kernel. It makes a vault, finds its one spend on the phone's processor, and
  checks that spend against a model of the script before handing it back.
- [`android/vaultkit`](android/vaultkit) is the same engine in Kotlin, held to
  the Swift one by tests: the same vault and the same transaction, byte for
  byte.

The website's "How the vault works" explains all of this, and its Nerd mode
goes through the lock in Espresso's own terms, with a link to the source beside
each part.

felt began as a fork of the [Cashu Me](https://github.com/cashubtc/wallet)
native wallet and has since become its own app; see `NOTICE` for the credit.

The product description, including the wallet rules both platforms follow, is
in [`docs/product/PRODUCT.md`](docs/product/PRODUCT.md).

## Development

| Directory | Contents |
| --- | --- |
| [`ios/`](ios/) | SwiftUI app, Xcode project and iOS tests |
| [`ios/VaultKit/`](ios/VaultKit/) | The vault's engine for iPhone, a Swift package |
| [`android/`](android/) | Kotlin and Jetpack Compose app and Android tests |
| [`android/vaultkit/`](android/vaultkit/) | The vault's engine for Android, a Kotlin library |
| [`docs/product/`](docs/product/) | Product description, the vault's description and design guidance |
| [`docs/brand/`](docs/brand/) | The app icon's SVG masters |
| [`dev/regtest/`](dev/regtest/) | A private Bitcoin network in Docker, for testing with coins worth nothing |
| [`dev/pqsb/`](dev/pqsb/) | A reader that checks a vault's spend from outside the app, and notes on Espresso's own tools |
| [`dev/prototypes/`](dev/prototypes/), [`dev/tulip/`](dev/tulip/) | Design studies, not part of either app |
| [`website/`](website/) | The static page at feltwallet.com |

### Building

iOS needs Xcode with the iOS 18 SDK or later:

```sh
cd ios
xcodebuild -project felt.xcodeproj \
  -scheme felt \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
  build
```

The Xcode project is generated from [`ios/project.yml`](ios/project.yml) with
[XcodeGen](https://github.com/yonaskolb/XcodeGen). Source folders are synced,
so adding or removing a Swift file needs no project change. Run
`xcodegen generate` in `ios/` only after editing `project.yml`.

To run on a device, copy `ios/Config/Local.xcconfig.example` to
`ios/Config/Local.xcconfig` and set your Apple team ID. That file is not
committed.

Android needs a JDK, 17 or later, and an Android SDK (point `local.properties`
or `ANDROID_HOME` at it). Gradle runs on JDK 21 and fetches it if it is
missing. The app runs on Android 8 and later:

```sh
cd android
./gradlew --no-daemon :app:assembleDebug
```

### Testing

`scripts/check.sh` runs every unit test below, and GitHub runs the same script
on each pull request. Add `ios` or `android` for one side only. It needs Rust,
and `cargo-ndk` for Android, to build SHRINCSnet's engine.

```sh
scripts/check.sh
```

The parts, one at a time:

```sh
# iOS app
cd ios && xcodebuild test -project felt.xcodeproj -scheme felt \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
  -only-testing:feltTests

# Android app
cd android && ./gradlew --no-daemon :app:testDebugUnitTest

# The vault's engines, on a computer, without the apps
cd ios/VaultKit && VAULTKIT_NO_REGTEST=1 swift test
cd android/vaultkit && ./gradlew test
```

Some engine tests compare against Bitcoin Core's consensus library and
Espresso's tools. They are skipped, and say so, when those are not built on the
machine. Each engine's README lists what its tests need.

To try the whole wallet with coins worth nothing, start the private network
and choose Regtest under Settings, Network. The iOS simulator and the Android
emulator already point at it:

```sh
dev/regtest/regtest.sh up                # start it and mine spendable coins
dev/regtest/regtest.sh fund <address>    # pay an address
dev/regtest/regtest.sh mine 1            # mine a block
```

## Security

Report vulnerabilities privately. See [SECURITY.md](SECURITY.md).

## License

The source code is licensed under the [Apache License 2.0](LICENSE). See
[NOTICE](NOTICE) for copyright and third-party attributions.

The **felt** and **felt wallet** names, logos, app icons, and related brand
assets are **All Rights Reserved** and are not covered by the Apache License
2.0. Forks and redistributions must use a distinct name and branding. See
[TRADEMARKS.md](TRADEMARKS.md).

The vault's design and paper are Espresso Systems'. Since 7 December 2026 their
implementation and Lean proofs are MIT licensed; their paper and explorer are
not. felt contains none of their code.

The iPhone engine vendors
[bitcoin-core/secp256k1](https://github.com/bitcoin-core/secp256k1) (MIT). The
Android engine uses [ACINQ's secp256k1-kmp](https://github.com/ACINQ/secp256k1-kmp)
(Apache License 2.0).
