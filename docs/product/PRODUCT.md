# Product

## Register

product

## What felt is

felt is a simple, self-custodial Bitcoin wallet for iPhone and Android. It holds
on-chain bitcoin only: one seed phrase, one balance, an address to receive on,
and a way to send. There are no mints, no ecash, no Lightning, and no accounts.

It started as a fork of the Cashu Me native wallet and keeps that app's
interface: the same type, motion, sheets, rows and amount display. The wallet
underneath is the Bitcoin Dev Kit (BDK) instead of the Cashu Dev Kit.

## Users

People who want to hold their own bitcoin without learning a wallet. They know
what a seed phrase is. They should never need to know what a UTXO, a descriptor
or a derivation path is.

## Brand Personality

**Quiet, precise, native.**

Voice: factual, brief, never breathless. Buttons say what they do. Errors say
what broke and what to try next. Numbers are numbers, not decorated with emoji
or marketing language.

Emotional goal: the calm of using a well-built Apple utility. Sophistication
shows through restraint, not flourish.

Reference lane: tech-minimal and platform-native. Quiet semantic fills on iOS
(the app draws no Liquid Glass of its own), Material 3 Expressive on Android. Monochrome
with semantic color only for state: green for a confirmed incoming payment, red
for an error, and a muted clock badge for pending.

## Anti-references

- Gamified crypto apps: no animated logos, achievement states, confetti or
  "You earned" toasts.
- Dashboards: no stat cards, no vanity metrics.
- Neon on black: dark mode is a system theme, not a brand statement.
- Heavy branding: no mascots and no signature gradients. felt's pictures are
  blocks and cells drawn in code (see Pictures).
- Liquid chrome: no chrome objects, no rendered 3D, no roses reflected in
  metal. That look is retired (see Pictures).

## Design Principles

1. **Native before novel.** Use the platform's pattern when one fits.
2. **Restraint scales further than flourish.** Default to quiet.
3. **Numbers are sacred.** Amounts in rows, columns and on the keypad use
   tabular figures, so they line up and hold still. The big display amounts
   use proportional figures, so a 1 does not stand in a full digit's room.
   Both change with numeric transitions. A balance never jumps frames.
4. **Quiet pending, clear final.** Pending states are muted so confirmed states
   land with weight. A confirmed incoming payment is the only green thing on
   its row. Muted does not mean unmarked *(added 2026-12-10)*: a payment the
   user has just sent, which now waits for a block, shows its mark at once,
   in ink, and only the colour waits for confirmation. With no mark until its
   block was found, a sent payment looked as if nothing had happened. This
   covers a payment's sent screen; the vault's waiting screens keep their own
   pictures.
5. **In-sheet flow swaps cross-fade, cross-screen flows push.** Two faces of
   the same task swap with a 0.25 s cross-fade inside the sheet. Push is for
   content and detail (history row to transaction detail).
6. **One wallet, no jargon.** Never show a derivation path, a descriptor, a
   UTXO count or a fee rate in sats per vByte in the default flow.
7. **On-chain order, not inherited order.** *(Added 2026-12-10.)* A flow asks
   for things in the order the on-chain action needs them. A convention
   inherited from Cashu Me's Lightning and ecash wallet is kept only where it
   also fits an on-chain payment. Where it does not, the flow is redesigned,
   never ported as it was. Why: felt is an on-chain wallet, and a carried-over
   convention made Send ask for an amount before it knew where the payment
   was going.
8. **A review shows what is still to decide.** *(Added 2026-12-10.)* A review
   step before paying, on Send or on a vault move, shows who is paid, the
   amount, and the one choice still open (the fee speed). It never has a
   Total line and never shows the balance again. The fee and the total belong
   on the result, after the payment. Why: the balance was on the step before,
   and a total on the review is read as the balance.

## Pictures

felt draws its pictures from what a Bitcoin wallet actually waits on: blocks,
and the rounded-square cells of the vault's grid. They are drawn in code from
the system greys, the state green and the inverted ink, so they follow light
and dark mode, Dynamic Type and Reduce Motion like the rest of the screen, and
where they can they show live data.

