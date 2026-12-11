# felt for iOS

A simple, self-custodial Bitcoin wallet. It holds on-chain bitcoin only: one
seed phrase, one balance, an address to receive on, and a way to send.

Built with SwiftUI for iOS 18 and later, on the
[Bitcoin Dev Kit](https://github.com/bitcoindevkit/bdk-swift) (BDK). The
product is described in [docs/product/PRODUCT.md](../docs/product/PRODUCT.md)
and the design system in [docs/product/DESIGN.md](../docs/product/DESIGN.md).

## Building

The Xcode project is generated from `project.yml` with
[XcodeGen](https://github.com/yonaskolb/XcodeGen). Source folders are synced
folders, so adding, moving or deleting a Swift file needs no project edit.
Regenerate only when `project.yml` changes:

```sh
xcodegen generate
```

Open `felt.xcodeproj` in Xcode, or build for a simulator from this folder:

```sh
xcodebuild -project felt.xcodeproj -scheme felt \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
  -derivedDataPath DerivedData build
```

Swift Package Manager resolves BitcoinDevKit on the first build. To run on a
device, copy `Config/Local.xcconfig.example` to `Config/Local.xcconfig` and put
your Apple team ID there.

## Testing

```sh
xcodebuild -project felt.xcodeproj -scheme felt \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
  -derivedDataPath DerivedData -parallel-testing-enabled NO \
  -only-testing:feltTests test
```

`feltTests` are unit tests and need no network. `feltUITests` drive the app
offline, with a known seed and no server; pass `TEST_RUNNER_FELT_SCREENSHOT_DIR`
to have the screenshot journey save each screen to a folder.

## Project layout

- `felt/App`: app entry point, root view, app lock
- `felt/Core/Bitcoin`: the wallet engine (BDK), networks, `bitcoin:` requests,
  fee speeds, seed phrase checks
- `felt/Core/Wallet`: `WalletManager`, the facade the views observe
- `felt/Core/Vault`: the quantum vault's manager, records and Espresso's check
- `felt/Core/Notifications`: the one notification a payment gets, on its way
  and in a block
- `VaultKit`: the vault's engine, a Swift package
- `felt/DesignSystem`: type roles, motion roles, the amount lockup
- `felt/Views`: SwiftUI views grouped by screen (Main, Receive, Send, History,
  Settings, Vault)
- `feltTests`, `feltUITests`: tests

## How the wallet works

`WalletEngine` is an actor that owns the BDK `Wallet`, its SQLite store and
the Esplora client. Every BDK call goes through it, on its own serial queue:
never on the main thread, and never two at a time. `WalletManager` is the
`@MainActor` facade that decides when to ask the engine and publishes what
comes back.

- Addresses are native SegWit (BIP84). The seed phrase is 12 BIP39 words with
  no passphrase, kept in the Keychain.
- Chain data lives in one SQLite file per network under Application Support,
  left out of backups. A file that does not match the seed or the network is
  deleted and rebuilt with a full scan.
- All chain data comes from one Esplora server, which can be changed in
  Settings. On mainnet the default is `https://blockstream.info/api`, with
  `https://mempool.space/api` asked when it does not answer. A server you set
  yourself is never swapped for another.
- The quantum vault sits beside the wallet: `felt/Core/Vault` decides what
  happens, and the [`VaultKit`](VaultKit) package makes the vault and finds its
  spend. See [`docs/product/VAULT.md`](../docs/product/VAULT.md).

## Launching into a known state

Debug builds read a few launch environment variables, listed in
`felt/Core/IntegrationTestConfig.swift`. For example, a wallet with a known
seed on Signet:

```sh
SIMCTL_CHILD_UITEST_SEED_WALLET=1 \
SIMCTL_CHILD_UITEST_NETWORK=signet \
SIMCTL_CHILD_UITEST_SEED_MNEMONIC="twelve words …" \
xcrun simctl launch booted com.swedishfrenchpress.felt
```

`UITEST_NETWORK=regtest` with `UITEST_SERVER_URL=http://localhost:3000` points
the app at a local Esplora server. A launch with `UITEST_SEED_WALLET=1` installs
the wallet afresh every time, so add `UITEST_SEED_SCAN=1` for it to find its
coins.

## A real payment on Regtest

With the local network in `dev/regtest` running and a seed that holds confirmed
coins there, one UI test sends a real payment through the app. It is skipped
unless it is given the seed and an address to pay, and it mines nothing:

```sh
TEST_RUNNER_FELT_REGTEST_SEED="twelve words …" \
TEST_RUNNER_FELT_REGTEST_SEND_TO=bcrt1q… \
xcodebuild -project felt.xcodeproj -scheme felt \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
  -derivedDataPath DerivedData -parallel-testing-enabled NO \
  -only-testing:feltUITests/RegtestJourneyUITests test
```

## Reinstall and onboarding

An iOS Keychain seed can survive deleting the app while its local database and
preferences are removed. A seed alone must not activate a wallet on reinstall:
the app shows onboarding and waits for an explicit create or restore choice,
keeping the surviving seed in the Keychain until that choice replaces it.
