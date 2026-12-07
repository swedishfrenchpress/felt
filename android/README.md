# felt for Android

A simple, self-custodial Bitcoin wallet. It holds on-chain bitcoin only: one
seed phrase, one balance, an address to receive on, and a way to send. It also
has the quantum vault.

Built with Kotlin and Jetpack Compose for Android 8 and later, on the
[Bitcoin Dev Kit](https://github.com/bitcoindevkit/bdk) (BDK). The product is
described in [docs/product/PRODUCT.md](../docs/product/PRODUCT.md), the design
system in [docs/android/DESIGN-ANDROID.md](../docs/android/DESIGN-ANDROID.md),
and the vault in [docs/product/VAULT.md](../docs/product/VAULT.md).

The vault has moved bitcoin in and back on an emulator on a private test
network. It has not been tried on a real Android phone or on mainnet.

## Building

You need a JDK, 17 or later, and an Android SDK (point `local.properties` or
`ANDROID_HOME` at it). Gradle runs on JDK 21 and fetches it if it is missing.

```sh
./gradlew --no-daemon :app:assembleDebug
```

Useful checks:

```sh
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon :app:lintDebug
```

For a signed release build, copy `keystore.properties.example` to
`keystore.properties` and fill it in. Neither that file nor a keystore is ever
committed.

## Layout

- `app/src/main/java/com/swedishfrenchpress/felt/App`: application, activity,
  dependencies
- `.../Core`: the wallet engine (BDK), the vault's manager, settings, app lock
- `.../Models`: plain values the screens draw
- `.../ui`: Compose screens and components
- [`vaultkit/`](vaultkit): the vault's engine, a Kotlin library with its own
  Gradle project
- `macrobenchmark/`: performance measurements
