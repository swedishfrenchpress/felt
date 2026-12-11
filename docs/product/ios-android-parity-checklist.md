# iOS and Android Wallet Parity Checklist

Code-audit baseline: 2026-07-29. Reworked and revalidated: 2026-07-30. Open items code-reverified: 2026-08-01.

This checklist tracks verified differences in cross-platform product behavior. The iOS implementation is the default reference for what the product does; the [Android design charter](../android/DESIGN-ANDROID.md) remains authoritative for how Android looks, moves, and feels.

Parity means the same user outcome, safety guarantees, data correctness, capability, and accessible meaning. It does **not** require identical layouts, controls, gestures, animations, navigation chrome, copy capitalization, punctuation, or feedback timing.

Directions:

- **iOS → Android** — bring the verified iOS product behavior to Android using native Android patterns.
- **Android → iOS** — bring the verified Android product behavior to iOS using native iOS patterns.
- **Converge** — neither implementation is the complete rule; adopt one shared product contract.
- **Product decision** — choose and document the shared rule before implementation.

Priorities describe user impact, not the kind of work:

- **P0** — security, identity loss, wallet lockout, payment correctness, or potential loss/confusion around funds.
- **P1** — missing functionality, incorrect or materially misleading state, or an accessibility blocker in a core flow.
- **P2** — non-blocking context, copy, discoverability, feedback, or accessibility refinement.

An item is complete only when the behavior is verified on both platforms, including relevant loading, empty, error, and assistive-technology states. Add automated coverage where the rule can regress below the UI; otherwise record reproducible manual evidence.

Platform-specific capabilities remain intentionally outside parity, including iCloud backup, Android host-card-emulation for NFC receive, native biometric presentation, system back/swipe conventions, and platform-native sheet or navigation treatment.

## Required parity

### App shell and Wallet home


- [x] **[P1 · iOS → Android] Honor the preferred primary balance unit on Wallet home.** Android always constructs the home balance with sats as the primary value, even when the user selected fiat; iOS uses `amountDisplayPrimary`. Neither Home implementation currently offers an amount-flip control. **Done when:** Android opens with the saved sats/fiat preference and its visible and accessibility values consistently reflect that preference. A Home-specific flip interaction, if desired, is a separate product decision.

- [x] **[P1 · iOS → Android] Gate payment actions on wallet runtime readiness.** iOS shows “Preparing wallet…” and disables Receive/Send until the runtime is ready; Android enables them based on mint presence alone. **Done when:** Android exposes a preparation state and cannot enter a money-moving flow before the runtime is ready.

- [x] **[P1 · Android → iOS] Add the no-mint Wallet empty state and CTA.** Android explains that a mint is needed and provides “Add mint”; iOS shows the generic “No Activity Yet” state even when no mint exists. **Done when:** iOS distinguishes “no mint” from “no activity” and links directly to mint setup.

- [x] **[P1 · iOS → Android] Keep Receive usable without an active mint.** iOS can create an any-mint Cashu Request without an active mint; Android disables Receive on Home and pins new requests to the active mint. **Done when:** Android allows the any-mint ecash receive path without a mint while clearly disabling or explaining receive methods that truly require one.

- [x] **[P1 · iOS → Android] Drive the received-amount beat from an explicit receive event.** Android infers a receive from any balance increase, which can show a false `+amount` after a restore, mint operation, or unrelated balance refresh; iOS uses a receipt notification. **Done when:** Android only shows the beat for a confirmed incoming payment and only lets Home own the success haptic for background receipts that have no in-flow confirmation.

- [x] **[P2 · iOS → Android] Add an accessible loading label.** iOS shows “Loading Wallet…” with its progress indicator; Android shows an unlabeled indicator. **Done when:** Android visually or semantically identifies the startup operation as loading the wallet.

- [x] **[P2 · Converge] Update Home action hints for the unified flows.** iOS accessibility hints still describe opening “options” for ecash and Lightning even though the buttons now open unified Send/Receive surfaces; Android exposes only the button names. **Done when:** both platforms describe the actual destination and supported inputs without referring to a retired chooser.

### Send — unified destination and payment flow

- [x] **[P1 · iOS → Android] Reject malformed Lightning invoices at destination entry.** Send uses the central payment decoder without a prefix-only BOLT11 fallback. Valid and amountless BOLT11 invoices and the existing BOLT12 fallback retain their routing. **Verification:** All six destination tests passed with native CDK; Android unit/lint/build checks passed. Invalid destination entry was inspected on-device.


- [x] **[P1 · iOS → Android] Support fiat-primary amount entry.** iOS converts keypad input according to the saved sats/fiat primary setting; Android’s unified Send amount step always interprets the input as sats. **Done when:** Android entry, Send Max, validation, and amount presentation honor the selected primary unit without changing the sat amount being paid.

- [x] **[P1 · iOS → Android] Honor the preferred unit on payment confirmation.** Android confirmation renders a fixed sat string; iOS keeps the saved primary value and alternate conversion available. **Done when:** Android confirmation leads with the persisted primary unit and makes the alternate value available visually and to accessibility services through a native Android presentation. An identical iOS flip control is not required.

- [x] **[P1 · iOS → Android] Show the Cashu Request fee estimate before payment.** iOS calculates the input fee and shows loading, no-fee, amount, or unavailable state; Android omits a fee row from Cashu Request confirmation. **Done when:** Android reserves and fills a fee row before the Pay action and does not present an unknown estimate as zero.

- [x] **[P1 · iOS → Android] Preserve relevant payment facts through terminal states.** Android’s processing, success, and failure screen can drop facts shown during confirmation. **Done when:** each rail has a documented stable row set across processing, success, and failure: amount and method; mint when applicable; destination for on-chain; network/input fees when applicable; and Cashu Request memo, route, or fee context when applicable.

- [x] **[P1 · Android → iOS] Explain rail-changing fallback and recovery routes.** Android explicitly identifies Lightning fallback, adding a requested mint, or topping up the target mint; iOS can rely only on a mint row or CTA wording. **Done when:** iOS names a route whenever it materially changes how the request will be paid or what recovery will occur. The ordinary compatible-mint route does not need a duplicate “Pay from” label.

- [x] **[P2 · Converge] Remove platform names from payment warnings.** Android says “supported on Android” and “Android can pay…” while iOS says “this wallet.” **Done when:** shared limitations and fallback messages use product language and equivalent terminology on both platforms.

### Send, from the address (iOS first, 2026-12-10)

iOS rebuilt the Send tab so that the address comes first and the whole payment is one page (PRODUCT.md, Send tab; DESIGN.md §5, The Send tab; pull request 117). Android followed on 2026-12-10, in Compose: the steps and their rules are `SendFlow.kt`, walked by `SendFlowTest`, and the page is `SendScreen.kt`. All eight items below are done.

- [x] **P1, iOS to Android: Send starts from the address.** iOS opens Send on the glass block with the camera live in its face, with Paste and Enter address under it, and an address is scanned, pasted or typed before any amount is asked for (`SendView`, `SendFlow`, `SendWindow`). Android opened on the keypad and asked for the address in a Send to sheet. **Done when:** Android's Send asks for the address first, by scan, paste or typing, and never asks for an amount before it has one (PRODUCT.md, principle 7). *Done: Android opens on the same block (`SendWindow.kt`) with the camera in its face, and Paste and Enter address under it; the keypad shows only once an address is held.*