| Where | Picture |
|---|---|
| Wallet tab, no activity yet | The newest blocks and the upcoming one, live, no words |
| Quantum vault, nothing in it | The padlock grid, open |
| History, no activity, no results, no matches | The system glyph, with a title and a line |
| Send tab | The glass block with the camera live in its face. Once an address is read, its own code in cells, then the recipient's small mark |
| Send tab, nothing to spend | An empty glass block with the Send arrow in its cells, with a title and a line |

A picture that shows live data stands alone. One that shows no data keeps its
title and the line under it.

**No liquid chrome.** Until 2026-12-06 the empty states carried small objects
in liquid chrome with roses reflected in them (a crystal ball, an hourglass, a
magnifying glass, a flower pot, a padlock), rendered by a shader in
`dev/artwork`. That look is retired, with its renderer and its images, and it
must not come back: no chrome or reflective metal, no iridescent film, no
rendered or ray-marched 3D objects. A new picture is built from blocks or
cells, or it is the system glyph. DESIGN.md §7 has the rule (The No-Chrome
Rule).

The app icon is still the chrome crystal ball, the last piece of that look,
until it is replaced. Nothing else borrows from it.

Onboarding has one background of its own: a quiet field of soft ribbons in
dark green, rose and blush that drifts up from the bottom of the Welcome and
Restore screens under a little film grain. It stays close to the page colour
and is never the subject. The same ribbons, a little stronger, make the
curtain that closes onboarding. They are adapted from the "ribbons" look of
the MIT-licensed ittybitty wrap shader.

## Navigation

A bottom tab bar with three icon-only tabs, in this order:

| Position | Tab | Icon | Accessibility label |
|---|---|---|---|
| Left | Receive | down arrow | Receive |
| Middle | Wallet (home) | Bitcoin sign | Wallet |
| Right | Send | up arrow | Send |

The app opens on the Wallet tab. Receive and Send are full pages, not sheets.
There is no History tab and no Mints tab.

- iOS: native `TabView`. Icons `arrow.down`, `bitcoinsign`, `arrow.up`.
- Android: Material 3 `NavigationBar`. Icons `ArrowDownward`,
  `CurrencyBitcoin`, `ArrowUpward`, with content descriptions and no text
  labels.

Settings (gear) and Scan (viewfinder) stay in the Wallet tab's top corners,
where Cashu Me has them. There is one scanner, the Send tab's block: Scan on
the Wallet tab goes to the Send tab, and the Send tab has no Scan button.

## Screens

### Wallet tab

- The balance hero. Tapping it cycles bitcoin, fiat, hidden, as in Cashu Me.
- "Recent activity" with the latest transactions and "View all", which opens
  History.
- Pull to refresh syncs the wallet.
- The Receive and Send buttons that Cashu Me shows under the balance are gone.
  The tabs replace them.
- When the server cannot be reached, the line under the balance says "Couldn't
  reach the server" (a screen reader adds "Your balance may be out of date").
  It takes the place the fiat value has, so its coming and going moves
  nothing. The last known balance and history stay on screen.

### Receive tab

Shows a Bitcoin address ready to be paid, with no steps before it.

- The QR code of the current address, and the whole address under it, never
  cut short: monospace, in groups of four characters that alternate between
  the primary and the dimmer text colour so the eye can keep its place, six
  groups to a line. Tapping the QR or the address copies it. Everywhere else
  an address or transaction ID keeps the fixed `first 8…last 6` form.
- Actions: Copy and Share. There is no "request amount": an address cannot
  ask for an amount, and the payer decides what to send.
- A refresh button in the top corner gives a new address ("Use new address"
  to a screen reader). The new address and its QR fade into the old ones'
  place. The button is hidden while a payment is showing.
- When a payment to the shown address is seen on the network, the amount takes
  the QR's place with "Receiving Bitcoin", and under it the block confirmation
  card: the payment beside the newest blocks, with "Pending" until it is in
  one, then "Received" (DESIGN.md, Block confirmation card). This is the
  deposit takeover Cashu Me already has for on-chain deposits. After that, the
  tab hands out a fresh address the next time it is opened.

