# felt

A simple Bitcoin wallet. Native on iOS and Android.

felt holds on-chain bitcoin and nothing else: one seed phrase, one balance, an
address to receive on, and a way to send. You hold the keys. There are no
accounts, no mints and no Lightning.

## What it does

- **Receive.** The Receive tab shows a fresh address as a QR code. Copy it,
  share it, or request a specific amount.
- **Send.** Type an amount, paste or scan an address, pick how fast it should
  confirm, and send.
- **See what happened.** The wallet tab shows the balance and recent activity.
  Each payment opens to its details and a block explorer link.
- **Back up and restore.** A 12-word seed phrase, with an optional backup to
  iCloud Keychain on iPhone. App Lock protects access.

## How it works

Both apps use the [Bitcoin Dev Kit](https://github.com/bitcoindevkit/bdk)
through its Swift and Kotlin bindings. Addresses are native SegWit (BIP84).
Chain data comes from an Esplora server, `blockstream.info` by default with
`mempool.space` as its backup. You can
point felt at your own server in Settings, which keeps your addresses from
being seen by anyone else's.

The interface comes from the [Cashu Me](https://github.com/cashubtc/wallet)
native wallet, which felt is a fork of.

The product description, including the wallet rules both platforms follow, is
in [`docs/product/PRODUCT.md`](docs/product/PRODUCT.md).

## Development

| Directory | Contents |
| --- | --- |
| [`ios/`](ios/) | SwiftUI app, Xcode project and iOS tests |
| [`android/`](android/) | Kotlin and Jetpack Compose app and Android tests |
| [`docs/product/`](docs/product/) | Product description and design guidance |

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
`ANDROID_HOME` at it):

```sh
cd android
./gradlew --no-daemon :app:assembleDebug
```

### Testing

```sh
# iOS
cd ios && xcodebuild test -project felt.xcodeproj -scheme felt \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
  -only-testing:feltTests

# Android
cd android && ./gradlew --no-daemon :app:testDebugUnitTest
```

## Security

Report vulnerabilities privately. See [SECURITY.md](SECURITY.md).

## License

[MIT](LICENSE)