- [x] **P1, iOS to Android: The payment is one page, with Back.** On iOS a read address is held for half a second (a tap turns the page sooner), then the recipient stands at the top of the page, whole, and the amount, the review and the result follow on that page. Back goes one step at a time and the amount is kept when the recipient changes. Nothing opens over the page except the field for typing an address. Android showed the review and the result in a sheet over the Send tab. **Done when:** Android never shows a screen and at once covers it with a sheet (DESIGN.md, The One-Next-Screen Rule), Back goes one step at a time, and a typed amount survives a change of recipient. *Done: the read address is held half a second (a tap turns the page sooner), the block shrinks into the mark, and the amount, the speeds and the result take their turns on one page. The bar's Back and the system's Back both go one step. The only sheet is Enter address (`EnterAddressSheet.kt`).*

- [x] **P1, iOS to Android: The review has no total, and the fee speeds are chosen in place.** iOS shows the three speeds where the keypad stood, each with how long it takes and its fee as an amount, and no Total or balance line (PRODUCT.md, principle 8; DESIGN.md, The Tiles-For-Choices Rule). Android had a fee row that opened a sheet of speeds, and a Total line. **Done when:** Android's review shows who is paid, the amount and the three speeds, with no total and no balance, and the fee and total show on the result. *Done: `FeeSpeedTiles` stand where the keypad stood; `SendFactsLine` gives the fee and the total by Done.*

- [x] **P1, iOS to Android: Max is a switch.** On iOS Max is a small capsule under the amount. On, the amount is everything spendable less the fee at the chosen speed, and the capsule names that fee. A second tap or Delete turns it off and clears the amount, and a digit pressed while it is on starts a new amount (DESIGN.md, The Max Capsule Exception). Android's Max turned to "Using Max" beside the available line. **Done when:** Android's Max can be turned off again, shows the amount less the fee, names the fee, and a digit pressed while it is on is the whole new amount. *Done: `MaxCapsule`, with Delete turning it off as on iOS.*

- [x] **P1, iOS to Android: A refusal says what it was given.** iOS names a Lightning invoice as one, and names both networks when an address is for another network; a longer refusal stays up longer (`copy-guidance.md`, Refusals say what they were given). Android had only "Not a Bitcoin address" and "This address is for a different Bitcoin network". **Done when:** Android says the three lines in `copy-guidance.md` and its parser tests pin them. *Done: `BitcoinRequestParse.Lightning` and `WrongNetwork(address, wallet)`, pinned by `BitcoinRequestParserTest.theRefusalsAreTheSpecifiedWords`; the hold is `SendFlow.refusalHoldMillis`.*

- [x] **P1, iOS to Android: A sent payment is marked at once.** On iOS the sent screen draws its check in ink the moment the payment is sent, and the check takes its colour when the block is found (PRODUCT.md, principle 4). On Android the grid showed no check until the block was found. **Done when:** Android marks a sent payment at once and keeps colour for confirmed. *Done: `CheckGrid(marked = true)` on the sent face.*

- [x] **P2, iOS to Android: There is one scanner.** On iOS the Wallet tab's scan button goes to the Send tab, whose block is the scanner, and the full screen scanner is removed (DESIGN.md, The One-Interface Rule). Android had a full screen scanner and a scan block beside the address field. **Done when:** every way to scan on Android leads to one scanner. *Done: both are removed; the Wallet tab's scan button goes to the Send tab, and the camera runs only in the block (`QrCameraScanner.kt`).*

- [x] **P2, iOS to Android: The recipient is read, not pressed.** iOS shows the recipient's mark with the whole address in groups of four, and it is not a button: Back is the only way back (DESIGN.md, The Back-Only Rule). **Done when:** Android shows the whole address while the amount is entered and reviewed, and a touch on it does nothing. *Done: the mark and the whole address, in groups of four, with no press and no copy.*

Outside parity by this checklist's own terms, and so left to the Android design charter: how the big amounts are set (figures, the bitcoin sign, tracking, the amount on the left margin on Send), and the curve of the fade between two faces of a screen. Both changed on iOS in the same pull request. Android keeps its amounts centred on Send, with the recipient's row centred over them (DESIGN-ANDROID.md, Motion, the 2026-12-10 note).

### Found by comparing the code (2026-12-11)

Android was compared with iOS screen by screen after the address-first Send came to Android. These are what iOS has that Android lacks or does differently. The owner wants the two apps to match feature for feature, the Liquid vault on Bitcoin's main network included. The Live Activity and the iCloud seed backup stay iPhone only, as PRODUCT.md says.

**The wallet and Settings**

- [x] **P1, iOS to Android: Regtest only in a debug build.** iOS offers Regtest only in a debug build in the Simulator, and a wallet left on Regtest opens on Bitcoin anywhere else (`BitcoinNetwork.swift`, `WalletManager.swift`). Android's network picker lists every network in every build (`NetworkPickerSheet.kt`). **Done when:** a release build never offers Regtest and a wallet left on it opens on Bitcoin; a debug build still offers it, since `adb reverse` lets a phone reach the computer's server. *Done: `SettingsManager.availableNetworks` has Regtest only when `BuildConfig.DEBUG`, on a phone as well as the emulator. The picker lists only those, `WalletManager.setNetwork` refuses any other, and a wallet left on Regtest opens on Bitcoin with its cached balance and history forgotten (`leaveNetworkNotOffered`).*

- [x] **P1, iOS to Android: Pull to refresh is a quick sync, and Settings has Rescan wallet.** iOS syncs the addresses it has handed out on a pull, and the pull ends when the balance and the payments are in; Settings, Backup & Restore offers Rescan wallet, the restore's full scan without the words (`WalletManager.refresh`, `scanForFunds`, `BackupSettingsSection.swift`). History syncs once when it opens. Android runs the full scan on every pull and has no Rescan wallet (`WalletManager.kt` `refresh`). **Done when:** a pull on Home or History is a sync, Rescan wallet runs the full scan with "Looking for your bitcoin" and ends on the balance or Try Again, and History syncs on open. *Done: `WalletManager.refresh` is the schedule's sync and ends once the balance and the payments are in, the newest blocks following; a pull while a sync runs waits for that one. Home and History ask the Liquid vault at the same time, and History syncs as it opens. Backup & Restore has Rescan wallet (`RescanWalletScreen.kt`), which runs `rescanWallet` in the wallet's own scope and ends on "Rescan complete" over the balance, or on Try Again.*

- [x] **P2, iOS to Android: A new receive address is kept.** iOS keeps the address "Use new address" gave until it is used, across tabs and launches. Android holds it on the screen only, and leaving the tab shows the lowest unused one again (`ReceiveScreen.kt`). **Done when:** the address on Receive stays the same until it is paid or replaced. *Done: "Use new address" keeps the address's index per network in the wallet's store (`WalletCache.pinnedReceiveIndex`), and the wallet shows it as its receive address until a sync finds it paid.*

- [x] **P2, iOS to Android: A failed scan during onboarding offers Back.** iOS shows Back beside Try Again when the restore cannot reach the server. Android offers only Try Again, and the system's Back does nothing there (`OnboardingScreen.kt`). **Done when:** Back returns to the words. *Done: once the scan has failed, `SealRestoreScanStage` shows the bar's Back, and the system's Back does the same; the words are kept.*