### Send tab

The address first, then the amount, then a review. That is the order an
on-chain payment is made in: it starts from an address someone gave, and an
address cannot ask for an amount. The steps are one page with Back between
them. Nothing opens over the page except the field to type an address in.

1. **The window.** The tab opens on felt's glass block with the camera live in
   its face, the mirror of the Receive tab's code: Receive shows a code to be
   read, Send looks for one. Under it, "Scan a code or paste an address".
   Where Receive has Copy and Share, Send has Paste and Enter address. Paste
   reads the clipboard only when it is tapped. Enter address opens a sheet
   with the address field. What is scanned, pasted or typed and cannot be
   paid is said under the block, and the camera looks again. Where felt
   knows what it was given, it says so: "Not a Bitcoin address"; "This is for
   Lightning. felt sends to Bitcoin addresses only."; "This address is for
   Bitcoin mainnet. This wallet is on Signet." A refusal stays two to five
   seconds, by its length. With camera access off the block shows a drawn code, the line says
   so, and a tap on the block opens Settings. With nothing spendable, the
   window gives way to the empty state, "No Bitcoin to Send".
2. **The address, read.** The block shows the address's own code, and the
   whole address appears under it in groups of four, for half a second, so it
   is seen to have been read. A tap on the page turns it sooner. Then the
   block shrinks into the recipient's
   mark at the top of the page, with the address whole beside it. This is
   where the address is checked, so it is never cut short, and it is not a
   button: a touch on it while checking does nothing. Back goes to the window
   for another address, and the amount typed is kept for it.
3. **Amount.** Under the mark, on its left margin: the amount and its
   conversion, Max, the keypad and Continue. Continue is disabled at zero and
   when the amount is more than the spendable balance, with the note "Not
   enough bitcoin" in the conversion's place.
4. **Review.** Continue trades the keypad for the three fee speeds, where the
   keypad stood. The recipient and the amount keep their places, the bar's
   title becomes "Review", and Continue becomes "Send" with the amount.

   | Speed | Detail | Confirmation target |
   |---|---|---|
   | Fast | About 10 minutes | 1 block |
   | Normal | About 1 hour | 6 blocks |
   | Slow | About 1 day | 144 blocks |

   Normal is selected by default. Each speed shows its fee as an amount, never
   as a rate, and a tap moves the choice. There is no total line: the amount
   is what the recipient gets, each speed says what it adds, and the balance
   was on the page before. Back returns to the keypad.
