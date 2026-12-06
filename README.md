<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/readme/icon-dark.png">
    <img src="docs/readme/icon.png" width="96" alt="felt's app icon: a lowercase f drawn in fused grid cells">
  </picture>
</p>

# felt

A simple Bitcoin wallet with a quantum vault built in. Native on iPhone and
Android.

<p align="center">
  <img src="docs/readme/wallet.png" width="260" alt="The Wallet tab: the balance and recent activity">
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/readme/vault.png" width="260" alt="The quantum vault holding bitcoin: its locked block beside the newest blocks on the chain">
</p>

felt holds on-chain bitcoin and nothing else: one seed phrase, one balance, an
address to receive on, and a way to send. You hold the keys. There are no
accounts, no mints and no Lightning.

It also has a quantum vault: a place inside the wallet where bitcoin is locked
by hashes instead of by a signature a quantum computer could forge. The phone
makes the vault and opens it again by itself. No computer is needed.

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
  balance switches it between bitcoin, your currency, and hidden.
- **Protect bitcoin in the quantum vault.** Move bitcoin from the balance into
  the vault and move it back later. See [The quantum vault](#the-quantum-vault).
- **Back up and restore.** A 12-word seed phrase covers everything, the vault
  included. On iPhone it can also be saved to iCloud Keychain. App lock uses
  Face ID, a fingerprint or the passcode.
- **Choose your server.** felt asks a public server about your addresses and
  switches to a second one when the first does not answer. You can pick another
  from a list or use your own, which keeps your addresses to yourself.
- **Choose your network.** Bitcoin, Signet or Regtest, in every build.

## The quantum vault

Bitcoin is normally guarded by a signature. A large enough quantum computer
could forge one. A vault guards bitcoin with hashes instead, which are not
known to fall to quantum computers.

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
   opens the vault, then sends it. Keep felt open while it searches.
5. Wait for one more block. The bitcoin is back in the wallet, less the network
   fee.

While it waits, the vault's screen says in plain words what is happening, and
links to the spend on Espresso's own explorer so you can check it somewhere
that is not felt.

### What to know

- **A vault is used once.** Bitcoin moves in all at once and back out all at
  once. felt makes a new vault for the next time, by itself.
- **Moving back costs more.** The transaction that opens a vault is about seven
  times the size of an ordinary payment: about 2,100 sat at 2 sat/vB. The fee
  is fixed before the search and cannot be raised afterwards.
- **The least a vault takes is 10,000 sat,** so that what comes back is worth
  the fee.
- **Your 12 words cover the vault.** Its secrets are worked out from the words,
  and what it holds is read from the wallet's own payments.
- **Only bitcoin in the vault is protected.** In the wallet it is ordinary
  bitcoin.

### What has been shown

- felt's first vault on Bitcoin mainnet, from a real iPhone, on 6 December
  2026: 17,866 sat moved in in block 978,957 and back out in block 978,959.
  Espresso's explorer lists the spend and passes it on every check it runs:
  <https://quantum.espressosys.com/#28968c13bb8b774b37125fb3805c62f81e406d366b1f4a09466c29059ce9e2fd>
- Spends made by felt's engine are accepted by Bitcoin Core's consensus
  library, and refused when changed by one satoshi.
- Espresso's own tool can spend a vault made by felt's engine.

### What it is not

- **Not audited.** Neither the design nor felt's engine.
- **Not Espresso's code, and not endorsed by them.** felt's engine was written
  for felt from their published design. Nothing of theirs is copied into it.
- **Not yet tried on a real Android phone.** The Android app has the vault, with
  an engine that gives the same vaults and the same spends as the iPhone one.
  It has moved bitcoin in and back on an emulator on a private test network,
  not yet on a phone or on mainnet.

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

felt uses the vault at level 72, where the search is about 14.5 million tries
on average. Espresso's default is level 80, about 3.7 billion tries.

The interface comes from the [Cashu Me](https://github.com/cashubtc/wallet)
native wallet, which felt is a fork of.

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
| [`docs/brand/`](docs/brand/) | The app icon's SVG masters, light and dark |
| [`dev/regtest/`](dev/regtest/) | A private Bitcoin network in Docker, for testing with coins worth nothing |
| [`dev/pqsb/`](dev/pqsb/) | A reader that checks a vault's spend from outside the app, and notes on Espresso's own tools |
| [`website/`](website/) | The static page for the research build |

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

Android needs JDK 17 and an Android SDK (point `local.properties` or
`ANDROID_HOME` at it). The app runs on Android 8 and later:

```sh
cd android
./gradlew --no-daemon :app:assembleDebug
```

### Testing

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

[MIT](LICENSE)

The iPhone engine vendors
[bitcoin-core/secp256k1](https://github.com/bitcoin-core/secp256k1) (MIT). The
Android engine uses [ACINQ's secp256k1-kmp](https://github.com/ACINQ/secp256k1-kmp)
(Apache License 2.0).