- [x] **P2, iOS to Android: Settings answers as iOS does.** Saving a server, choosing a public one or "Use default" shows "Saved" with a haptic; a finished restore scan gives a success haptic; Settings rows give a selection tick; a failed restore in Settings says the error's own words (`SettingsView.swift`). Android has none of these and always blames the server (`ServerScreen.kt`, `RestoreWalletFlow.kt`). **Done when:** each of these matches iOS. *Done: the Server screen says "Saved" in the quiet ink on the line under the field, with the success or the error buzz (`ServerSavedLine`). A restore's scan buzzes when it finds the wallet (`rememberRestoreScanState`), as Rescan wallet does. Settings' rows, Delete Wallet and Open Wallet tick, and a failed scan says the error's own words.*

- [x] **P2, iOS to Android: Nothing shows empty or jumps while loading.** iOS holds a placeholder card on Receive until the address is there, holds the receipt's fiat line before the price arrives, shows History's empty state only once the history has been read, and syncs two seconds after a send, once the server has the payment. Android shows a blank Receive, moves the receipt when the price lands, can show "No Activity Yet" before the history loads, and syncs at once after a send. **Done when:** none of these show on Android. *Done: Receive holds an empty code card and the address's two lines until the address is there, the sync after a send waits two seconds (`SYNC_AFTER_SEND_MS`), History shows nothing until the wallet's history has been read (`HistoryScreen.kt`), and the receipt holds its fiat line while the price is on its way (`ReceiptHeroAmount`).*

- [x] **P2, iOS to Android: Receive and Home share one payment's moment.** iOS buzzes on Receive when a payment is first seen and when it confirms, and Home does not replay "+N" for a payment the Receive tab already showed landing (`ReceiveView.swift`, `HomeArrival.swift`). Android has no "seen" buzz and Home replays it. **Done when:** a payment watched on Receive is felt there and not again on Home. *Done: `ReceiveScreen.kt` buzzes when a payment to the shown address is first seen and when it confirms, and tells the wallet which address it is watching; `WalletManager` marks that payment's receipt as not Home's, so `HomeArrivalLedger` neither buzzes for it nor replays its "+N" after a cover.*

- [x] **P2, iOS to Android: The words match.** The restore subhead is "Enter your 12 words, one at a time." and a bad phrase shows "That's not a valid seed phrase." as a title over its line (`copy-guidance.md`, Seed entry); History's filters read "All transactions", "Pending only", "Completed only"; the Wallet tab's scan button reads "Scan QR Code". **Done when:** Android says the same. *Done: the Settings restore's subhead is `SeedEntryCopy.SUBHEAD`, a bad phrase shows its title over its line through `InlineNotice`'s title, the scan button reads "Scan QR Code", and History's filters and their spoken state read as on iOS (`HistoryFilters.kt`).*

**Vault moves in the wallet's lists**

- [x] **P1, iOS to Android: A vault move reads as a vault move.** iOS titles a Bitcoin vault move "Moved into vault" or "Moved out of vault" with the vault's mark and no plus or minus, gives it a receipt with the padlock grid, the vault's level, the trip's other half and what came back, and finds it when "vault" is searched (`VaultMove.swift`, `TransactionRowView.swift`, `TransactionDetailView.swift`, `HistoryView.swift`). Android shows it as an ordinary payment. **Done when:** rows, receipts and search treat vault moves as iOS does. *Done: `VaultManager` keeps each vault's trip (`VaultMove.kt`), found again from the words after a restore; `TransactionRow` wears `VaultMoveIcon` with an unsigned amount, the receipt is `VaultMoveReceiptContent` with the other half cross-faded in place, and History's search matches the move's title and "Quantum vault".*

- [x] **P1, iOS to Android: Bitcoin coming back from the vault is not announced as received.** iOS gives a move back no "+N", no haptic and no announcement (`WalletManager.swift`). Android announces it as money received (`WalletManager.kt`). **Done when:** a move back is quiet on Home. *Done: `WalletManager` asks the vault (`isOwnMove`) and sends no receipt for a move, and the spend is known as a move from the moment the phone finds it, before it is sent.*

- [x] **P1, iOS to Android: Liquid vault payments are in Recent activity and History.** iOS lists them with their own receipt and the folded Blockstream timeline (`MainWalletView.swift`, `HistoryView.swift`, `TransactionDetailView.swift`). Android lists wallet payments only. **Done when:** Liquid vault moves appear on Home and in History with a receipt. *Done: `ShrincsVaultController` lists the vault's deposits and spends (`ShrincsActivity.kt`), merged into Home and History; their receipt shows Liquid's blocks and explorer and Blockstream's card, the watched move's timeline while felt has it and otherwise the rail read from Blockstream's record. Android does not yet keep each move's timeline once the vault screen is done with it.*

**The vault screens**

- [x] **P1, iOS to Android: Not Enough to Move In.** iOS keeps Move bitcoin in on the empty vault and opens `VaultShortfallSheet` when the wallet holds less than the minimum plus the fee of moving in: In your wallet, Fee to move in, Still needed, and Receive bitcoin. Android checks the minimum without the fee and turns the button into Receive bitcoin (`VaultRules.kt`). **Done when:** Android matches, fee included (DESIGN.md, Too little to move in). *Done: `VaultWay.NotEnough` compares the balance with the minimum plus `VaultManager.moveInFee` (the normal rate on 153 vB), and Move bitcoin in opens `VaultShortfallSheet.kt`; `VaultRulesTest` pins the rule.*

- [x] **P1, iOS to Android: The Bitcoin vault ends on Move complete.** iOS ends a move on Move complete with Back to Home, resets when the screen is left, and notifies when the move lands (`VaultView.swift`, `VaultMoveNotifier.swift`). Android ends on Done and notifies for the Liquid vault only. **Done when:** both vaults end and notify as on iOS. *Done: `VaultView` moves to `VaultMoveFinish` by `VaultFinish`'s rules, with Back to Home, and `VaultScreen` finishes a moved-out vault when it is left; `VaultMoveNotifier` watches both vaults (`VaultFinishTest`, `VaultMoveNotifierTest`).*

- [x] **P2, iOS to Android: Espresso's check is three timed steps under the block card.** iOS shows In a Bitcoin block, On Espresso's list and Spend checked, each with its time, right under the block card (`EspressoCheckSection.swift`, `VaultView.swift`). Android has the older accordion with summary lines, below the payment rows. **Done when:** Android shows the three steps in the same place (DESIGN.md, Espresso's check). *Done: `EspressoCheckSection.kt` is drawn on `RailAccordion.kt`, the rail parts it now shares with the Liquid timeline, and sits right under the block card and under the finish (`EspressoRailTest`).*

- [x] **P2, iOS to Android: The Liquid vault's two extras.** iOS offers Deposit L-BTC directly on the empty Liquid vault (a sheet with the address's code and Copy), and Statistics for nerds with Copy Blockstream's transaction JSON in the opened timeline card (`ShrincsVaultView.swift`, `ShrincsMoveTimelineCard.swift`, `BlockstreamCheck.swift`). Android has neither. **Done when:** both are on Android. *Done: `ShrincsDirectDeposit.kt` opens from the empty vault, and `ShrincsMoveTimelineCard.kt` ends with Blockstream's statistics and the JSON to copy (`BlockstreamNerdStatsTest`). Android has no staging address to sweep, so its sheet shows the vault's own address.*