5. **Sending and result.** Send sends. Where the speeds stood, the page shows
   "Sending", then "Bitcoin sent" with Done, or the failure with Try Again.
   Sent, the grid draws a check in white at once, with when the payment's
   block is due ("Waiting for a block, in 6 min") and the network fee and
   total. It stays live: when the payment is in a block, the check takes its
   colour (green, or the theme's) and the words turn to "Confirmed" and its
   block. Colour still means confirmed. Done clears the tab and returns to the Wallet
   tab. History is not offered here; it is the one action only when the
   payment could not be confirmed.

An address that arrives from outside the tab (a `bitcoin:` link) turns the
page to the amount at once. When a link also names
its amount, the next page is the review with that amount, and Back from it is
the keypad. There is never a page that is covered by a sheet as soon as it
shows.

Max is a switch, a small capsule under the amount. Off, it says what can be
spent. On, it fills with ink, the amount becomes everything spendable less the
fee at the selected speed, and the capsule names that fee. The amount updates
when the speed changes. A second tap turns Max off and clears the amount, and
so does Delete. A digit pressed while Max is on starts a new amount.

### History and transaction detail

History lists every transaction, newest first. A row opens the transaction
detail: status, amount, network fee (for sent payments), date, the address,
the transaction ID in `first 8…last 6` form with copy, and "View transaction
in block explorer". Under the amount, in place of Status and Date rows, every
detail shows the block confirmation card: a payment not yet in a block beside
the newest blocks and when it is expected; once its block comes, that block
turning green in place; and once four newer blocks have come, the green block
alone with the date it settled.

| Situation | Row title | Status |
|---|---|---|
| Incoming, not yet in a block | Receiving Bitcoin | Pending |
| Incoming, confirmed | Bitcoin received | none |
| Outgoing, not yet in a block | Bitcoin sent | Pending |
| Outgoing, confirmed | Bitcoin sent | none |
| Every output is ours | Sent to yourself | as above |

### Live Activity

A payment on its way shows on the Lock Screen and in the Dynamic Island until
six blocks are on it (DESIGN.md, Live Activity). iPhone only.

- **Starts** when a payment is sent, once the server has it, and when a sync
  first finds a payment coming in that has fewer than six blocks on it. Never
  for a restore's history, a payment to yourself, or a UI test. iOS lets the
  person turn Live Activities off for felt in Settings.
- **Says** what the block card says: "Waiting for a block" and when it is due
  ("in 6 min", "16 min late"), or "Pending" for a received payment, whose
  timing is the sender's; then "Confirmed" or "Received" with the count, "3 of
  6"; then "Settled" with its block. The payment is said once, with its
  amount and where it went; while balances are hidden, without the amount.
- **Alerts** twice: when the payment is in a block, and when it is settled.
  iOS then opens the island and lights the Lock Screen.
- **Ends** at six blocks, staying on the Lock Screen until iOS or the person
  clears it, and at once if the payment is dropped or replaced, or the wallet
  is deleted.
- **Goes stale** honestly: once a waiting payment is past due, or half an hour
  after the wallet last looked, it says something still true ("due 10:48")
  and "Last checked at 10:42".

### Scanner

Reads a plain Bitcoin address or a `bitcoin:` request (BIP21). Anything else
(a Lightning invoice, an ecash token, a web link) gets "Not a Bitcoin address".

### Onboarding

Welcome, then Create or Restore.

- Create makes a new 12-word seed phrase and walks through the backup step
  Cashu Me already has. The seed is saved the moment Create is tapped, so
  Back and Create again, a switch to dark mode, or a relaunch before the
  wallet is sealed shows the same twelve words: someone may already have
  written them down. A restore or Delete wallet ends that, and the next
  Create makes a new seed.
- Restore takes 12 words, or on iPhone offers the iCloud backup when one
  exists, then
  shows "Looking for your bitcoin" while the wallet scans. A failure to reach
  the server offers Try Again.
- The mint steps are gone.

### Settings

- Backup: view the seed phrase, restore, and on iPhone the optional backup
  of the seed to iCloud Keychain (off by default). "Rescan wallet" is here
  too: it runs the restore's full scan again without asking for the words,
  shows "Looking for your bitcoin" while it runs, and ends on the balance.
  Android has no cloud
  backup of the seed yet: the Cashu Me app felt was forked from did not have
  one at that point, and adding it means taking on Google's Block Store
  library. This is the one known gap between the two apps.
- Security: app lock with Face ID, fingerprint or passcode. While it is on,
  felt starts locked at every launch, whatever the wallet's state:
  onboarding, a restore's scan picked up again, or a wallet not yet opened.
- Display: theme, fiat currency, bitcoin unit.
- Server: the Esplora server felt asks about your addresses. Default
  `https://blockstream.info/api`. While the wallet is on the default and it
  does not answer, felt asks `https://mempool.space/api` instead and stays
  with it until that one fails in its turn or five minutes have passed, when
  the default is asked first again. "Couldn't reach the server" means neither
  could be reached. A server that stops making headway counts as not
  answering: a sync is allowed 30 seconds (a scan 60) plus a second for each
  address asked about so far, so a refresh always ends and a large wallet
  that keeps moving is not cut off. The request given up on cannot be
  stopped, so that server is left alone until it ends. A server someone set
  themselves is never
  swapped for another. A custom URL is checked before it is saved
  ("Couldn't connect to this server"), and "Use default" restores it. The
  screen explains: "felt asks this server about your addresses. Use your own
  server for more privacy."
- Network: Bitcoin or Signet, offered in every build, and Regtest in a debug
  build in the Simulator only. Bitcoin unless another is chosen. Each network
  has its own wallet store and its own server; the seed stays the same, and
  switching back shows the wallet as it was.
- Delete wallet.

## Wallet rules

These rules are the same on both platforms.

**Seed and keys.** One BIP39 seed of 12 words, no passphrase, stored in the
iOS Keychain or the Android Keystore-backed store, exactly where Cashu Me
stores its seed. Addresses are native SegWit (BIP84, `bc1q`): external
keychain `m/84'/0'/0'/0/*`, change keychain `m/84'/0'/0'/1/*` (coin type `1'`
off mainnet).

**Storage.** BDK's SQLite store, one file per network, in the app's private
storage and left out of cloud backups. If the file does not match the seed or
the network, delete it, create the wallet again, and run a full scan.

**Balance.** The balance on screen is what can be spent: confirmed coins plus
our own unconfirmed change (BDK `trustedSpendable`). An incoming payment is
not added until its first confirmation. Until then it appears as a "Receiving
Bitcoin" row.

**Sync.** All chain data comes from one Esplora server.

- After Restore: a full scan with a stop gap of 20.
- After Create: no scan on the network the seed was made on. The wallet is
  new. Any network's store opened for the first time otherwise, or made
  again because it did not match, owes a full scan.
- Nothing is synced on a timer before onboarding is passed.
- Otherwise a sync of the revealed addresses: when the app comes to the
  foreground, right after a send, every 60 seconds while the app is open and
  something is unconfirmed or the wallet has no payments yet (it is most
  likely waiting for its first), and every 3 minutes otherwise. After a sync
  the server did not answer, the wallet tries again 15 seconds later, so
  "Couldn't reach the server" never sits for minutes. Nothing is scheduled
  while the app is off screen, where a phone may give it no network: coming
  back syncs at once. The vault's screen asks for a sync every 20 seconds
  while it is waiting on a block.
- After each sync the wallet asks the server for its newest blocks (`/blocks`:
  heights and times only, nothing about the wallet), for the block
  confirmation card. When the server does not answer, the last ones known
  stay.
- Pull to refresh, on the Wallet tab and in History, is a sync of the
  revealed addresses, with the vault asked at the same time. The pull ends
  when the balance and the payments are in; the newest blocks follow.
- A sync only asks about the addresses this copy of the wallet has handed
  out, so it never sees a payment to an address another copy handed out (the
  same seed restored on a second phone or in another app). "Rescan wallet"
  in Settings runs the full scan that finds it. A pull used to run that full
  scan every time: it took many times longer than a sync, and every other
  question for the server (a send's fees, the Receive tab's check) waited
  behind it.
- One request to the server may take 15 seconds. A server that has not
  answered by then counts as not answering, and the wallet turns to its
  other one.
- While the Receive tab is on screen: every 10 seconds, a sync of only the
  shown address.
- While a Live Activity runs and felt is closed: a sync whenever iOS gives
  felt background time, asked for at most every five minutes. iOS decides
  when, from how the phone is used, so the activity can lag behind the chain.
  felt has no server of its own and nothing pushes updates: the wallet asks
  the same server as always, and nothing about the payment goes anywhere new.
  A cold launch while the phone is locked cannot read the seed, and skips the
  sync.
- While a vault move is on its way and felt is closed: a sync, and a look at
  both vaults, whenever the phone gives felt background time, asked for five
  minutes after felt is left and again after each look while a move is still
  on its way (iOS background refresh, Android WorkManager, needing a
  network). The look posts the landing notification; it stops once nothing
  is on its way.
- Every applied update is persisted before the UI is told about it.
- BDK calls never run on the main thread. Calls on the wallet and its store
  never run two at a time, and neither do conversations with the server.
- The wallet is never held while the server is waited on. Deleting it,
  replacing it, changing network or showing an address answers at once, even
  when the server takes its full timeout to answer.
- An answer that arrives for a wallet that has since been deleted or replaced
  is dropped: it is not applied, not written to disk and not shown.

**Receive addresses.** The Receive tab shows the next unused external address.
"Use new address" reveals the next one. It is unavailable while 20 or more
revealed addresses are unused, so the wallet never runs past the gap a restore
scans.

**Fees.** Fee rates come from the server's fee estimates for 1, 6 and 144
blocks, with a floor of 1 sat/vB. If the estimates cannot be loaded, the
review says "Couldn't load network fees" with Try Again. The app never guesses
a fee. The fee shown is the exact fee of a transaction built for that speed.
The one exception is Regtest, which has no fee market and returns no
estimates: there, missing estimates fall back to fixed rates of 5, 2 and
1 sat/vB for Fast, Normal and Slow.

**When a payment is due.** The time a sent payment's block is due ("in 6 min")
comes from the server's mempool: the payments paying a higher rate fill the
coming blocks first, about 1,000,000 vB a block, ten minutes a block. It is
worked out once per payment, from when it is first looked at. If the mempool
cannot be read, the wait falls back to the payment's speed: about ten minutes
at the Fast rate, an hour at Normal, a day below that.

A payment past that time is "due now" until a block comes without it, and
only then "late". Blocks come at random, ten minutes apart only on average,
so the clock alone never calls a payment late. With no blocks known, it is
late a minute past due.

**Sending.** Build, sign, and broadcast once. After a successful broadcast the
transaction is added to the wallet at once, so the balance and the history
update without waiting for the next sync.

Only a clear refusal from the server is a failure ("The server didn't accept
this payment. Nothing was sent."). If the broadcast call fails in a way that
leaves the outcome unknown (a timeout, a dropped connection, a gateway
error), ask the server whether it has the transaction. If it does, the
payment was sent. If that cannot be established, keep the payment in the
wallet as pending and say "Payment not confirmed" with "Couldn't confirm that
this payment was sent. Look for it in History before sending again." A signed
transaction that may have arrived must never look unsent, or its coins could
be paid out twice. For two minutes after a send the wallet's own record of
the payment wins over a sync that does not list it; after that the server's
word is final, and a payment it still does not list is dropped.

A transaction is never broadcast twice. A review builds one transaction per
fee speed and sends at most one; all of them share the same change address,
so a review that is closed leaves no unused change address behind.

- "Not enough bitcoin to cover the network fee" when amount plus fee exceeds
  the spendable balance, and when Max leaves too little once the fee is paid:
  the fee is what the wallet cannot cover.
- "Amount is too small to send" when a typed amount would be dust.
- "Couldn't prepare this payment. Try again in a moment." when the payment
  can't be built for any other reason.
- Sending to one of our own addresses is allowed.

**Requests (BIP21).** `bitcoin:<address>?amount=<BTC>`. The scheme is
case-insensitive. `amount` is in whole bitcoin with up to eight decimals.
`label` and `message` are ignored. A `lightning=` parameter is ignored and the
on-chain address is used. A request with an unknown `req-` parameter is
rejected as unsupported.

**Server check.** A custom server is accepted only if it answers and is on
the wallet's own chain: its first block must be the one the wallet knows. A
Signet server offered to a Bitcoin wallet is refused like an unreachable one.

**Networks.** Bitcoin mainnet unless another is chosen. Every build, release
included, can switch in Settings to Signet
(`https://blockstream.info/signet/api`, with `https://mempool.space/signet/api`
as its backup, the same order as on Bitcoin). Regtest (a local Esplora server,
`http://localhost:3000` unless another is set under Server) is offered only in
a debug build running in the Simulator, the one place where localhost is the
developer's Mac; on a phone it could never connect. On Android, Regtest is
offered in any debug build, on a phone too, since `adb reverse` lets the phone
reach the computer's server; a release build never offers it. A wallet left on
Regtest opens on Bitcoin in a build that does not offer it. The choice is
remembered across launches. Each network has its own store and its own server
setting; the seed is the same on all of them. An address for another network
is always rejected.

**Block explorer.** mempool.space, matched to the network.

**Fiat.** Prices come from the same public price feed Cashu Me uses. Fiat is a
display aid. Every amount is stored and sent in satoshis.

## Liquid SHRINCS vault

felt's second quantum vault, on iOS and Android. It is built but not yet
released on TestFlight, and the website marks it as coming soon.

- **Network.** It follows the wallet's network: on Bitcoin the vault is on
  Liquid mainnet and holds real L-BTC; on Signet or Regtest it is on Liquid
  Testnet and is funded from Blockstream's faucet.
- **Moving in and out.** On mainnet, bitcoin moves into the vault and back
  through SideSwap's peg-in and peg-out (30,000 sat or more to move in;
  SideSwap needs at least 25,000 sat to move back). L-BTC sent to the vault's
  Liquid receive address is swept into the vault.
- **The lock.** A Simplicity contract, written in SimplicityHL
  (`ios/ShrincsKit/RustCore/src/shrincs_template.simf`), checks one SHRINCS
  signature against the vault's key. The address is a Taproot address with a
  key path nobody holds the key to and one Simplicity leaf (version `0xbe`)
  committing to the contract's CMR. Every spend carries the program, the
  signature and padding for its running cost, and every Liquid node runs it.
  Simplicity has run on Liquid mainnet since July 2025; Bitcoin cannot run it
  without a soft fork.
- **The scheme.** SHRINCS-L from Blockstream Research's
  `shrincs-specification` at commit 85e7794. It does not match the later
  draft BIP in the `SHRINCS/shrincs-bip` repository, which targets Bitcoin with
  different parameters and encodings. Moving to the BIP changes every vault
  address, so wait until it has a number and its parameters settle.
- **190 spends.** Each spend signs with the next of 190 one-time leaves. The
  stateless half of SHRINCS is a placeholder, so the vault cannot sign after
  the leaves run out. A leaf is marked used before the spend is sent.
- **Restore.** After a restore felt counts the vault's spends on Liquid to find
  the next leaf. This departs from the specification, which switches to
  stateless signing after a restore. A spend signed on another phone and not
  yet seen on Liquid would reuse a leaf, so the vault is for one phone at a
  time.
- **Status.** Experimental and unaudited. Use only an amount you could lose.

## Nothing moves unless you moved it

Content never jumps because something arrived: a server answer, an error, a
price. Every message that can appear after the screen is drawn has its line
kept for it, and a label that changes keeps the width of its longer form.

- On Send, the recipient's mark and the amount keep their places from the
  keypad through the review to the result. Only what is under them changes.
  A note about the amount takes the conversion line's place.
- The error line under the address field ("Not a Bitcoin address") and under
  the server field ("Couldn't connect to this server") is always there, empty,
  so the buttons under it hold still when an answer lands.
- Max keeps its words when it is tapped and changes them once, when the fee
  is known. Nothing sits beside it, so its new width moves nothing.
- On iOS, a transaction or vault row keeps its shape regardless of the amount:
  at standard text sizes the amount stays on the trailing edge (the title
  shortens first, long timestamps use their short form, and extreme amounts
  scale down), while accessibility text sizes stack every row uniformly. An
  amount is never cut short.

## Out of scope for the first version

Lightning, ecash, multiple wallets, a seed passphrase, Taproot addresses,
hardware wallets, coin control, speeding up a stuck payment (fee bumping),
labels, and push notifications (which would need a server that knows what
the wallet is waiting on; the Live Activity updates without one).

## Accessibility and Inclusion

- **Dynamic Type and font scale**: every surface lays out at every size. Money
  values are never truncated.
- **VoiceOver and TalkBack**: every control has a label, and a hint where its
  state is not obvious. Balance and status changes are announced.
- **Reduce Motion**: every custom animation honors the system setting.
- **Contrast**: WCAG 2.2 AA in light and dark.
- **Color**: state is never shown by color alone.
