# Copy guidance

Shared product copy contracts for the iOS and Android apps. Each section is
self-contained; platform-native wording may differ where a section allows it,
but equivalent contexts must communicate the same meaning.

## Zero-fee wording by meaning

"Free", "No fee", and "0 sat" are not interchangeable. Which one is correct
depends on what the row means, not on which screen renders it. Two meanings
exist; each has exactly one wording class per platform.

### 1. Prospective user charge — "you will be charged nothing"

Context: a fee estimate or preview shown *before* the user commits (the Send
review's fee speeds, Max's fee, the vault's fee to move in). The row tells
the user what they will be charged; zero means "no charge applies".

Wording: a charge-absence phrase — **"No fee"** on both platforms. Never a
bare numeric zero: "0 sat" reads as an accounting figure, not as a statement
about the user's charge.

An on chain payment always pays a network fee, so felt shows no zero preview
today: each fee speed shows its fee as an amount, and Max names the fee it took
("Max less ₿705 fee"). The rule holds for any zero preview that appears.

- iOS: `SendPayComponents` fee speeds and Max; `VaultShortfallSheet` "Fee to
  move in" ("about N sat").
- Android: the same in `SendPayComponents.kt` and `VaultShortfallSheet.kt`.

### 2. Accounting value — the fee actually paid was zero

Context: a settled receipt, success screen, or history detail describing what
happened. The row records a fact about the completed transaction.

Wording: when the recorded fee is greater than zero, show the recorded amount
("N sat" or the fiat-formatted equivalent). When the recorded fee is zero,
**omit the fee row entirely** — a receipt records what happened, and a
zero-fee line is noise. Never "0 sat", "Free", or "No fee" as a receipt
value.

- iOS: `TransactionDetailView` (the "Network fee" row only for a sent
  payment with `fee > 0`, and on a vault move only when `fee > 0`).
- Android: `TransactionDisplay.detailFields` (the "Network fee" row only for a
  sent payment with `fee > 0`), `VaultMoveReceipt` (only when `fee > 0`).

## Success language by context

The words shown when money moves depend on the surface. Three contexts, three
meanings:

### 1. Terminal success screen (celebratory)

The end state of a payment the person watched: the Send tab's result, and the
Receive tab when a payment to its address arrives.

- **Meaning:** the payment the person was waiting for has gone, or has
  landed. They watched the flow complete.
- **Contract:** both platforms use the same words. Send says "Sending", then
  "Bitcoin sent" with Done, and "Confirmed" once the payment is in a block; a
  failure says "Payment failed", and a payment felt could not confirm says
  "Payment not confirmed". Receive's title says "Receiving Bitcoin" while the
  payment waits for its first block and "Bitcoin received" once it is in one,
  with "Pending", then "Received", under the amount. No exclamation: the check
  the grid draws is the celebration.
- **Reference:** iOS `SendPayComponents` (the result's title) and
  `OnchainDepositStatus` in `ReceiveView.swift`; Android `SendCopy` in
  `SendFlow.kt` and `OnchainDepositStatus.kt`.

### 2. History row / transaction detail title (factual record)

The permanent ledger entry after settlement, seen long after the moment of
receipt.

- **Meaning:** a neutral, factual record of what happened — kind first, verb
  second, no exclamation. This is bookkeeping, not celebration.
- **Contract:** kind-first titles identical on both platforms — "Bitcoin
  received" and "Bitcoin sent", with "Receiving Bitcoin" for a payment not
  yet in a block. Single source of truth per platform (iOS
  `WalletTransaction.displayTitle`, Android `TransactionDisplay.title`) so a
  row and the detail it opens read identically.
- **Payments to yourself and vault moves:** a payment whose every output is
  the wallet's own is titled **"Sent to yourself"**: nothing came in from
  anyone. A move into or out of the quantum vault is titled "Moving into
  vault" / "Moved into vault" or "Moving out of vault" / "Moved out of vault",
  never "received" or "sent": neither half is a payment with anyone else.

### 3. Transient live confirmation (brief signal)

Short-lived inline feedback while a flow is still on screen or a receipt
arrives passively: the "Pending" and "Received" line under the Receive tab's
amount, the home balance's arrival, a payment notification.

- **Meaning:** "a payment just arrived" — enough to confirm the event at a
  glance; the terminal screen or History row is the durable record.
- **Contract:** must name the receipt (e.g. "Received 2,500 sat", or
  "Payment received" while balances are hidden; the notification's "Payment
  coming in", then "Payment received"). Celebration vs. neutral tone,
  capitalization, and punctuation are platform-native and may vary by surface.

## Empty states that are the only way forward

When a screen's list starts empty and the action that fills it is a button the
user has to find, the empty-state line is not a description — it is the
navigation.

felt's empty lists (History's "No Activity Yet", the Send tab's "No Bitcoin to
Send") have no button to find: a payment fills them, and their line says so
("Your first payment will show up here."). The rule governs the Send block
with camera access off, where the line is the only pointer to the ways
forward: "Camera access is off. Tap the block to turn it on in Settings, or
paste an address."

Rules this generalizes to:

- **Name the control, don't describe the situation.** "Camera access is off"
  alone is true and useless; the line goes on to name the block and paste.
- **Quote the label verbatim.** Voice Control matches spoken words against a
  control's accessibility label, so the label must equal the visible text and
  the empty state must quote it exactly. Overriding a button's
  `accessibilityLabel` with a longer explanation breaks this; put the
  explanation in the hint instead.
- **Don't say the same thing twice.** A notice and an empty-state line can both
  fire on "nothing found". Gate the notice on the list being non-empty, so
  whichever surface is actually on screen carries the message alone.

Android holds these lines in one place (`SendCopy` in `SendFlow.kt`); iOS
writes them in `SendView.swift`.

## Seed entry, word by word

`restoreInput` (and its Settings twin) asks for one word at a time, so a single
line under the card carries three different jobs. Only one can ever be on
screen, and the precedence is fixed: **host notice → per-word rejection →
completion.** While entering, the line is empty — the keyboard's Next key (and
the space bar) already teaches the commit, so a standing instruction would be
furniture. The line only speaks when it has news.

| State | String |
| --- | --- |
| Subhead | "Enter your 12 words, one at a time." |
| Entering | *(nothing)* |
| All twelve in | "All 12 words verified." |
| Word refused | "Not a seed word. Check the spelling." |
| Checksum failed | "That's not a valid seed phrase." / "One of the words is probably mistyped. Tap any word below to fix it." |
| Pasted fewer than 12 | "Pasted N words. Enter the rest." |
| Pasted 12, one bad | "Pasted 12 words, but word N isn't in the list." |
| Clipboard unusable | "Nothing in the clipboard looked like a seed phrase." |

Rules this generalizes to:

- **Tell them what to do, not what the field is.** The checksum recovery line
  is "Tap any word below to fix it", not "Seed word 3 of 12" — the ordinal is
  already on the card and the rail already shows the position. Copy earns its
  place by saying something the layout cannot; the old "Press space after each
  word" helper was cut on exactly this rule once the keyboard's Next key made
  it redundant.
- **An error that can't be localised must still point somewhere.** A BIP-39
  checksum failure proves one of the twelve is wrong but never which. "That
  seed phrase doesn't look right" (the old string) left the user with no move.
  The replacement names the recovery — "Tap any word below to fix it" — and the
  UI puts all twelve within reach to make that true.
- **Say what landed, then what's left.** Paste outcomes report the count that
  went in *and* the next action, because a partial paste looks identical to a
  successful one until you count.
- **Distinguish "not a word" from "wrong phrase".** The first is per-word,
  instant, and cheap to fix; the second is about the whole phrase and needs a
  different surface. Sharing one error string for both would tell the user the
  wrong thing half the time.

Both platforms hold these strings in one place (`SeedEntryCopy` in
`SeedWordEntry.kt` and `SeedWordEntry.swift`).

## No middot separators

Never use middle dots (`·`, U+00B7) or bullet characters (`•`, U+2022) to join
phrases, labels, or metadata in app copy (for example, `1,500 sat · Stateful · leaf 1`).
Use plain punctuation (commas, parentheses) or separate lines/rows instead.
Bullet characters are reserved strictly for password/seed-phrase masking (`••••••`).

## Refusals say what they were given

*(Added 2026-12-10.)* When felt cannot use what it was given (a scan, a paste,
something typed), the line names what it was, whenever felt can tell, and
what felt does take. The bare line is kept only for what felt cannot
identify.

| Given | The line |
|---|---|
| A Lightning invoice or LNURL | "This is for Lightning. felt sends to Bitcoin addresses only." |
| A real address for another network | "This address is for Bitcoin mainnet. This wallet is on Signet." (both networks named) |
| Anything felt cannot identify | "Not a Bitcoin address" |

Why: the person then knows what went wrong and what to use instead. A bare
"Not a Bitcoin address" for a Lightning invoice tells them only that it
failed.

A refusal that says more stays up longer: two seconds for a few words, up to
five for a full sentence.

- iOS: `BitcoinRequestError.message`, pinned by
  `BitcoinRequestParserTests.testMessagesAreTheSpecifiedWords`; the hold is
  `SendFlow.refusalHold(for:)`.
- Android: `BitcoinRequestParse.message` (words in `BitcoinRequestCopy`),
  pinned by `BitcoinRequestParserTest.theRefusalsAreTheSpecifiedWords`; the
  hold is `SendFlow.refusalHoldMillis`.