- [x] **P1, iOS to Android: The Liquid vault on Bitcoin's main network.** On a Bitcoin wallet iOS puts the Liquid vault on Liquid mainnet, holding real L-BTC, and moves bitcoin in and back through SideSwap's peg-in and peg-out (`SideSwapClient.swift`, `ShrincsVaultModel.swift`): 30,000 sat or more to move in, SideSwap's own steps in the move's timeline, following a slow payout until it lands, Contact SideSwap, the order's ID, the fact that the move is followed on this phone, and the warnings on Delete wallet and Replace wallet while a move is open (`ShrincsVaultView.swift`, `SettingsView.swift`). Android runs the Liquid vault on Liquid Testnet only and hides its switch on a Bitcoin wallet (`ShrincsVault.kt`, `ui/vault/VaultScreen.kt`). **Done when:** a Bitcoin wallet on Android offers the Liquid vault on Liquid mainnet with every one of these, as on iOS (PRODUCT.md, Liquid SHRINCS vault). *Done: a wallet on Bitcoin opens the vault on Liquid mainnet (`ShrincsVault.kt`), with SideSwap's JSON-RPC in `SideSwapClient.kt` and its states and timing in `SideSwapPegs.kt`. Move bitcoin in asks for a peg-in to the vault's staging address and opens Send on its address, named Quantum vault and held to 30,000 sat; the L-BTC is swept into the vault when it lands. Move back to wallet pays a peg-out to one of the wallet's own addresses, 25,000 sat after the fee at least, and follows it until SideSwap pays, after a restart too. The timeline shows SideSwap's steps, a late or refused payout with Contact SideSwap, and the order ID, kept with the move; the vault screen has the SideSwap order and Bitcoin payout rows and the followed-on-this-phone fact; Delete wallet and Replace this wallet warn while a move is open. Checked with fakes in `ShrincsMainnetVaultTest`, never with real funds.*

- [x] **P2, iOS to Android: The vault on show is remembered, and the empty vault stands alone.** iOS remembers which vault was last shown across launches, and shows the empty Bitcoin vault's title with no line under it (DESIGN.md, Empty states). Android opens on the Bitcoin vault each time and keeps the "Bitcoin here is locked by hashes" line. **Done when:** both match iOS. *Done: `VaultScreen.kt` keeps the vault on show in the vault's preferences, and `VaultIntroView` shows the title alone.*

Known and kept for now: each request to the server may take 30 seconds on Android against the 15 PRODUCT.md gives. The code keeps 30 on purpose, because Android's client tries a server's addresses one after another (`BdkWalletEngine.kt`, `SERVER_TIMEOUT_SECONDS`). Whether to change it is the owner's call.

### Send — ecash and locked ecash

- [x] **[P1 · iOS → Android] Support fiat-primary entry when creating ecash.** iOS allows sat-denominated ecash to be entered in the preferred fiat unit; Android’s ecash keypad always uses sats. **Done when:** Android entry, validation, Send Max, and the generated amount honor the saved primary unit.

- [x] **[P1 · iOS → Android] Add scanning for a P2PK recipient key.** Android now opens the same scanner-first flow as iOS, including the opt-in “Lock to my key” shortcut and a paste shortcut only when the clipboard contains a valid key. Scans and quick fills use one validation path and the same invalid-key copy.

- [x] **[P2 · iOS → Android] Show a clear confirmed P2PK recipient state.** Android leaves the full technical input field in the amount layout after validation; iOS replaces it with a compact confirmation. **Done when:** Android clearly identifies the validated recipient, distinguishes “your key” where applicable, and provides accessible edit and remove actions. The exact iOS chip treatment is not required.

- [x] **[P2 · iOS → Android] Replace protocol jargon in lock accessibility copy.** Android announces “P2PK off” and “P2PK locked”; iOS describes the user outcome. **Done when:** Android’s visible and assistive copy leads with “Lock ecash” and the recipient effect, with P2PK only as optional supporting terminology.

- [x] **[P1 · Converge] Provide manual claim-status checking when automatic checks are disabled.** Both generated-token screens and pending outgoing ecash details expose “Check Status,” distinguish claimed, unclaimed, and failed checks, and keep errors retryable. **Done when:** users on either platform can run a one-off spent check without re-enabling background polling.

- [x] **[P1 · iOS → Android] Include the send fee on the Claimed receipt.** iOS shows the fee when the token-generation swap charged one; Android’s pending view shows it but the full-screen Claimed terminal drops it. **Done when:** Android’s Claimed details preserve Amount, applicable Fee, and Mint.

### Receive — unified entry and Cashu tokens

- [x] **[P1 · iOS → Android] Create new ecash requests as any-mint requests by default.** iOS creates a NUT-18 request with no mint restriction; Android silently inserts the active mint, changing who can pay. **Done when:** Android leaves the mint list empty unless the user explicitly selects a mint, and tests cover request creation with and without a restriction.

- [x] **[P1 · Converge] Use one Nostr-readiness rule and recovery message.** Android requires both a public key and relays and says “check your relays”; iOS checks initialized identity and points broadly to Settings → Nostr. **Done when:** both validate every prerequisite needed for a deliverable request and name the exact setting that needs attention.

- [x] **[P0 · iOS → Android] Warn before receiving from an unknown mint.** iOS identifies that receiving will add a new mint and asks the user to continue only if they trust it; Android has no equivalent trust warning. **Done when:** Android displays the normalized mint host and explains that the mint will be added; claim remains one-tap after the user has seen the caution (iOS parity).

- [x] **[P1 · iOS → Android] Show the actual P2PK lock target.** Android uses a generic “Requires your key” row only when the key is not held and hides the row when it is held; iOS identifies the recipient. **Done when:** Android always identifies a locked token’s recipient and clearly distinguishes claimable from unclaimable before the user acts.

- [x] **[P1 · Android → iOS] Show the token memo during review.** Android includes a Memo row when present; iOS does not. **Done when:** iOS lets the recipient review the sender’s memo before claiming.

- [x] **[P1 · iOS → Android] Preserve a memo when choosing Receive later.** iOS stores the decoded token memo in the pending receive; Android’s pending-token conversion drops it. **Done when:** the Android History row and later claim retain the original memo.

- [x] **[P0 · iOS → Android] Report the actually paid receive fee.** iOS derives the final fee from gross token value minus the amount credited; Android carries the preview fee into success even if settlement differs. **Done when:** Android’s receipt reconciles the displayed fee against the credited amount and tests cover a settlement that differs from the preview.

### Receive — Lightning, reusable invoices, on-chain, and Cashu Requests

- [x] **[P1 · iOS → Android] Support fiat-primary amount entry on Bitcoin receive rails.** iOS lets a sat Lightning invoice be entered in fiat; Android’s receive keypad uses fixed sat entry. **Done when:** Android entry and validation honor the persisted primary display setting without changing the sat-denominated quote.

- [x] **[P2 · iOS → Android] Honor the preferred unit on generated invoice details.** iOS keeps sats and fiat available under a BOLT11 or fixed BOLT12 QR; Android renders a fixed amount string. **Done when:** Android leads with the saved primary unit and exposes the alternate conversion visually and accessibly through a native presentation.

- [x] **[P1 · iOS → Android] Make expiry the primary one-shot invoice status.** Android now derives the primary status and countdown from one clock. Settlement and issuance states take precedence; reusable offers and on-chain recovery retain their behavior. Regression tests cover the expiry boundary and settlement precedence. **Verification:** Expiry-boundary and settlement-precedence regressions, Android unit/lint/build checks, and before/after invoice captures passed.

- [ ] **[P1 · Android → iOS] Add Total received to reusable-invoice details.** Android shows a cumulative total after BOLT12 payments; iOS swaps to a paid success state but exposes no cumulative total anywhere. **Done when:** iOS exposes the unit-correct cumulative amount.

- [x] **[P1 · Android → iOS] Correlate an open Cashu Request success to a new payment record.** Android watches the request’s received-payment IDs; iOS has a fallback that treats any balance increase while the receive sheet is open as payment for that request. **Done when:** iOS cannot show request success for an unrelated balance increase, with regression coverage for concurrent balance changes.

- [x] **[P2 · Android → iOS] Show Total received in Cashu Request details.** The total row landed in #344. Regression coverage now checks cumulative mint-unit totals across live payments, duplicate delivery, and reopening from persisted History. Requested amounts and payment counts remain separate. **Verification:** Six payment-observation tests passed, including cumulative totals and reopening. Native sat/USD receipt captures and iOS builds passed.

### History and transaction details

- [x] **[P1 · Android → iOS] Search transaction and request memos.** Android includes memos in History search; iOS searches titles and numeric amounts only. **Done when:** iOS matches memo text case-insensitively for both item types.

- [x] **[P2 · iOS → Android] Search a Cashu Request’s Total received amount.** Android searches positive cumulative received totals alongside requested amounts, titles, and descriptions. Queries are trimmed before matching; filters and ordering remain unchanged. **Verification:** Focused total-search regressions, Android unit/lint/build checks, and matched History search captures passed.

- [x] **[P1 · Converge] Explain all consequences of removing a Cashu Request row.** Both native confirmations state that received funds stay in the wallet, the QR and pending payment routing remain valid, and only the History entry is removed. Removal behavior is unchanged. **Verification:** Android unit/lint/build checks and native confirmation captures passed. The matching iOS build and native removal-sheet capture passed on iOS 26.5.

- [ ] **[P1 · iOS → Android] Add removal for an ordinary parked incoming token.** Android already supports declining a held Cashu Request payment, but it has no equivalent removal for a normal unclaimed token. **Done when:** Android provides a discoverable removal action for ordinary parked tokens and warns that the ecash will be discarded and only the sender can reissue it.

- [ ] **[P2 · iOS → Android] Honor the preferred amount unit in transaction details.** iOS makes sats and fiat available for sat-denominated Lightning/ecash records; Android always displays sats. **Done when:** Android leads with the saved primary setting, exposes the alternate value accessibly, and preserves on-chain and non-sat-unit exceptions.

- [x] **[P2 · iOS → Android] Announce the active History filter.** The filter is labeled “Filter transactions” with an accessibility state of All, Pending only, or Completed only. Menu items expose their selected state; a Compose regression checks every control state. **Verification:** Native Compose checks passed for all three accessibility states; Android unit/lint/build and visual control checks passed.

### Mints list, add, and discovery

- [x] **[P1 · iOS → Android] Add an explicit mint-discovery Retry or Refresh action.** iOS can restart discovery and reload missing previews; Android has no refresh gesture or retry action. **Done when:** Android users can restart discovery without closing the sheet, using a native button or gesture that is visible or accessibly discoverable.

- [x] **[P2 · Converge] Unify discovery-disabled recovery copy.** iOS says WebSockets are required and points to Settings; Android more usefully names Settings → Privacy. **Done when:** both explain why discovery is off and give the exact setting path.

- [x] **[P2 · iOS → Android] Make the discovery empty state reflect an exhausted result.** Android distinguishes active discovery (“Discovering mints…”) and a filtered-zero result (“No matches”), but after discovery completes with zero results it keeps showing “Listening on Nostr…”, mislabeling an exhausted discovery as ongoing; iOS shows a terminal “No Mints Found” with pull-to-retry. **Done when:** Android identifies the exhausted state, safely repeats the query when applicable, and names the Retry or Refresh action that is actually available.

### Mint details

- [x] **[P2 · iOS → Android] Show the fiat secondary balance when enabled.** iOS adds the fiat conversion beneath the sat balance; Android shows only sats plus native non-sat-unit balances. **Done when:** Android mirrors the user’s global fiat-balance preference without converting balances whose unit is not sat.

- [x] **[P1 · iOS → Android] Distinguish cached mint metadata from live refresh state.** Android already shows Checking, Online, and Offline connection states, but it can silently display cached NUT-06 data after a live fetch fails, with no failure message or retry. iOS surfaces the failure with a banner and Offline state, though it too falls back to cached description and payment methods without a stale label. **Done when:** Android identifies loading or refresh, distinguishes cached/stale content from a successful live response, presents a user-facing failure explanation, and offers Retry where useful.

- [x] **[P1 · iOS → Android] Add the Contact section.** iOS renders reported email, web, Nostr, Twitter/X, and Telegram contacts with appropriate actions; Android omits them. **Done when:** Android displays every reported contact, labels the remote source, and opens only safely parsed supported targets.

- [x] **[P1 · iOS → Android] Show reported Terms of Service.** iOS includes the mint’s live Terms link; Android omits it. **Done when:** Android shows a safely parsed external link when reported, clearly identifies the destination, and handles an invalid or absent value without a dead row.

- [x] **[P2 · iOS → Android] Show reported mint software and version.** iOS includes the live software name/version; Android omits it. **Done when:** Android displays the fields when reported and does not invent placeholders for absent values.

- [x] **[P2 · iOS → Android] Add the metadata provenance footer.** iOS says “Information reported by the mint”; Android does not identify the source of remote descriptions, contacts, software, or terms. **Done when:** Android includes an equivalent qualification near the metadata.

- [x] **[P1 · iOS → Android] Preserve and hide absent payment methods.** Android’s domain mapping substitutes BOLT11 when a live NUT-04 or NUT-05 method list is empty, and details always render both directions. **Done when:** Android preserves whether each direction was actually reported, uses compatibility fallback only when metadata is genuinely unknown, and hides a direction the live mint reports as absent.

- [x] **[P1 · iOS → Android] Surface Set as Default progress and errors.** iOS disables the action, shows progress, and renders an inline failure; Android launches the operation with no visible progress or error. **Done when:** Android prevents duplicate submission and clearly reports success or failure without changing the apparent default on failure.

### Settings — information architecture, display, and destructive actions

- [x] **[P1 · Android → iOS] Retry Lightning-address setup from Settings.** “Try setup again” recovers failed wallet initialization and initializes missing NPC keys from the stored seed. Startup and retries share the in-flight runtime load, and successful runtime recovery restarts the Cashu Request listener. Existing identities, wallet data, and preferences are preserved. Loading and errors remain retryable. **Verification:** The initial implementation passed all 13 NPC service tests, the native setup-state capture on iOS 26.5, and app/test-bundle builds. The follow-up concurrency and listener fixes received static review; tests were not rerun.


- [x] **[P2 · iOS → Android] Make App Lock discoverable in a security-oriented Settings location.** Android currently places the toggle under Privacy even though it controls local device access. **Done when:** App Lock is discoverable under a clear security or backup-and-security destination while privacy/background networking controls remain conceptually separate. The exact iOS hierarchy is not required.

- [x] **[P0 · iOS → Android] Authenticate before enabling App Lock.** iOS verifies device-owner authentication and reverts with an error if enabling fails; Android directly persists the toggle. **Done when:** Android cannot enable App Lock until a device-owner challenge succeeds, and cancellation or failure leaves it disabled.

- [x] **[P1 · iOS → Android] Explain unavailable App Lock and preserve access.** iOS detects the absence of a device passcode, gives setup guidance, and explains that seed reveal always authenticates; Android exposes no equivalent guidance. Android’s manager currently fails open, so this is not an established lockout bug. **Done when:** Android reports capability state, points to device security setup, states the seed-reveal guarantee, and never presents an unavailable lock as active.

- [x] **[P1 · iOS → Android] Show wallet-deletion failures.** The wallet-owned deletion action suppresses duplicate submissions and presents mapped failures in a native snackbar. Every new attempt still requires confirmation. Regression tests cover failure, cancellation, and retry. **Verification:** Unit/lint/build checks and native deletion failure/reconfirmation tests passed; matched failure captures show the snackbar.

- [x] **[P1 · Android → iOS] Read the app version from build metadata.** Android uses `BuildConfig.VERSION_NAME`; iOS hard-codes `1.0.0`. **Done when:** iOS displays the shipped bundle version and, if included, its build number from metadata.

- [x] **[P2 · Android → iOS] Add localized currency names.** iOS currency rows show the localized name beneath the ISO code and include both in the accessibility label, falling back to the code. Names wrap at large text sizes; ordering, selection, and avatars remain native. **Verification:** Native English/German accessibility-size tests and iOS builds passed; localized names were visually reviewed.

- [x] **[P2 · iOS → Android] Show when the BTC price was last updated.** iOS includes a relative timestamp beside the price; Android omits it. **Done when:** Android exposes recency and handles never-loaded and stale states.

### Settings — privacy and background behavior

- [x] **[P1 · iOS → Android] Disable periodic invoice checks when incoming checks are off.** Android leaves the child control interactive even though the runtime requires incoming checks before periodic work runs. **Done when:** Android disables the child visually and semantically, preserves its saved preference for later re-enable, and keeps the effective runtime rule as the logical combination of both settings.

- [x] **[P1 · Android → iOS] Keep WebSockets independent of invoice/token polling.** Android correctly notes that WebSockets also power Nostr discovery; iOS disables the toggle when both incoming-invoice and sent-token checks are off. **Done when:** iOS users can enable discovery and live Nostr features independently.

- [x] **[P2 · Converge] Align privacy-setting concepts and consequences.** Labels differ for sent-ecash checks, periodic invoice checks, and automatic receive. **Done when:** both platforms use equivalent plain-language concepts and explain timing, network activity, and consequences. Native label length and sentence structure may differ.

### Settings — Lightning address

- [x] **[P1 · iOS → Android] Replace “Enable Nostr-NPC bridge” with user-facing language.** iOS says “Enable Lightning Address”; Android exposes internal protocol/component names such as “NPC quote handler.” **Done when:** Android leads with the user outcome and moves implementation terminology to optional technical help.

- [ ] **[P1 · iOS → Android] Gate Lightning settings by feature state.** iOS shows disabled explanation, setup progress, initialization warning, or live controls as appropriate; Android always renders the empty address card and all preference/check controls. **Done when:** Android shows only actions meaningful in the current state.

- [x] **[P1 · iOS → Android] Add initialization and setup feedback.** iOS distinguishes active setup from “Wallet not fully initialized”; Android collapses both into an empty address message. **Done when:** Android communicates progress separately from a recoverable initialization problem and gives an actionable recovery.

- [x] **[P2 · iOS → Android] Rename “Check for paid quotes now.”** iOS uses “Check for payments”; Android exposes quote jargon. **Done when:** both use payment language in the primary action.

- [ ] **[P1 · iOS → Android] Expose Lightning-address connection state accessibly.** iOS exposes Connected, Connecting, or error state in the address row’s accessibility label (and errors additionally as visible text); Android encodes state only in a colored dot with no semantics. **Done when:** TalkBack announces the address and current state, and color is never the only signal.

### Settings — Nostr identity and relays

- [x] **[P2 · iOS → Android] Add the Nostr feature introduction.** iOS explains that Nostr powers the Lightning address, npub.cash requests, encrypted backups, and Wallet Connect; Android starts with signer controls. **Done when:** Android provides equivalent user context before technical key management.

- [x] **[P0 · iOS → Android] Do not silently fail signer changes or key generation/reset.** iOS catches and renders errors; Android wraps several operations in `runCatching` and discards failures. **Done when:** every Android identity mutation has progress where needed, visible user-facing failure feedback, and unchanged state on failure.

- [x] **[P0 · iOS → Android] Require an explicit choice before switching to a missing custom key.** Android automatically generates a new identity when the user selects Custom Key without one; iOS prompts to generate or import. **Done when:** selecting Custom Key never creates or replaces an identity implicitly and asks the user to generate or import before the signer changes.

- [x] **[P1 · iOS → Android] Warn next to private-key reveal and copy.** Android already authenticates reveal/copy but shows masked/reveal/copy controls without nearby consequence text. **Done when:** Android explains that the nsec controls the user’s Nostr identity and Lightning address and must not be shared, before or alongside the authenticated actions.

- [x] **[P1 · Converge] Explain the consequences of nsec import.** Both platforms validate imports and report errors, but neither confirms replacement: iOS shows only a Lightning-address footer with no confirmation step; Android shows a bare text field. **Done when:** both state that importing replaces the current custom identity and affects the Lightning address and Nostr apps/messages before confirmation, while keeping validation errors user-facing.

- [x] **[P0 · Converge] Make every identity-replacement warning complete.** Current generate/reset warnings split consequences between platforms, while import and signer-change paths do not consistently confirm replacement. **Done when:** generate, import, reset, and signer-change paths warn as applicable that the Lightning address changes, Nostr apps/messages use a different identity, and the old key is replaced before destructive confirmation.

- [x] **[P2 · iOS → Android] Give key generation native destructive semantics.** Android’s Generate action is visually neutral even though it replaces an identity; iOS uses a destructive confirmation role. **Done when:** Android uses the platform’s destructive semantic role and accessible announcement for the replacement action. It need not copy iOS styling.

- [x] **[P2 · iOS → Android] Add the relay-purpose explanation.** iOS explains that relays synchronize npub.cash-compatible data and backups; Android lists relays without that context. **Done when:** Android explains why changing the relay list affects wallet features.

- [x] **[P1 · Android] Rebuild the Nostr screen on the shared settings recipe.** Android led with a segmented signer picker, two raw `npub`/`hex` inspector rows, an on-screen masked nsec, and five stacked full-width buttons; every sibling settings screen already used `SectionHeader` + `KeyCard` + plain rows + footer. **Done when:** the Nostr screen reads as a sibling of Locked Ecash and of iOS's Nostr screen while staying Material 3.

- [x] **[P0 · Android] Validate relay input instead of failing silently.** `SettingsManager.addRelay` accepted anything and no-opped on invalid or duplicate values, so the Add-relay dialog's error branch was unreachable — typing a bad URL closed the dialog and did nothing. **Done when:** Android requires a `ws://`/`wss://` scheme, rejects duplicates case-insensitively, and shows iOS's wording for both.

- [x] **[P1 · Android] Let a removed relay stay removed.** `SettingsStore.nostrRelays` fell back to the defaults whenever the stored list was empty, so removing the last relay silently restored all three. **Done when:** defaults seed only when the key has never been written, an emptied list persists, and the screen explains which features are off until a relay is added.

- [x] **[P2 · Android] Give the Nostr surface one destructive vocabulary.** Generate used `DestructiveTextButton`, Reset used raw error-coloured text, and Switch was styled neutrally, while the on-screen Generate trigger was the neutral primary CTA. **Done when:** every identity-replacement confirmation uses the same destructive control and the triggers are plain rows.

- [x] **[P2 · Android] Stop announcing copy affordances as "Edit".** `InspectorRow(editable = true)` drew a pencil labelled "Edit npub" for tap-to-copy on the Nostr screen and "Edit Mint" for a picker on Wallet Connect. **Done when:** copy targets read as copy and pickers read as navigation.

- [x] **[Android · Divergence] Confirm before discarding a custom relay list.** *Reset to default relays* asks for confirmation when the current list holds a relay the defaults don't; single-relay removal stays instant. iOS confirms neither. Deliberate: reset is the only relay action that can destroy several custom entries at once.

- [x] **[P2 · iOS] Remove the unreachable "Switch Nostr Key?" confirmation.** `switchSignerType(to:)` always short-circuited to the generate or reset alert, so `pendingSignerType` was never set and the alert was dead code. **Done when:** iOS drops the alert and its warning string; Android keeps its equivalent, where a partially-restored state can still reach the switch path.

- [x] **[P1 · iOS] Make a failed nsec import visible.** `importNsec()` only closed the sheet on success and wrote the error to state rendered *behind* the still-open sheet, so a bech32 decode failure looked like nothing happened. **Done when:** the import sheet renders its own failure.

- [x] **[P2 · iOS] Move the import sheet onto the single-canvas recipe.** `ImportNsecSheet` was the last `Form`-based screen in an otherwise single-canvas Nostr flow. **Done when:** it uses the same section groups, glass field, and footer as the relay and P2PK import surfaces.

### Settings — Wallet Connect and locked-ecash keys

- [x] **[P2 · iOS → Android] Complete the reset-connection recovery warning.** Android already says paired apps will stop working; iOS also explains that access remains broken until the new code is shared. **Done when:** Android states both the disruption and the recovery required before reset.

- [x] **[P1 · Android → iOS] Save a device-key nickname without requiring keyboard Submit.** Android persists each edit; iOS can lose the rename when the user navigates back. **Done when:** iOS saves on change, focus loss, or view disappearance and does not require a hidden keyboard-specific action.

- [ ] **[P2 · Converge] Use complete P2PK import consequence copy.** iOS explains that an imported key can claim locked ecash; Android explains that it is device-only and absent from the seed backup. **Done when:** both state both facts before import.

### Cross-cutting copy, feedback, and accessibility

- [ ] **[P2 · Android → iOS] Describe every accepted input in the default scanner prompt.** iOS omits Lightning invoice even though it accepts one. **Done when:** each platform’s prompt accurately describes the categories accepted by that platform, including Cashu token/request, Lightning invoice, and Bitcoin address where supported. Exact enumeration and sentence structure may remain native.

- [ ] **[P1 · Converge] Standardize mint identity without hiding the trust boundary.** The apps alternate among friendly name, full URL, host, and shortened URL; friendly names are mint-reported and can collide. **Done when:** compact low-risk surfaces use friendly name with normalized-host fallback; payment confirmations and receipts show friendly name plus normalized host; compact lists may omit scheme/trailing slash; and copy, share, and detail always preserve the full URL.

- [x] **[P2 · Converge] Standardize zero-fee wording by meaning.** The apps alternate among “Free,” “No fee,” and “0 sat” for different concepts. **Done when:** shared copy guidance distinguishes a prospective user charge from an accounting value, and equivalent contexts communicate the same meaning. Platform-native wording may differ.

- [x] **[P2 · Converge] Standardize success language by context.** History rows and live confirmations are now semantically equivalent across platforms; the remaining gap is Android’s internal inconsistency between “Payment Received!” (Lightning receive) and “Payment received” (other receive flows). **Done when:** shared copy guidance defines the semantic distinction and both platforms use equivalent language within each context; exact capitalization and punctuation need not match.

- [x] **[P2 · Android → iOS] Advertise QR context actions to assistive technology.** Android’s shared QR card announces long-press Copy/Share options; iOS’s base QR view can omit actionable context. **Done when:** every actionable iOS QR exposes native accessibility actions or an accurate hint; non-actionable QR views do not promise unavailable actions.

- [ ] **[P2 · Converge] Acknowledge copy success consistently and accessibly.** Some actions change text, some show a check, and some rely on system clipboard feedback. **Done when:** comparable copy actions receive an unambiguous acknowledgement within each platform, assistive technology is notified, and repeated actions cannot produce contradictory state. Visual form and reset timing remain platform-native.

## Product decision

- [ ] **[P1 · Product decision] Decide whether startup pending-token checks are independent.** Android exposes separate startup and ongoing sent-token preferences, but its startup runtime currently requires both; iOS uses the sent-token setting for both behaviors. **Decision is closed when:** product documents either one combined rule or two genuinely independent rules, Android’s runtime matches it, and iOS exposes the same model.

## Optional, non-blocking polish

These items may improve efficiency or discoverability but are not required for functional parity and should not block a parity release.

- [ ] **[Optional · Converge] Offer direct switch-mint recovery for applicable failures.** Both platforms effectively ship the same retry-then-mint-row path today: iOS wires a “Choose another mint” failure action, but it is gated to the confirmation step and unreachable from the failure screen. **Done when:** a failure another mint can resolve offers a one-step switch that preserves quote context.

- [ ] **[Optional · iOS → Android] Include the History query in the no-results message.** **Done when:** the empty state safely repeats the active query without making the message noisy.

- [ ] **[Optional · Android → iOS] Use filter-specific History empty-state titles.** **Done when:** the empty state names Pending or Completed when that context is more helpful than the existing generic title.

- [ ] **[Optional · iOS → Android] Open an ordinary unclaimed token directly in claim review.** The current two-step route is functionally complete. **Done when:** tapping the row opens claim review and a secondary route preserves access to transaction details.

- [ ] **[Optional · iOS → Android] Add Share mint to top actions.** Copy already covers the required data-access outcome. **Done when:** a clearly labeled action sends the full URL to the native Android share sheet.

- [ ] **[Optional · iOS → Android] Show the Lightning-address last-check time.** **Done when:** a relative timestamp updates after manual or automatic checks and has an accessible full-date value where useful.

- [ ] **[Optional · Android → iOS] Add a persistent visible Copy Lightning address action.** iOS already provides QR, Share, and context-menu access. **Done when:** discoverability evidence supports another control and the added action copies the full address with accessible confirmation.

- [x] **[Optional · Android → iOS] Expose the Nostr public-key hex in an advanced view.** **Done when:** the full value is copyable without displacing npub as the primary identity or cluttering the normal surface.

- [x] **[Optional · iOS → Android] Add Copy to relay rows.** Native text selection or another existing route may already be sufficient. **Done when:** the action copies the full relay URL and acknowledges success accessibly.

- [x] **P1, iOS to Android: Espresso's check on the vault and its receipts.** iOS reads Espresso's public list of vault spends and shows "Checked by Espresso" on the vault screen from Moving out on and on the receipts of the vault's two payments, with the glowing sunburst, the checks, Statistics for nerds and Look again (DESIGN.md, Espresso's check; `EspressoChecks`, `EspressoCheckSection`). Built for iPhone first at the user's request (2026-12-06). **Done when:** Android keeps the same per-wallet record under the wallet's data prefix, downloads the list only while a spend is mined and not yet found (once a minute at most, with the version tag), shows the same states and words, draws the mark from the same outline with the same glow and Reduce Motion behaviour, adds the "Hidden until you move it back" fact while protected, and passes the cases in `EspressoChecksTests`. **Verification (2026-12-07):** ported with `EspressoChecksTest` (the same 17 cases), screenshot baselines of every state in light and dark, and the section wired on the vault screen and both receipts. Not yet seen against Espresso's live list, which needs a vault spent on Bitcoin's main network.
- [x] **[P1 · iOS → Android] Block confirmation card for on-chain payments.** iOS shows a waiting payment beside the newest blocks on a pending receipt and on the Receive tab's deposit takeover (DESIGN.md, Block confirmation card; motion §6 animation 9). Kept iPhone-only for now at the user's request (2026-12-06). **Done when:** Android asks the server's `/blocks` after each sync, carries each transaction's block height, and draws the same card in Compose with the same words (the Split layout), the amount on your own waiting block, fill, landing, the settled green block on every receipt in place of the green check, and Reduce Motion behaviour, tested against the same cases as `BlockConfirmationTests`. The vault's stages follow once the vault itself ships on Android. **Verification (2026-12-07):** `BlockConfirmationTest` ports every `BlockConfirmationTests` case; on a phone against local regtest, a payment in was watched waiting and landing on the Receive tab, a payment out landing on the check grid, and the vault through Moving in, Protected, the search, Moving out and Back in your wallet.
- [x] **[P2 · iOS → Android] Home's empty state is the newest blocks.** iOS shows the next block, glass and filling with the minutes since the newest block ("in ~6 min", then "soon", never "late"; "next" on Regtest), beside the three newest blocks, and no title or words, in place of the crystal ball (DESIGN.md, Empty states; `NewestBlocks`, `NewestBlocksStrip`). Kept iPhone-only for now at the user's request (2026-12-06); Android still shows its earlier empty state. **Done when:** Android draws the same strip from the same `/blocks` list with the same labels, faint shapes before the first sync, the found block topping up and turning before the chain moves, one spoken description, Reduce Motion as a whole-strip fade, and tests matching `testUpcomingBlockNeverLate` and the other `NewestBlocks` cases in `BlockConfirmationTests`. Needs the block card's server and model work above. **Verification (2026-12-07):** `upcomingBlockNeverLate` and the other `NewestBlocks` cases pass; seen live on a phone on regtest.

- [x] **[P2 · iOS → Android] Scan as a block beside the Send to field.** iOS replaced the "Scan QR code" row under the address field with a glass block the field's height beside it, a small QR of cells on its face with the liquid line passing through (DESIGN.md, Inputs, Scan on Send to). Android still shows the `MethodActionRow` with the scanner icon. Kept iPhone-only for now at the user's request (2026-12-06). **Done when:** Android's Send to step puts the same block beside the field in Compose, with the same cells, tones, search-in and rise timing, Reduce Motion standing still, the label "Scan QR code", and the row removed. **Verification (2026-12-07):** `SendScreenshotTest` covers the block at rest and mid-rise; the row and `MethodActionRow` are gone.

## Related non-parity follow-ups

These are important, but they belong in dedicated security/privacy, design-system, or style/tooling backlogs rather than the release parity gate.

- [x] **[P0 · Security/privacy] Audit crash-report data and narrow the displayed privacy promise.** **Done when:** captures and breadcrumbs are inventoried on both platforms, sensitive wallet payloads are sanitized, redaction is tested, and displayed promises are limited to guarantees the implementation enforces.

- [ ] **[P2 · Design system] Define an accessible currency-row avatar rule.** **Done when:** the design system documents a neutral currency code or monogram rule instead of country flags or ambiguous symbols, while retaining ISO code and localized currency name in text.

- [ ] **[P2 · Style/tooling] Define and lint one in-progress ellipsis rule per platform.** **Done when:** each platform’s copy/style system has a documented, automatically checked typography rule; cross-platform glyph identity is not required.

- [ ] **[P1 · Design system] Unify the inline-error surface across platforms.** The two apps render in-context errors through components that disagree on severity count (Android 4, iOS 3), `error` glyph (outlined circle vs filled triangle), `tinted` default (true vs false), and row alignment — and iOS ships a second surface, `ErrorBannerView`, with no Android counterpart. 12 Android and 8 iOS visual variants in total. **Done when:** one severity vocabulary and one glyph table are shared, iOS collapses to a single notice surface, and the hand-rolled variants named in `inline-error-audit.md` §4 route through the component. See [inline-error-audit.md](inline-error-audit.md).

- [ ] **[P2 · Design system] Retire the hand-rolled inline errors.** Highest priority: `SendView.swift:294` (`sendInputNotice`, a clone of the shared component that drops the VoiceOver severity prefix), the two scanner overlays, and `SendEcashScreen.kt:957` (bare red text under an already-`isError` field). **Done when:** no screen renders raw error-coloured text, which is the contract `InlineNotice`'s own KDoc already claims.


- [x] **[P2 · iOS → Android] Animate restore progress in shared restore components.** Material motion animates per-mint state changes and the recovered total, preserves trailing alignment, and can be interrupted. Reduced motion replaces values immediately. **Verification:** Native interruption and reduced-motion regressions, Android unit/lint/build checks, and local transition-recording review passed.

- [x] **[P2 · iOS → Android] Read the address when it is copied on the Receive tab.** iOS plays the copy reading (DESIGN.md §6, motion 10): the code opens into the vault grid's cells row by row while the address lights group by group, with a faint tick per group, and Copy reads "Copied" with no check. Android still swaps its word and plays the stock `CONTEXT_CLICK`. **Done when:** Android reads the code and the address from one clock on the same timing (a `VibrationEffect` composition of low ticks 30 ms apart), never restarts a reading mid-way, and collapses to one light tick with reduced motion. **Verification (2026-12-07):** `CopyReadingTest` ports `CopyReadingTests`; recorded on a phone, the code opens into cells row by row as the address lights.

## Completed and verified in the baseline

- [x] **[P1 · iOS → Android] Surface wallet startup failures on onboarding.** Android presents initialization failures with user-facing recovery.

- [x] **[P1 · iOS → Android] Validate a custom first-mint URL before staging it.** Android uses the shared validator and keeps malformed-host feedback visible until input changes.

- [x] **[P2 · iOS → Android] Collapse the hidden seed phrase into one accessibility action.** TalkBack exposes one reveal control while hidden and the ordered words only after reveal.

- [x] **[P1 · iOS → Android] Translate per-mint restore failures into wallet-facing copy.** Android preserves Retry and does not expose CDK/FFI implementation text.
