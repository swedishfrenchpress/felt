---
name: felt
description: Self custodial on chain Bitcoin wallet for iPhone and Android, built on the Bitcoin Dev Kit (BDK). One seed phrase, one balance, Receive and Send tabs, a quantum vault, Signet with a built-in faucet, and the Blocks and Tulip looks.
colors:
  accent-ink: "#000000"
  primary-text: "#000000"
  secondary-text: "#3C3C434D"
  separator-hair: "#3C3C4349"
  surface: "#FFFFFF"
  state-confirmed: "#34C759"
  state-pending: "#FF9500"
  state-error: "#FF3B30"
  selection-tint: "#0000001F"
  pending-tint: "#FF95001A"
  error-tint: "#FF3B302E"
typography:
  # Reified in ios/felt/DesignSystem/FeltTextRole.swift and
  # android .../felt/ui/theme/Type.kt. Sizes are iOS pt at the default text size;
  # tracking is em, resolved against the live size. See DESIGN.md section 3.
  amountHero:
    fontSize: "52px"
    fontWeight: 600
    lineHeight: 1.1
    letterSpacing: "-0.025em"
    fontFeature: "pnum"
  amountConfirm:
    fontSize: "40px"
    fontWeight: 600
    lineHeight: 1.1
    letterSpacing: "-0.01em"
    fontFeature: "pnum"
  amountCompact:
    fontSize: "28px"
    fontWeight: 600
    lineHeight: 1.15
    fontFeature: "pnum"
  amountRow:
    fontSize: "17px"
    fontWeight: 500
    lineHeight: 1.29
    fontFeature: "tnum"
  title:
    fontSize: "28px"
    fontWeight: 600
    lineHeight: 1.14
  title3:
    fontSize: "20px"
    fontWeight: 500
    lineHeight: 1.2
  bodyEmphasis:
    fontSize: "17px"
    fontWeight: 600
    lineHeight: 1.29
  body:
    fontSize: "17px"
    fontWeight: 400
    lineHeight: 1.29
  textLink:
    fontSize: "15px"
    fontWeight: 500
    lineHeight: 1.3
  metadata:
    fontSize: "13px"
    fontWeight: 400
    lineHeight: 1.31
  caption:
    fontSize: "12px"
    fontWeight: 400
    lineHeight: 1.33
  overline:
    fontSize: "12px"
    fontWeight: 600
    lineHeight: 1.33
    letterSpacing: "0.06em"
    textTransform: "uppercase"
  monoCaption:
    fontFamily: "SF Mono, ui-monospace, Menlo, monospace"
    fontSize: "11px"
    fontWeight: 400
    lineHeight: 1.36
rounded:
  hairline: "8px"
  card: "12px"
  surface: "14px"
  large: "20px"
  capsule: "9999px"
spacing:
  micro: "4px"
  tight: "6px"
  snug: "8px"
  default: "12px"
  comfortable: "16px"
  loose: "20px"
  section: "24px"
  page: "28px"
components:
  button-capsule:
    backgroundColor: "{colors.selection-tint}"
    textColor: "{colors.primary-text}"
    rounded: "{rounded.capsule}"
    padding: "18px 24px"
    typography: "{typography.body-emphasis}"
  button-utility:
    backgroundColor: "transparent"
    textColor: "{colors.secondary-text}"
    rounded: "{rounded.capsule}"
    padding: "6px 16px"
    typography: "{typography.caption}"
  row-history:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.primary-text}"
    padding: "12px 16px"
    typography: "{typography.body-emphasis}"
  badge-pending:
    backgroundColor: "{colors.pending-tint}"
    textColor: "{colors.state-pending}"
    rounded: "{rounded.capsule}"
    padding: "4px 8px"
    typography: "{typography.caption-emphasis}"
  badge-confirmed:
    backgroundColor: "transparent"
    textColor: "{colors.state-confirmed}"
    rounded: "{rounded.capsule}"
    padding: "4px 8px"
    typography: "{typography.caption-emphasis}"
  transaction-icon:
    backgroundColor: "Color(.secondarySystemFill)"
    textColor: "{colors.secondary-text}"
    rounded: "28% continuous cell (Blocks) / stemless bud (Tulip)"
    iconSymbol: "arrow.down / arrow.up / lock / lock.open"
    iconSize: "15-16px (Blocks) / 12.5-13px (Tulip)"
    note: "Leading 36x36 row glyph (LedgerRowIcon, wrapped by TransactionIcon, VaultMoveIcon, EmptyVaultMark). Unified container down the entire left rail: 28% continuous rounded square in Blocks (Quiet Cells) and stemless bud in Tulip (Quiet Buds). All historical activity rows stay flat and muted on secondarySystemFill; solid inverted ink is reserved strictly for the live protected Quantum vault row."
  row-inspector:
    backgroundColor: "transparent"
    textColor: "{colors.primary-text}"
    secondaryTextColor: "{colors.secondary-text}"
    padding: "8px 16px"
    typography: "iOS footnote / Android bodySmall"
    trailingHintSymbol: "doc.on.doc"
    leadingSymbol: null
    note: "Transaction detail (PaymentMetadataRow / InspectorRow). Label + value only, no leading field icon (Iconless-Row Rule). A row that acts, such as a copyable Address or Transaction ID, carries a trailing glyph; a tap copies the full value."
  divider-canvas:
    backgroundColor: "{colors.separator-hair}"
    height: "0.5px"
---

# Design System: felt

## 1. Overview

**Creative North Star: "The System Utility"**

felt should feel like one of Apple's own first-party apps — Wallet, Notes,
Find My, Health — quietly slotted into iOS rather than painted on top of it.
It has a small identity of its own: the block drawings, the padlock grid, the
Squared f icon, the Tulip look and the Signet mark (see Key Characteristics
and The Signet Colour Exception, §2). Everything else stays native: behaving
correctly on iPhone is the rest of its identity.

The system commits to native materials, native typography, native motion, and the
native semantic palette. felt draws no Liquid Glass of its own, on any iOS
version: its surfaces and buttons are quiet semantic fills (`.quaternary`, or the
sheet's own control fill), the same on iOS 18 and iOS 26+. See The No-Glass Rule
in §4. Colour is
reserved for state, never for brand. Numbers get the typographic care of a
chronograph face. Pending values stay quiet; only confirmed values are allowed
green.

- **Where content scrolls under fixed buttons or a bar, the system's scroll edge
  effect shows it running on behind them.** On iOS 26 and later, pinned buttons
  over scrolling content go in `safeAreaBar(edge: .bottom)` with
  `.scrollEdgeEffectStyle(.soft, for: .bottom)` (`softBottomBar`), not the
  automatic style, which laid a grey band behind the buttons in dark mode; tab and
  navigation bars apply the effect themselves, so a mask must never stop content
  at a system bar's edge (`scrollEdgeFade(underTabBar:)`). The app's own
  `scrollEdgeFade` is only the fallback below iOS 26. The soft edge is kept even
  at the largest text sizes, where the details behind the buttons can meet
  them.
  Why: with the soft edge you can see there is more to scroll; a fade above the
  buttons only hints at it. Android has no such effect and uses Material's own
  signs instead (`docs/android/DESIGN-ANDROID.md`, the charter).
- **Scrolled to the end, the last line stops 24 pt short of the buttons.** Content
  that scrolls under fixed buttons ends with 24 pt of room after its last line,
  on every screen pinned with `softBottomBar` (the Quantum vault and its
  introduction), so the last note doesn't sit on the button. While the content is still scrolled under the buttons,
  nothing changes. Android uses the same 24 dp (`spacing.section`), only once its
  page scrolls; a page that fits is unchanged.
  Why: with no room, the last line sat right on top of the button, which looked
  sloppy.

What this system explicitly rejects, pulled verbatim from docs/product/PRODUCT.md:

- Gamified crypto consumer apps (MetaMask, Coinbase Wallet, Trust Wallet)
- Hero-metric SaaS dashboards
- Neon-on-black "crypto default" aesthetic
- Heavy custom branding (mascots, illustrated empty states, signature gradients).
  *Exception 2026-12-06: the Tulip look (Block confirmation card, the Tulip
  look).*
- Liquid chrome and any rendered 3D object (retired 2026-12-06; see The
  No-Chrome Rule, §7)

**Key Characteristics:**

- **Drawings use the block style; the chrome artwork is retired.**
  The block style is the block card's faces (glass with rising liquid and a
  lit line, the grey mined block, the green block with a check, the
  inverted-ink block with a lock) and the padlock grid's rounded cells (62%
  of the pitch, corners at 28% of the cell, a shape drawn one tone brighter).
  Never use the chrome artwork (crystal ball, padlock, magnifier, hourglass,
  pot, or the rose shader that was in `dev/artwork`); it has been deleted
  from the app and the repo (The No-Chrome Rule, §7). Before choosing a style, read `main`'s
  latest commits and this file, never an unmerged branch (`tulip-theme` is
  an exploration, not the current style).
  Why: the chrome is the old style and the blocks are the new one.
- **The app icon is the Squared f** *(2026-12-07, the user's pick from three
  rounds of prototypes: Lock, Joined, Found, Level, Strip; then Dotted,
  Squared, Keyhole; then the f inside the lock as Cutout, Shackle, Outline)*.
  The padlock grid's nine by nine cells (62% of the pitch, corners at 28%)
  at 9% ink, and over them a lowercase f whose cells have fused into
  straight bars 92% of the pitch wide, corners at 28% of the bar: the stem
  on column 4 from row 2 to 8, the hook along row 2 out to column 7 with a
  one-cell tick down, the crossbar on row 4 from column 3 to 5. Black on
  white; the dark icon is white on black with the cells at 16%, and the
  tinted icon is the dark one in grey. The SVG masters are
  `docs/brand/app-icon.svg` and `docs/brand/app-icon-dark.svg`; render them
  at 1024 with no alpha into `AppIcon.appiconset`. It replaced the chrome
  crystal ball, which the No-Chrome Rule had retired.
  Why: the user liked Lock and Joined, wanted Joined's f drawn differently,
  preferred Squared, and chose it over the f-in-lock combinations.
- Semantic-only palette. Zero custom color extensions. `Color.primary`,
  `Color.secondary`, `Color.accentColor` plus three state hues (green, orange, red).
- Inverted-ink `AccentColor`: pure black in light mode, pure white in dark mode.
  Pure black/white appears here, in scanner overlays, and inside QR codes only.
- One sans family: San Francisco at native iOS text styles. No display pairings,
  no custom fonts, no fluid clamps.
- No Liquid Glass of the app's own. Surfaces and buttons are quiet `.quaternary` fills.
- Hairline `CanvasDivider` (0.5pt at `Color(.separator)`) where a single-canvas
  detail needs separation. Home and History activity rows use spacing alone.
  No card stacks, no nested containers — with one narrow, documented exception
  for the seed cards (The Seed Card Exception, §5).
- Motion is exponential ease-out, in the 180–350ms range. Seven named animations
  carry the full vocabulary: press feedback, sheet cross-fade (in-sheet flow
  swap), payment-received celebration, active progress, block arrival, copy
  reading and mark carry (§6). Nothing decorative beyond that.
- One inspector pattern for detail rows (transaction detail): secondary label +
  trailing value (regular weight, adaptive wrapping). A row that acts, such as a
  copyable Address or Transaction ID, adds a trailing `doc.on.doc` glyph. No
  leading field icon; see The Iconless-Row Rule, §5.

### Payment flow consistency

- Full-height payment screens use the app canvas in both themes: white in
  light mode and black in dark mode. Compact, content-fitting sheets retain
  their elevated surface (`walletSheetSurface(fillsScreen:)`).
- Every completed payment uses the shared large amount hero. Unit words such
  as `sat` are vertically centered beside the numerals.
- Done is secondary. Receive keeps Copy and Share, both secondary, under the
  QR, which shrinks to fit narrow windows.
- A note about the amount takes the conversion line under it (Family's
  pattern): plain words with no glyph, red for an error, the caution's ink for
  a caution (the label's ink in light mode and orange in dark; see Pending
  Orange), secondary for information. The line is already there, so the note
  costs no room and the amount never moves when one appears; with no price to
  show, the line is held empty. It is never truncated: a note that wraps at a
  larger text size takes its extra lines from the amount. Send's "Not enough
  bitcoin" is said this way (`CurrencyAmountDisplay`, `AmountNoteLine`).
- Payment facts use regular footnote/bodyMedium type, secondary labels, primary
  values, 8pt/dp vertical padding, and a centered 320pt/dp maximum column width.
  Tappable rows retain at least 44pt/48dp touch height. At accessibility sizes,
  labels stack above full values; both platforms also adapt when an ordinary-size
  value cannot fit horizontally. Monetary values must remain readable.
- History receipts are a deliberate spacing exception: full-width facts,
  12pt/dp vertical padding, and native minimum row heights.
- Idle QR screens have no waiting clock, glow, or label. Actionable failures
  and the received amount remain. Meaningful status updates are announced once
  through native accessibility facilities.
  *On chain exception (2026-10-02, amended 2026-11-29):* a deposit takes
  10–60+ minutes, so once one is seen its amount takes the QR's place with a
  small spinner and "Pending" under it — see **On chain receive status**. The
  idle address itself stays as quiet as any other QR.

### Activity detail screens *(amended 2026-12-13)*

Transaction receipts push full-screen onto the Wallet tab's navigation stack
from both Home and History on iOS and Android instead of opening in a bottom
sheet.

- Receipts use the app canvas (`Color(.systemBackground)` / `colorScheme.background`),
  an inline centered title (`screenTitle(_:)` / `CenterAlignedTopAppBar` +
  `TitleWithSignet`, carrying the Signet mark when on Signet), the bare back
  chevron with native back navigation (`.bareBackButton()` / `BarBackButton`),
  and keep the bottom tab bar visible like History and Quantum vault.
- Vault moves keep their in-place cross-fade between the move-in and move-out
  halves so switching halves does not build an unbounded push stack.
- Why: vault receipts with Espresso's expandable check and statistics outgrew
  a content-fitting sheet, scrolling inside a swipe-to-dismiss sheet fought the
  dismissal gesture, and pushing matches every other drill-down on the Wallet
  tab (Settings, Quantum vault, History).

*Prior specification (2026-09-06, retired for transaction receipts):*

History and Home activity details share native sheet presentation on iOS and
Android, while retaining the existing payment-specific content and actions.

- Every transaction opens a sheet over its list with a centered title and drag
  handle. Dismiss by swipe, native accessibility escape, or Android Back. No
  redundant top-left close X.
- Keep one trailing header control for shareable artifacts; receipts show
  Share directly.
- Preserve the green check for completed receipts and red cross for failed
  receipts, plus the lifecycle text.
- Preserve explorer references. Keep action footers visible while long detail
  content scrolls.

## 2. Colors: The Inverted-Ink Palette

A semantic-only palette built on iOS system colors plus three state hues. The
single committed brand choice is the inverted `AccentColor`: black on light, white
on dark.

### Primary

- **System Ink** (light `#000000` / dark `#FFFFFF`): the `AccentColor` defined in
  `ios/felt/Resources/Assets.xcassets/AccentColor.colorset`. Used for tints and
  the inverse-ink fill of the solid sheet CTA (see `FullWidthCapsuleButtonStyle`).
  The ink reads as system label everywhere.

### Neutral

- **Label** (`Color.primary`, light `#000000` / dark `#FFFFFF`): every body line
  and every non-state text element. Roughly 14+ direct usages.
- **Secondary Label** (`Color.secondary`, light `#3C3C434D` / dark `#EBEBF599`):
  timestamps, captions, hint text, the unit-toggle ("sats" / "₿") label.
- **Surface** (`Color(.systemBackground)`, light `#FFFFFF` / dark `#000000`): the
  canvas behind every screen, and every background that needs to contrast with
  `.primary` ink.
- **Hairline** (`Color(.separator)`, light `#3C3C4349` / dark `#54545899`): the
  fill of `CanvasDivider` (0.5pt). The only separator on a canvas.

### State

State colors are iOS system semantics, never custom hex. They appear at full
opacity for foreground (icon, status text) and at low opacity (10–18%) when used
as a tinted background.

- **Confirmed Green** (`Color.green`, ≈ `#34C759` / `#30D158`): green is the
  receiver's reward. A completed incoming transaction uses green for its primary
  `+amount`; outgoing amounts remain `.primary`, and pending amounts remain
  `.secondary`. Green also lives in **off-row / detail-surface success
  states**: the block that turns green on the block confirmation card once a
  payment is in it (`BlockConfirmationCard`), and the check on Send's result
  once the payment's block is found.
  *As of 2026-07-05 the home received-delta beat is no longer green.* The leading
  directional arrow is always `.secondary` regardless of direction or state;
  only the received primary amount turns green on a ledger row.
- **Pending Orange** (`Color.orange`, ≈ `#FF9500` / `#FF9F0A`): foreground for the
  actionable caution and asynchronous settlement. *(2026-12-04: a
  caution said in words with no glyph, the note under an amount or the title of
  a note after detail rows, is never red and
  never a custom amber. In dark mode it is this orange; in light mode, where
  plain orange is 2.2:1 on white, it is the label's ink, as Apple's own apps
  write it, and the orange stays on the glyphs. One token,
  `ErrorSeverity.noteForeground`; Android `noteColor`, from
  `FeltColors.cautionText`.)* Idle receive QR screens
  have no orange clock, pulse, or waiting label (the on chain Status row is a
  plain monochrome row value). It does **not**
  appear on a transaction *row* — a pending row is the muted `.secondary` amount
  alone (amended 2026-06-01) — nor on the transaction detail sheet, whose pending
  state is a monochrome "Pending" `Status` row (2026-07-05(c)). When used as a
  background it lives at `.opacity(0.1)` — the quiet-pending principle made visual.
- **Error Red** (`Color.red`, ≈ `#FF3B30` / `#FF453A`): the `.failed` status
  foreground and destructive-action accents. *(2026-10-18: also the words of an
  amount note, for caution as well as error, since orange text fails contrast on
  a light background. In light mode the note resolves `systemRed` at increased
  contrast (≈ `#D70015`), through the one token `ErrorSeverity.noteForeground`;
  Android uses `colorScheme.error`.)* *(Amended 2026-12-04: for an error only.
  A caution is never red; see Pending Orange.)* As a tint background it appears at
  `.opacity(0.18)` (e.g. the authorizing-overlay destructive surface).

### Selection / Pressed

- **Selection Tint** (`Color.primary.opacity(0.12)`): selected toggle capsules
  (Donate's coin picker), multi-select chips. Tints, never fills. The one fill is
  Max on the Send tab (§5, The Max Capsule Exception).
- **Press feedback**: opacity drop to `0.7` (disabled to `0.4`) inside
  `FullWidthCapsuleButtonStyle`, plus the `PressableButtonStyle` 0.97 scale (0.09s
  down, 0.18s spring back). No color shift.

### Named Rules

**The Semantic-Only Rule.** No file in `ios/felt/` defines a custom
`extension Color`. If a new color is needed, it is either a system semantic
(`Color.primary`, `Color.secondary`, `Color.accentColor`, `Color(.systemBackground)`,
`Color(.separator)`) or one of three state hues at a stated opacity. There is no
fourth case.

**The One Green Rule.** *Amended 2026-07-21:* within a ledger row, green belongs
only to the primary amount of completed incoming money: green `+amount` for an
incoming transaction. A completed outgoing amount is unsigned `.primary`;
pending amounts are unsigned `.secondary`.
The title, timestamp, leading arrow, and converted sub-amount never turn green.
The shared `TransactionAmountColumn` is the canonical implementation; do not
re-derive the sign or color elsewhere. Direction for outgoing rows is already
carried by the title and upward arrow, so a minus sign adds noise without new
information.

Outside ledger rows, confirmed green also appears in deliberate success
states, such as the confirmed block on the block confirmation card.
*Amended 2026-07-05: the home-screen received-delta beat is no longer green.* The
green `✓ +amount` celebration under the balance was retired as corny; the hero
balance now rolls upward (`.contentTransition(.numericText())`) and a **monochrome**
`+amount` (`.secondary`, in `MainWalletView.receivedDeltaBeat`) confirms the exact
receipt in the fiat slot, with a `.success` haptic for background receipts.

*Amended 2026-07-05(b)→(c): what was "corny" was the **small** green
`checkmark.circle.fill` + "Received" **worded badge**, not green itself.* The brief
2026-07-05(b) removal of the green check from the payment status screen and the
detail sheet was **reverted**.
The amount is not repeated in the detail rows (a value appears once per screen, §7). The detail sheet regains a green check too, but as the
**large** 64pt one (below); only the small worded "✓ Received" badge stays retired.

The detail sheet (`TransactionDetailView`) is a **hero state slot above a crisp
`.primary` amount hero**. A completed transaction opens as a compact native
receipt sheet over its activity list, with no explicit close control; swipe or
tap the scrim to dismiss. The presenting canvas takes a restrained 2–2.5pt blur
beneath the native dimming scrim. Pending and failed states
retain the large detail workspace. The slot resolves by state: a **completed**
transaction shows the 64pt green
`checkmark.circle.fill`; a **failed** one shows the 64pt red `xmark.circle.fill`;
both bounce in on open (`.symbolEffect(.bounce, value: didAppear)`), matching the
payment-success entrance. A **pending** transaction shows no glyph. The old
directional-arrow-on-a-circle hero and the small green "✓ Received" badge are gone.
State also rides an explicit **`Status` row** — the first detail row, monochrome
value (the hero glyph already carries the colour): completed → **Confirmed**;
pending → **Pending**; failed → **Failed**. A **`Date` row** follows. Metadata is a
plain two-column label/value list with no leading field icons; only copyable
values receive a trailing affordance. Remaining rows are conditional essentials:
**Network fee** when `> 0` on a sent payment, then **Address** and
**Transaction ID**. Opaque reference values render as
`prefix(8)…suffix(6)` while their Copy action preserves the full value.
The Address row stays copyable and the receipt keeps checking while a deposit
is in flight. *(Amended 2026-11-29.)* A seen,
pending incoming deposit drops its **Status** row and shows, under the hero
amount, the same progress as the Receive tab ("Pending" until the payment is
in a block), and reads **Confirmed** once it is. The **Type**
row stays omitted (the nav title names kind/direction).

**Failed History rows.** On iOS and Android, show an X in the existing muted
icon circle and use the same muted, unsigned primary amount as pending payments.
Preserve the two-line title/date layout and row height, without a visible status
label. The X distinguishes failure without relying on color. Accessibility
continues to announce the transaction's failed status. Failed remains a terminal
status, separate from pending behavior.

**The Quiet Pending Rule.** *Amended 2026-06-01.* On **any transaction row**,
pending/waiting is conveyed by the muted
`.secondary` amount **alone**: no badge, no icon, no orange. (The
`arrow.triangle.2.circlepath` per-row refresh button was removed; manual
re-check lives on History pull-to-refresh, `.refreshable { await
walletManager.refresh() }`.)
Idle receive screens also omit the waiting clock and label.
*On chain exception (2026-11-29):* a seen deposit's row shows "Pending" where
its time sits and titles "Receiving Bitcoin",
because a muted amount alone was being read as money already in the wallet.
It is still plain secondary text, no badge or colour.
Meaningful progress and received amounts remain visible. History's pending state
uses a monochrome "Pending" `Status` row. Never a full-saturation pill or loud
"PENDING" wordmark.

*Amended 2026-07-21: only a completed incoming row uses a sign: green `+amount`.
Completed outgoing rows are unsigned and `.primary`; their title and upward arrow
already carry direction. Pending rows are also unsigned and muted.*

**The Fiat Sub-Amount Rule.** When
`settings.showFiatBalance && priceService.btcPriceUSD > 0`, any sat-unit row
renders its configured primary amount with the converted value below it in
`.system(.subheadline, design: .rounded).weight(.regular) / .secondary /
.monospacedDigit()`. The primary value is the neighboring
`.system(.body, design: .rounded).weight(.medium)`: enough hierarchy to preserve
the configured primary currency without making the conversion read like tiny
metadata. Fiat re-renders silently on price
ticks; no `.contentTransition`. Same gate as the hero balance fiat line, so
turning fiat off in Settings clears the entire app uniformly.

**The Amount Column Rule.** No list row has a left-of-amount indicator anymore:
the transaction `arrow.triangle.2.circlepath` refresh button was removed
(2026-06-01). Every row's amount
anchors to the trailing edge so the column reads as one straight vertical line
down the list. The title column's flexible frame (scaled `72pt` minimum, `maxWidth: .infinity`)
pushes the trailing amount column right without a `Spacer`; the trailing edge
stays fixed.

**The Signet Colour Exception** *(2026-12-11)*. While the wallet is on Signet,
every screen carries the Signet mark in its top bar: one rounded cell (corners
at 28% of the side) and the word "Signet". On the wallet's home screen the mark
is the title, in the headline style; on every screen or sheet with its own title
it sits under that title, in the system's subtitle slot (`SignetMark`,
`screenTitle(_:)`). On Bitcoin nothing shows. The cell is Bitcoin Core's Signet
colour, `#DCF729`, a yellow-green: Core turns its orange icon 35° round the
colour wheel for Signet. It and SHRINCSnet's cyan blue are the only colours
felt takes from outside the system palette, and they are used for nothing
else. The word is that colour in dark
mode and the label's ink in light mode, where the yellow-green is too faint to
read on white. On SHRINCSnet, a signet too, the mark is the same cell with the
word "SHRINCSnet", in its own cyan blue, `#21B8F2`, so the two test networks
are never mistaken for each other; the yellow-green stays Signet's alone. The
cyan blue follows the same rules: the cell always, the word only in dark mode.
Why: orange means real bitcoin across the Bitcoin world, so a test network must
not wear it, and a mark in the top bar costs no layout space and works on every
iPhone, notch or island.

## 3. Typography

*Rewritten 2026-08-03. The system below is reified in code — it is no longer
prose that the implementation is expected to follow by hand. That gap is what
produced 465 `.font()` call sites across ~65 distinct specs, six sizes serving
one amount role, and a home balance in a different typeface from the amount you
type one screen later.*

**Body Font:** San Francisco (`SF Pro`), via the iOS system font stack. No
`Font.custom(...)`, no font files in `Resources/`. **This is an iOS-specific
rule**, and the reason is worth recording: SF Symbols are drawn to SF Pro's cap
height and weight axis, so pairing them with any other family desynchronises
icon-and-label alignment across every `Label`, settings row and the tab bar —
and alerts, action sheets, the share sheet and the keyboard render in SF Pro
regardless, so a bundled body face would leave the app permanently mixed-face.
Android incurs neither cost and ships Geist; see DESIGN-ANDROID.md.

**Mono Font:** San Francisco Mono, used for mnemonic words, addresses, and any
place a hex/base58 string would otherwise blur.

**Character:** the silent typographic confidence of a native iOS app. Type is
applied by *role*, through `.feltText(_:)` and `.feltAmount(_:value:)` — never
by a bare `.system(size:)` or a hand-written `.tracking()`. A role carries font,
face, weight, tracking, casing, line limit and numeric treatment as one value,
because those travelling separately is exactly how a call site came to take the
size and forget the tracking, or take the tabular figures and forget the digit
transition.

### The roles

Defined in `ios/felt/DesignSystem/FeltTextRole.swift`.

| Role | Size | Weight | Tracking | Notes |
|---|---|---|---|---|
| `amountHero` | 52pt, scaled vs `.largeTitle`, capped 70 | semibold | −0.025em | balance, amount entry, payment review and success; proportional figures |
| `amountConfirm` | 40pt, vs `.title`, capped 56 | semibold | −0.010em | transaction detail; proportional figures |
| `amountCompact` | 28pt, vs `.title2`, capped 40 | semibold | −0.005em | QR-adjacent; proportional figures |
| `amountRow` | `.body` | medium | 0 | list rows, fee lines, sub-balances |
| `numberPadKey` | `.title` | regular | 0 | tabular, so keys don't shift width |
| `title` | `.title` | semibold | 0 | onboarding heroes, modal headings |
| `title3` | `.title3` | medium | 0 | in-flow section heads |
| `bodyEmphasis` | `.body` | semibold | 0 | button labels, row titles |
| `body` | `.body` | regular | 0 | prose, settings rows, detail values |
| `textLink` | `.subheadline` | medium | 0 | borderless tertiary actions |
| `metadata` | `.footnote` | regular | 0 | timestamps, secondary row text |
| `caption` | `.caption` | regular | 0 | incidental chrome only |
| `overline` | `.caption` | semibold | 0.06em | uppercase section headers |
| `monoBody` / `monoCaption` | `.subheadline` / `.caption2` | regular | 0 | hex, mnemonics, addresses |

**Metadata sits at `.footnote` (13pt), not `.caption` (12pt).** Metadata is
already demoted by secondary ink; stacking the 12pt floor on top of that is a
double demotion that pushes it under the legibility line. `caption` and
`caption2` are reserved for genuinely incidental chrome.

### Notes on particular roles

- **The amount ladder is four rungs and no more.** Amounts are typed by role,
  never by point size. Six sizes serving this one job (64/56/53/48/44/32) is how
  the balance and the amount being typed one screen later ended up in different
  typefaces at different weights. `amountHero` covers the balance *and* live
  entry deliberately: they are the same object and now say so.
- **No `design: .rounded`.** It previously applied to the send/receive heroes
  but not the home balance, so the two most important numbers in the app were
  set in different faces. Everything is SF Pro.
- **Navigation-bar titles** — including the flow screens (Send, Receive) — use
  the **native inline title**
  (`.navigationTitle` + `.navigationBarTitleDisplayMode(.inline)`), so they
  centre to the screen and scale via the system. Do not use `title3` or an
  ad-hoc `.principal` font for a nav-bar title.
- **Text Link** is always applied via `.textLinkButton()`
  (`TextLinkButtonStyle`), never hand-rolled per site: "Show all", "Check
  faucet status", "Open iOS Settings".
- **Overline** is the only uppercase in the system, and casing lives in the role
  so no call site has to remember it. Use the shared `SectionHeader`.

### Hierarchy

- **Balance** (`.largeTitle.bold()` + `.monospacedDigit()` + `.contentTransition(.numericText())`):
  the wallet balance and the recovered-amount counter. Tabular figures, animated
  digit-by-digit on change. The single most important typographic moment in the
  app. `MainWalletView.swift`.
- **Onboarding Hero** (`.largeTitle.weight(.heavy)` + `.tracking(-0.5)`): one
  treatment for every step's title, welcome included — all of them the top
  `OnboardingStepHeader` in `OnboardingChassis.swift`.
- **Title** (`.title.weight(.heavy)` / `.weight(.semibold)`): modal headings,
  such as Donate's. `DonateView.swift`.
- **Title3** (`.title3.weight(.medium)`): in-flow section heads such as the
  send/receive transaction-type label, and in-body modal headings.
  Note: navigation-bar titles — including the
  flow screens (Send, Receive) —
  use the **native inline title** (`.navigationTitle` + `.navigationBarTitleDisplayMode(.inline)`,
  ~17pt), so they center to the screen and scale via the system. Do not use
  Title3 (or an ad-hoc `.principal` font) for a nav-bar title.
- **Body Emphasis** (`.body.weight(.semibold)`): primary button labels (inside
  `capsuleButton()` / `FullWidthCapsuleButtonStyle`), history row title.
- **Body** (`.body`): default for prose, settings rows, detail values.
- **Text Link** (`.subheadline.weight(.medium)`, `.secondary`): borderless
  tertiary actions — "Show all", "Check faucet status", "Open iOS Settings".
  Always applied via `.textLinkButton()`
  (`TextLinkButtonStyle`), never hand-rolled per site.
- **Callout** (`.callout`): supporting descriptive text under hero headings,
  e.g. "One at a time, or paste them." — the onboarding chassis
  subhead slot (`OnboardingChassis.swift`).
- **Caption Emphasis** (`.caption.weight(.semibold)`, tracking `0.06em`,
  uppercase): history section headers ("TODAY", "YESTERDAY", "THIS WEEK").
  `HistoryView.swift`.
- **Caption** (`.caption` / `.caption2`): timestamps, pending badges, unit toggle.
- **Mono Caption** (`.system(.caption2, design: .monospaced)`): anywhere a hex
  string would otherwise mush.

### Named Rules

**The Tabular Figure Rule.** Every balance, amount, and fee chains
`.monospacedDigit()`. Every numeric value that changes chains
`.contentTransition(.numericText(value:))` so digits slide rather than reflow.
This is non-negotiable; numeric jitter on a money value reads as broken.

*Amended 2026-10-24: an amount being typed is the exception.* `.numericText`
matches the old string to the new one from both ends, so once a grouping
separator appears or moves it rolls the digits in between: typing the last 0
of 2,100 rolled a 0 in after the 1. While it fits at full size, the keypad's
amount (`AmountLockup` with `isEntry`) is one view per glyph, each named by
its place in the typing. The digit just typed arrives at the end, the others
slide aside, and a moved separator blur-replaces. Past full size it is the one
`Text` with `.numericText` again, so a long amount still scales as a unit.

*Amended 2026-12-07: row amounts (`.amountRow`) omit `.numericText`.* Row
amounts autoscale (`minimumScaleFactor: 0.3`) to stay on one line at any
magnitude, and `.minimumScaleFactor < 1` collides with `.numericText`. Rows
still carry `.monospacedDigit()` and cross-fade unit/privacy swaps as a whole.

*Amended 2026-12-10, iOS: display amounts set proportional figures.* The three
display roles (`amountHero`, `amountConfirm`, `amountCompact`) no longer chain
`.monospacedDigit()` (`FeltTextRole.proportionalFigures`). A display amount
stands alone on its line, so it has no column to keep, and tabular figures
gave every 1 a full digit's room: ₿21,000 was spaced like a table cell. Rows,
fee lines, sub-balances and the keypad's keys stay tabular, because they sit
in columns or must hold still under a finger. The digit transition is
unchanged. `TypographyGuardTests` pins both halves.

**The System-Style Rule.** *Amended 2026-08-03.* Text is applied by role
(`.feltText(_:)` / `.feltAmount(_:value:)`), and roles resolve to named iOS
text styles so Dynamic Type works from xSmall through AX5. A bare
`.system(size:)` outside `DesignSystem/` is a bug; the only exceptions are SF
Symbol glyph sizes. No `.system(size: 14)` to "make it fit";
pick the right role and let the layout breathe.

**The Leading Rule.** *Added 2026-08-03.* A size change is a line-box change.
Hero roles carry their own leading, and a reserved height for a hero is computed
from `FeltTextRole.lineHeight(at:fonts:)` — never from a constant. A constant
box around scaled text is a crop waiting to happen: the home status line held an
18pt slot around a `.body`, whose line box is ~22pt, so it was clipping at the
*default* text size. Reserved heights must stay fixed within a text size, so a
unit swap cannot reflow the canvas, while growing with it, so large text is not
cropped. (Android enforces the same rule mechanically via `TextStyle.atSize`;
see DESIGN-ANDROID.md.)

**The Size-Role Rule.** *Added 2026-08-03.* Amounts are typed by role —
`amountHero` / `amountConfirm` / `amountCompact` / `amountRow` — never by point
size. Six sizes serving one role is how the same number came to render in two
typefaces on adjacent screens.

**The Lockup Rule.** *Added 2026-08-03.* A unit is never joined into a numeral
string. Formatters return `AmountParts { value, affix }` and `AmountLockup`
composes the two, subordinating a unit *word* on three axes — half the size, one
weight step down, secondary ink — while leaving a currency *symbol* at full ink
and weight. The unit sits on the digits' **baseline**, not their cap line: a unit
word is lowercase, so its visual mass is at x-height, and lifting it to the cap
line leaves it floating like a superscript. At parity the unit occupied roughly a
third of the lockup while carrying none of the information.

*Amended 2026-12-10, iOS: the bitcoin sign, the conversion, and Send's
margin.* In a display amount the ₿ keeps the digits' size and ink but is set
in regular weight, with 0.035 em after it (`AmountLockup`'s symbol run). At
the digits' semibold it read as one more digit, tight against the first.
Other currency symbols are unchanged. `amountHero` tracks at −0.025 em. The
conversion under the amount is `body` in regular weight, 6 pt below
(`AmountPairMetrics.spacing`): a second line, not a second headline. On the
Send tab the pair is set flush left on the recipient mark's margin
(`CurrencyAmountDisplay(alignment: .leading)`), so the mark, the address, the
amount and Max share one edge. Everywhere else it stays centred. The user
picked this (Flush) from five lockups prototyped side by side in
`dev/prototypes/send-address-first/lockup.html` (Tuned, Quiet, Raised, Light,
Flush).

**Tracking is expressed in em, never in points.** A point value is correct at one
text size and wrong at every other. Five of the six hand-rolled section headers
froze `.tracking(1.2)` — 0.1em at 12pt, nearly double the documented 0.06em.

## 4. Elevation

The system is **flat by default with one elevation layer**: a quiet
`.quaternary` fill, the same on every iOS version. Surfaces sit directly on the
canvas; depth comes from that fill and the `CanvasDivider` hairline, not from
shadows.

There are **no** `.shadow(...)` modifiers in the production view tree. Depth is
carried entirely by quiet fills and the `CanvasDivider` hairline; the
only "lift" the system ships is a single subtle press scale (0.97 via
`PressableButtonStyle`, 0.09s down / 0.18s spring back). (The home-screen success
toast that once held the lone shadow was retired in favor of the balance-anchored
received-delta beat — see Notifications.)

### Material Vocabulary

- **Quiet surface** (`.quietSurface(in: shape)`): a `.quaternary` fill on the
  canvas; inside a bottom sheet, the sheet's own control fill. Used for the
  seed card, the server field, the onboarding back button and other containers
  that hold real interactive content.
- **Input surface** (`.inputSurface(in: shape)`): the quiet surface plus a 0.5pt
  `separator` edge, for text-entry containers.
- **Capsule button** (`.capsuleButton()`): see Buttons in §5.

All three live in `ios/felt/Views/Components/SurfaceModifiers.swift`.

### Named Rules

**The Flat-By-Default Rule.** No drop shadows on cards, buttons, rows, or any
surface that lives *in* the canvas. No glow rings, no inner shadows, no glossy
highlights. Depth on the canvas is conveyed by translucent materials and
hairline `CanvasDivider`s, not by elevation geometry.

**No-Shadow Absolute.** There are zero `.shadow(...)` modifiers in the app, and
no exceptions. The Floating-Toast Exception that once permitted a single soft
shadow on `NotificationBadgeView` is retired along with the toast itself (the
home receive confirmation now lives on the balance — see Notifications). If you
find yourself reaching for a shadow, the layout is wrong; the alternative is a
hairline `CanvasDivider` or a quiet fill.

**The No-Glass Rule (2026-12-06).** felt uses no Liquid Glass. Never call
`.glassEffect`, `GlassEffectContainer`, `.buttonStyle(.glass)` or
`.glassProminent`. A surface is a quiet fill, and it belongs only on container
shapes (`Capsule`, `RoundedRectangle(cornerRadius: 12)`) that hold real
interactive content, never on text for texture. Every toolbar item turns off
iOS 26's shared glass background with `.withoutSharedBackground()`, so toolbar
icons stand bare on the canvas. The navigation back button is the one system
control replaced to lose its glass: `.bareBackButton()` hides it and puts a
bare `chevron.backward` in the leading slot, with the swipe back kept working
(every pushed screen: Settings and the pages under it, History and the vault,
2026-12-07; iOS gives the system back item no way to drop its shared
background). Android's `BarBackButton` is the same bare chevron, with no
circle behind it. What else iOS draws itself and gives no
way to turn off stays as the system draws it: the floating tab bar, menus,
alerts and the keyboard. Do not replace those with custom controls to get rid
of their glass; they stay native.

## 5. Components

### Buttons

- **Shape:** `Capsule()` is the default for every full-width action — primary
  and otherwise. `RoundedRectangle(cornerRadius: 12)` for inline pill chips
  and notification cards. No rectangular buttons.
- **Primary & Secondary — `.capsuleButton()`** (= `FullWidthCapsuleButtonStyle`):
  full-width capsule with a `.quaternary` fill on every iOS version (solid
  inverse ink inside a bottom sheet). `.body.weight(.semibold)`,
  `.padding(.vertical, 18)`. Pressed state: scale 0.97 and opacity 0.85.
  Disabled: the grey `DisabledControlOpacity` pair.
  **This is the only button surface vocabulary in the app.** Defined in
  `ios/felt/Views/Components/SurfaceModifiers.swift`. Used everywhere a
  button needs a visible affordance: Create Wallet, Continue, Send,
  Receive, Copy, Restore, etc. *(2026-10-18: a payment's commit is no longer
  the white primary. Send's "Send {amount}" uses the quiet
  `.flatSheetSecondaryButton()`, as Android's neutral `PrimaryButton` fill
  already did.)*
- **Text link — `.textLinkButton()`** (= `TextLinkButtonStyle`): the canonical
  borderless, text-only tertiary action. `.subheadline.weight(.medium)`,
  `.secondary`, press-dim to 0.6, disabled 0.4 — the same feedback family as
  `capsuleButton()`. The style owns font + color + feedback only; layout
  (full-width, padding, an optional leading SF Symbol) stays at the call
  site, since text links range from inline ("Show all") to full-width. Used
  for "Show all" / "Hide all" on the recovery words, "Check faucet status",
  "Open iOS Settings" and "Copy Espresso's entries as JSON". Defined
  in `ios/felt/Views/Components/SurfaceModifiers.swift`.
- **Utility — `.buttonStyle(.plain)`** with a bare SF Symbol (no text label),
  often wrapped in `.quietSurface(in: Capsule(), interactive: true)` when the
  symbol earns a surface. Reserved for **icon-only** actions: the
  unit-symbol toggle on the main wallet, the "Back" chevron, and inline
  chevron disclosures. Text links go
  through `.textLinkButton()`, not raw `.plain`.
- **Press feedback — `PressableButtonStyle`**: 0.97 scale on press down
  (`.snappy(0.09)`), spring back on release (`.snappy(0.18)`). Apply only
  where the button style doesn't already carry feedback.

### History Rows

The canonical list pattern. Listed in
`ios/felt/Views/History/HistoryView.swift`; each row is
`ios/felt/Views/Components/TransactionRowView.swift`.

- **Leading**: one unified 36×36 row icon (`LedgerRowIcon`, wrapped by
  `TransactionIcon`, `VaultMoveIcon`, and `EmptyVaultMark`) across Home,
  History, and the Wallet tab's vault row *(amended 2026-12-13: retired the
  circles on payment rows and the miniature shaded `BlockFace` tiles on vault
  rows so every row shares one silhouette, one glyph stroke weight, and one
  calm contrast level)*.
  - **Container**: in the Blocks theme, a flat 36×36 continuous rounded square
    with corners at 28% (`10 pt`, matching `SignetMark`, QR modules, and
    `SealCellGrid` — Quiet Cells). In the Tulip theme, a 36×36 stemless tulip
    bud (`Tulip.RowBud` — Quiet Buds).
  - **Historical activity rows**: always flat `Color(.secondarySystemFill)` with
    a muted `.secondary` `.medium` SF Symbol — `arrow.down` for incoming,
    `arrow.up` for outgoing, `lock` for moved into vault, and `lock.open` for
    moved out of vault (16 pt arrows / 15 pt locks in Blocks; 13 pt arrows /
    12.5 pt locks in Tulip, optically centred in the bud). Past rows never wear
    inverted ink, gradients, bevels, or drop shadows; state colour lives only on
    the trailing amount (see the One Green Rule).
  - **Live vault row (`VaultRow`)**: shares the same 36×36 container shape.
    Empty uses the quiet surface and `lock.open`; moving in or out uses the
    quiet surface with a flat rising fill clipped to the container (16% primary
    ink in Blocks, 32% `Tulip.petal` in Tulip) behind `lock` or `lock.open`;
    solid inverted ink (`Color.primary` fill with `Color(.systemBackground)`
    `lock.fill`) is reserved strictly for the live `Protected` / `Opening`
    vault state.
  - **Android**: the same unified `LedgerRowIcon` (`ui/components/LedgerRowIcon.kt`,
    wrapped by `DirectionIcon`, `VaultMoveIcon`, `EmptyVaultMark`, and
    `VaultRow`) with `RoundedCornerShape(size * 0.28f)` in Blocks and
    `Tulip.RowBudShape` in Tulip, `surfaceContainerHigh` + outlined Material
    glyphs on quiet rows, and `onSurface` + filled `Lock` on the live
    protected vault row.
- **Title**: left-aligned, `.body.weight(.medium)`, single line. **Kind-first,
  capitalized kind, lowercase verb**: "Bitcoin received", "Bitcoin sent",
  "Sent to yourself", and for the vault "Moved into vault" and "Moved out of
  vault". Single source of truth: `WalletTransaction.displayTitle`
  (`WalletTransaction.swift`) and `displayTitle(vaultMove:)` (`VaultMove.swift`),
  reused by the History/Home rows, the receipt's title **and** History's
  search, so a row and the receipt it opens always read identically.
  *(2026-06-01: was verb-first lowercase; unified to kind-first.)*
  *(2026-10-02, amended 2026-11-29: a payment on its way in titles as
  **"Receiving Bitcoin"** while it waits for its first confirmation, and
  "Bitcoin received" only once it is in a block. "Received" must never assert
  money that hasn't arrived. A vault move in flight titles "Moving into vault"
  or "Moving out of vault" the same way. Its row note and receipt use the
  shared on chain vocabulary; see **On chain receive status**.)*
- **Timestamp**: `.caption`, `Color.secondary`, immediately under the title.
  Formatted with `RelativeDateTimeFormatter(.abbreviated)` ("2 hr ago", "3 d ago").
- **Trailing amount**: `.feltText(.amountRow)` (`.body`, `.medium`, tabular
  digits, single line, scales down to `0.3` without `.numericText`). Completed
  incoming → green `+amount`; completed outgoing → unsigned `.primary`; a move
  into or out of the vault is neither received nor sent, so unsigned
  `.primary`, never green; pending → unsigned `.secondary`.
- **Never cut short** *(2026-12-04, amended 2026-12-07)*: on iOS, a row's shape
  never depends on its amount. At the seven standard text sizes every row stays
  horizontal with the amount anchored to the trailing edge, yielding in order:
  (1) slack between title and amount down to the 14pt stack gap, (2) the title
  truncates with a tail ellipsis down to a scaled 72pt floor while long
  timestamps use their short form ("59 min ago" → "59m", "Yesterday 10:42 PM" →
  "Yesterday", prior-year dates → short numeric date) as soon as the title
  column narrows past them, and (3) the amount and its fiat line scale down to
  `0.3` inside their unscaled line boxes. At accessibility text sizes iOS stacks every row
  uniformly (title, time, then amount and fiat at the leading edge, still
  scaling to `0.3`). On Android, whenever the time no longer fits beside the
  amount, as with a nine-digit amount on a small phone or the largest font, the
  row stacks (`LedgerRowLayout`). iOS `TransactionRowView` and `VaultRow`.
- **Edges** *(2026-12-04)*: History's and Home's rows run on under the tab bar,
  which fades them itself (Home's top mask reaches under the bar,
  `scrollEdgeFade(underTabBar:)`; it used to stop at the bar and cut the last
  row). On Android they meet the navigation bar at its hairline, with no fade.
  The rule behind both is in the Overview (scroll edge effect) and the Android
  charter.
- **A date ahead of the clock** *(2026-12-04)* reads as the time or date it
  carries, never "Now" until it comes (a payment made on a phone whose clock
  was wrong). "Now" is within a minute either way.
- **Pending indicator**: no badge or spinner on the row. Pending is the muted
  `.secondary` amount and the word "Pending" where the time sits (the
  `arrow.triangle.2.circlepath` refresh button was removed 2026-06-01). Manual
  re-check is History pull-to-refresh (`walletManager.refresh()`); opening
  History also syncs once.
- **Separator**: none. Home and History activity rows flow on the canvas with
  spacing and section grouping carrying the rhythm.
- **Entrance**: none — rows appear in place. *(Retired 2026-07-06.)* The list
  once staggered its first eight rows in on appearance, but `HistoryView`
  **remounts on every visit**, so the stagger replayed each time — reading as
  an unwanted swoop-in on every Home→History switch, not a once-only flourish.
  The entrance animation was removed outright: no offset, no per-row delay,
  no fade. Scroll-reset on filter change still animates via `.snappy(0.25)`
  (`proxy.scrollTo`); that is a reflow, not an entrance.

### Inputs

- **TextField** (Send): bare `TextField("placeholder", text:)` with no
  `.textFieldStyle`. Placement provides the affordance: the Enter address
  sheet's field sits in an `.inputSurface` `RoundedRectangle(cornerRadius: 12)`.
- **TextField** (Settings): the server field. No `.textFieldStyle(.roundedBorder)`
  is left in the app; new settings inputs follow the input surface, not
  `.roundedBorder`.
- **Scan on Send to** *(2026-12-06, iOS; retired 2026-12-10)*: a glass block
  beside the address field opened the scanner (`ScanBlockButton`). It went
  with the sheet's scan step. The Send tab's own block is the camera now (The
  Send tab, below), and the Enter address sheet holds only the address field.
- **Amount entry**: never a raw TextField. Send's amount step owns this:
  `CurrencyAmountDisplay` with its fiat-primary toggle over the inline
  `NumberPadAmountInput` (both in `ios/felt/Views/Send/Components/`). Amount is
  a *moment*, not a form field.

### Sheets

Sheets are the dominant modal pattern. felt has no full-screen covers: Send
and Receive are tabs, the camera is the Send tab's own block, and History, the
vault and receipts are pushed on the Wallet tab.

**Sheet-navigation contract** (mirrored on Android by `AuthenticatedShell`):

- **One flow surface at a time.** Story progression replaces rather than
  stacks: Send moves through its steps in place on its own tab, and a handoff
  from outside it (a `bitcoin:` link, a move into the vault) goes to the Send
  tab through `NavigationManager.deliver`. Surfaces never stack.
- **Dismissal abandons to the wallet.** Swipe-down or X from any flow surface
  lands on the screen beneath (normally Home) — never on an earlier sheet.
  In-sheet chevrons/pills own internal step-back.
- **Dismissal locks only while money moves.** `interactiveDismissDisabled` +
  a hidden/disabled close button during the irreversible execution window
  (a payment being signed and handed to the network); every waiting or
  composing phase stays freely dismissible.
- **Interrupts defer until idle.** A `bitcoin:` link opened from outside is
  held in `NavigationManager` until the wallet is unlocked and ready, then
  handed to the Send tab. A link that is not a request for this network is
  dropped.

Presentation styles:

- **Default**: `.sheet(item:)` + `.presentationDetents([.large])` +
  `.presentationDragIndicator(.visible)`. Use for a flow that has its own
  internal navigation (the Send tab's Enter address sheet).
- **Adaptive**: `.presentationDetents([.medium, .large])`. Use for inspection-
  style sheets (Settings, Currency).
- **Content-fit**: compact sheets measure their body and drive
  `.presentationDetents([.height(measured)])` through `contentFitDetent` (the
  Settings sheets, `ActionConfirmationSheet`, the vault's disclaimer and
  shortfall sheets, the Signet faucet fallback).
- **Confirmation**: destructive actions (Delete wallet, Replace this wallet)
  confirm in the shared compact `ActionConfirmationSheet`, Cancel beside a
  `capsuleButton(destructive: true)` commit.
- **Sheet background (carve-out, 2026-06-29)**: full-screen `.large` flows
  share the flat canvas via `walletSheetSurface(fillsScreen: true)` so they
  read seamless with home. Compact bottom-sheet pickers and choosers retain the
  shared elevated compact-sheet surface in both themes.

### QR cells

*(2026-12-07, iOS and Android; the user's pick from prototyped styles: Cells, Bars, Bars
with the f, and the f drawn three ways.)* Every QR code is drawn in felt's
cells, not plain squares (`QRStyle` and `QRCode` in `QRCodeView.swift`;
`QrStyle` and `QrCode` in Android's `QRCodeView.kt`, the same values):

- **Cells:** each dark module a rounded cell 85% of the pitch, corners at
  28% of its side, black on the white card.
- **Finders:** the three corner squares keep their seven, five and three
  module proportions as rounded blocks: the ring's corners at 28% of its
  side, its hole's at 22%, the inner block's at 28%.
- **The f:** the app icon's f, set on the code's own grid in a cleared
  nine-by-nine square at the centre, its bars the cells' weight (85% of
  the pitch, corners at 28%): the stem, the hook with its tick, and the
  crossbar, as in the icon. It is drawn only on codes of 33 to 41 modules
  a side (versions 4 to 6, which covers every address and an address with
  an amount): smaller codes cannot spare the square, and from version 7 an
  alignment pattern sits where the f would go. Larger codes are cells
  without the f.
- **Error correction is Q** (about 15% recoverable), not M, to cover the f.
  H was tried and read worse: it packs the same address into more, smaller
  modules.
- **Checked against three decoders.** Apple Vision, ZXing and ZBar were run
  on shrunk, blurred, washed-out, tilted and grainy renders; this style reads
  as well as plain squares on blur, tilt and grain, and gives ground only at
  the extremes (about 100px across, nearly washed out). The vault grid's 62%
  cells, a 75% cell, and a logo pasted at level H all read clearly worse, so
  keep cells at 85% and the f on the grid. `QRStyleTests` (iOS) and
  `QRCodeViewTest` (Android, decoded with ZXing) pin the values and decode
  the drawn code; change the style only with that check.
- Never invert a payment code (white on black) and never tint it: many
  wallet scanners cannot read either.
- **The card:** the code sits on a `Color.white`
  `RoundedRectangle(cornerRadius: 20)` with 16pt padding (`PaymentCodeCard`).
  White is intentional and one of the explicit exceptions to "no `.white`" in
  the palette rules. Long-press opens Copy and Share.

### On chain receive status

*Added 2026-10-02; rebuilt 2026-11-29.* An on chain deposit takes minutes to
hours, so the Receive tab says, quietly and in place, what is happening.
Reviewers read the old "In mempool" Status value as a payment that had
arrived, so the tab now says "Pending" until the payment is in a block.

- **Waiting:** the address QR, then the whole address under it in groups of
  four; tapping either copies. No Status row and no waiting label. **Copy** and
  **Share** sit below (and **Get test bitcoin** on Signet).
- **Seen:** once a payment to the shown address is seen, its amount takes the
  QR's place, in the same square so the tab keeps its height, at the confirm
  amount size (`AmountLockup` `.amountConfirm` on iOS,
  `FeltTheme.type.amountConfirm` on Android), with the compact **Block
  confirmation card** under it. Where the card cannot fit the square (the
  largest text sizes), the amount keeps a plain stage line instead, in body
  text and secondary colour, with a small spinner hanging to its left so the
  word stays centred. The swap is a quick cross-fade, a plain fade under
  Reduce Motion.
- **Stage line:** "Pending", with the spinner, while the payment waits for its
  first block; "Received", without it, once it is in one.
- **Title:** "Receiving Bitcoin" from the first sighting until the payment is
  in a block, then "Bitcoin received".
- **Bottom button:** **Done** once the payment shows; it returns to the Wallet
  tab.
- Each change is announced once (VoiceOver announcement, TalkBack polite live
  region). One model, `OnchainDepositStatus` on both platforms, feeds the
  Receive tab and the receipt, so both say it with the same words.
- **Rows and receipt:** the row titles "Receiving Bitcoin" and shows "Pending"
  where its time sits; the receipt shows the same amount and stage.
- **Address** on the receipt shows the address in the standard 8…6 cut so it
  can be checked against the sender's screen; tapping copies the full address.
- **Reuse:** Receive shows the wallet's next unused address. Once a payment to
  it is seen, the tab hands out a fresh address the next time it is opened,
  and the new-address button in its toolbar gives a fresh one at any time.

### Block confirmation card

*Added 2026-12-06.* Wherever someone waits on the network, their payment is
shown beside the newest blocks, set straight on the page with no surface of
its own (*amended 2026-12-06: the soft filled card behind it was dropped, the
user's pick from a side-by-side; on a receipt it was a second grey layer on a
raised sheet, and the 24pt gaps already group it*). It replaced the vault's
three-stop timeline (`StepTracker`, removed) and the bare "Pending" line under a
pending receipt's amount. The user picked it from four directions prototyped
side by side (Chain, Chrome, Stack, Symbol), after a screenshot of a wallet that
shows the next block beside the last three.

*Amended 2026-12-06, the Tulip look (iOS):* in the **Tulip theme** the
blocks are drawn as tulips. The user picked Bloom from three directions
prototyped side by side in `dev/tulip` (Chrome, Bloom, Film), as part of a
rebrand exploration. *(Amended 2026-12-07: it is a theme, chosen in Settings,
Theme; Blocks, the glass described below, stays the default.)* The geometry,
timings, words and Reduce Motion behaviour below are unchanged; only the faces
and the grid's cells are new, and where the bullets below describe glass,
green and inverted-ink blocks, read the tulip stages here instead:

- **Settings rows say where a tap goes** *(2026-12-11)*. A row that opens a
  page ends in a chevron (Theme, Backup & Restore, Server). A row that opens
  a bottom sheet ends in three dots, upright (Currency, App Icon,
  Notifications, App Lock, Network). A switch row and Delete Wallet carry no
  mark. The sheets (`SettingsSheets.swift`) are built like felt's other
  content-fit sheets: a centred title, the drag indicator, a swipe down to
  close, no close or Done button: a switch saves when flipped and a
  choice applies when tapped, with the sheet left open so the change shows.
  Network is the exception: its sheet closes on the choice, because the
  choice is the whole of that setting.
  Why: the user wanted one rule for every row, taken from how Family's
  settings mark pages and sheets apart.
- **The Theme page** *(2026-12-07, the user's pick, Specimen, from three
  layouts prototyped side by side: Specimen, Pair, Gallery)*. Settings, Theme
  pushes it (`ThemeSettingsView`); the row's value is the theme's name. At the
  top, one live preview: a receipt's block card, 87,400 sat waiting beside the
  three newest blocks, which lands 700 ms after the page opens and again in
  each theme picked. Under it the themes as a plain list, each with its app
  icon drawn in code (`ThemeIconMark`), its name and one line, and a check on
  the one in use. Then Appearance (System, Light, Dark) as a segmented
  control. *(Amended 2026-12-12: Appearance is three side-by-side tonal swatch
  tiles — System split diagonally between light and dark, Light on white, Dark
  on black — each holding a 3×3 grid of felt's rounded cells with an inverted-ink
  center cell, ringed outside in primary ink when active and labelled underneath,
  echoing App Icon and the theme specimen cards.)* Picking a theme gives a
  selection haptic; the preview cross-fades to the new theme over
  `FeltMotion.crossFade` with a 2 pt blur while the two cards pass, so their
  different words never ghost (a plain fade under Reduce Motion).
- **The app icon is its own choice** *(2026-12-11, picked from three sets
  prototyped side by side: Inks, Pictures, Cells; Night later replaced with
  Goth because Night matched Default in dark mode; amended 2026-12-13 so Paper
  uses warm cotton stock and graphite ink instead of matching Default in light
  mode, and a dotted empty sixth slot completes the 3×2 grid)*. Settings, App
  Icon opens a 3×2 sheet drawn in code (`AppIconMark` and `AppIconTeaserMark`),
  the one in use ringed in ink: System (the Squared f, split diagonally between
  its light and dark faces in the picker to match Theme's System appearance
  tile, which iOS shows white in light and black in dark), Paper (warm graphite
  `#231F1A` on `#EFE9DC` cotton stock with `#2E2820` cells at 11%,
  `docs/brand/app-icon-paper.svg`),
  Goth (dark gray on black, `docs/brand/app-icon-goth.svg`), Tulip (the f in
  tulip pink on a grid of buds, `docs/brand/app-icon-tulip*.svg`), Halftone
  (the grid as dots that grow toward the f, `docs/brand/app-icon-halftone*.svg`),
  and a sixth empty slot ("Yours?") drawn as the website's 32-dot rounded
  square. Tapping the sixth slot opens a content-fit sheet inviting a pull
  request on GitHub (`https://github.com/swedishfrenchpress/felt`).
  Every icon with a dark version follows the iPhone's home screen, as iOS
  does; its tinted version is the dark one. The theme no longer changes the
  icon. Each alternate is listed in `ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES`
  in `ios/project.yml`, or iOS refuses to set it. iOS confirms a change with
  its own alert, which no app can hide; it is never asked for under UI tests.
  Why: separating Paper's palette from Default removes the light-mode duplicate
  just as Goth removed the dark-mode one, and the dotted slot balances the grid
  while echoing the website's coming-soon placeholders.
- The theme reaches every drawing through the environment (`feltTheme`), set
  at the root from `SettingsManager.theme`; `UITEST_THEME=tulip` draws a
  catalog page or a UI test in it.

- A waiting payment is a **bud** in `secondarySystemFill` that fills with the
  tulip's pink from the bottom as its time passes, with no amount written
  inside the bud (the Blocks glass face keeps its amount). Your bud fills to
  the top when its block comes, then **opens into a bloom** as it settles from
  1.1: the side petals turn out from 16 degrees on `FeltMotion.blockSettle`,
  one motion with the settle, never a second beat.
- A mined block is a **grey bloom** (`systemGray3`/`systemGray4`, a step
  lighter in dark so it holds against black).
- Your block is a **pink bloom**, with no mark on it, its stem and leaf a
  plant's green (`Tulip.leaf`), distinct from the confirmed-state green that
  still colours the "Yours" label.
- The vault is a **closed bud** in the inverted ink with a padlock in the
  background colour.
- The 79 secrets (guarding grid, the empty vault's padlock grid and the
  search) are **buds in rows** instead of rounded squares, at the same pitch;
  a blinking bud and the padlock lighting up blush pink.
- Bud, bloom and vault read apart by shape, not colour alone: an outlined
  bud, an open bloom, a solid bud with a lock. Your bloom and a mined one
  share a shape and differ by colour, pink petals and a green stem against
  grey.
- *Extended 2026-12-07 to the drawings main gained since:*
  - **Home's newest blocks** are the same buds and grey blooms. A found next
    bud fills to the top, then opens into a grey bloom over a still copy of
    itself, full, on `blockTurn`: the petals turn out with the turn, one
    motion. *(Amended 2026-12-13: placeholder slots with no block data —
    before the first answer from the server, while the server is unreachable,
    or trailing empty slots on a short chain — always draw as faint glass and
    grey blocks instead of blank tulips, because unlabeled flowers do not read
    as pending blocks.)*
  - **The check grid** (the sent screen, the vault's end) is buds; the check's
    cells open into small pink blooms (`Tulip.bloomCell`) as they light, in
    stroke order and growing 1.3 times as before, so the check reads by shape
    as well as colour. The search's found nine open the same way. The
    "Confirmed" title keeps the confirmed-state green.
  - **Send's empty state** is the same 116pt empty glass block in its 140pt
    frame, with the Send arrow drawn in bud cells (`Tulip.cell`) at 55% ink on
    10% cells. Nothing rises in it and nothing moves.
  - **The Scan block** keeps its square QR cells, since it must read as a QR;
    the colour that passes up through it is the bud's pink.
  - Left as they are: the Receive tab's QR (it has to scan), Espresso's mark
    (their brand, not ours) and the app icon.
- **The settled bloom stands alone** (*amended 2026-12-12*): the earlier Riso
  print of archive tulip footage behind the settled bloom (`RisoPrint.swift`)
  was retired from the iOS and Android apps; the apps do not bundle or play
  archive video. The website's Tulip theme still keeps its public-domain loop
  at `website/media/tulip-field.mp4` (`dev/tulip/make-website-loop.sh`, from
  the 1939 Prelinger home movie `Medicusc1939_5`).
- Rules this bends, on purpose: the semantic-only palette (tulip pink and the
  leaf green are brand colours, defined in `Tulip` in
  `BlockConfirmationCard.swift`), the One Green Rule (green on stems and
  leaves), and "no illustration" (every block is now a drawing).

- **Where:** the vault screen at every stage, every transaction's receipt
  (*amended 2026-12-06: not only a pending one; the card replaced the
  receipt's Status and Date rows and its 64pt green check*), and the Receive tab once a
  deposit is seen, in a compact form that shares the QR's square with the
  amount. Where even the compact card cannot fit that square (the largest text
  sizes), the face keeps the amount and the plain "Pending" line. The Send
  "Bitcoin sent" result screen keeps its own celebration and shows no card:
  its mark is the **check grid** (below).
- **Three scenes, one height.** The strip while a payment waits or has just
  landed. Once the payment's own block has left the strip (four newer
  blocks), the strip gives way to the **settled block**: the green block alone,
  72pt, with the date it landed as the number and "Settled in block 978,930."
  A payment with no block list yet counts as settled 40 minutes after its
  block's time. For the vault, once the bitcoin is protected (from its very
  first confirmation, with no 4-block wait on the strip), the card shows the
  closed padlock grid (`VaultReceiptGrid`, 176pt at full ink, calm once lit),
  and once the spend has left the strip after the bitcoin came back, the
  **check grid**, landed (below): the grid that held the padlock ends on a
  check. The scenes cross-fade with a slight settle on `FeltMotion.blockScene`;
  the next scene comes in once the leaving one has gone. The user chose each
  from side-by-side prototypes (2026-12-06; updated 2026-12-13 to show the
  closed `VaultReceiptGrid` immediately on Protected).
- **The strip:** four blocks. While the payment waits, the first is the payment
  itself, set 10pt further apart, labelled "Yours" ("Into vault", "Out of
  vault", "Opening" in the vault) and then the three newest blocks, newest
  first. Above each mined block its height (secondary, tabular, comma grouping
  like amounts); below it "4 min ago". The waiting block has no caption under
  it: its time is the card's number. Once the payment is in a block, that
  block takes its place in the chain and newer blocks come in ahead of it. No
  fee rate, ever.
- **Your amount on your block.** A waiting block of your own, receiving or
  moving into or out of the vault, carries its amount near its top, behind the
  liquid, in `caption2` semibold: in full up to 99,999, then "250k", "1.25M",
  "10M" (`BlockConfirmation.compactAmount`); the exact amount is the large one
  above the card. A sent payment's block stays plain: that bitcoin is leaving.
  Nothing is green until it lands.
- **Guarding grid.** The vault's 79 secrets as a nine by nine grid of 7pt
  rounded squares at 12pt pitch, the last row of seven centred. A padlock
  (shackle on rows 1 to 3, body on 4 to 7, a two-cell keyhole) is drawn by its
  own cells one tone brighter: 50% ink against the grid's 26%. Still between
  blocks. When a block arrives the cells blink as they did while searching
  (0.72 s, ten at a time), then the padlock lights once, top to bottom, and
  fades back over 1.1 s. The number is the blocks since the vault's block:
  "5 blocks". Reduce Motion: no blink and no lock-in; the grid and its padlock
  stand still.
- **The payment's block:** glass (`secondarySystemFill`) with liquid that rises
  from the bottom as its time passes: empty when sent, full when it is due
  (`usualWait`: the queue ahead of it in the mempool, ten minutes a block).
  Under it "in 6 min", then "due now" while no block has come, and "16 min
  late" in the caution colour only once the block it was due in has come
  without it (with no blocks known, once a minute past due). A
  payment whose timing no one knows (a received one: its fee is the sender's)
  fills only to 85% and says "waiting", so nothing claims it is late.
- **In a block:** a green block (`Color.green`) with a white check, the label
  "Yours" in green. Green here is the confirmed-payment green of the receipt's
  check, for sent and received alike.
- **The vault:** the block that took the bitcoin in is the inverted-ink block
  with a `lock.fill`, labelled "Vault", while the bitcoin is in it. While the
  phone searches, the leading block shows the vault's 79 secrets as dots, ten
  flickering at random; once found, nine stay lit in green for a moment before
  the spend waits like any payment. After the bitcoin has left, the vault's
  block is an ordinary block.
- **Words, the Split layout** *(2026-12-06, picked from four)*: 24pt under the
  blocks (felt's section spacing), the stage on the left (`title3`, semibold)
  and its one number on the right (`body`, medium, tabular, secondary; the
  caution colour when late), then a line under both (`subheadline`,
  secondary) with room kept for two lines, 4pt below the stage. At the
  largest sizes the number drops under the stage. Stages: Waiting for a
  block, Pending, Confirmed, Received, Moving in, Protected, Searching,
  Sending (the vault's spend found and being handed to the network, with no
  time promised until the server has it), Moving out, Back in your wallet. Numbers: "in 6 min", "16 min late",
  "Block 978,930", "5 blocks", "3.2 million", or the settled date. The time is
  said once, so it is not also under the waiting block (a value appears
  once per screen, §7).
- **Faces** are system greys (`systemGray3`–`systemGray6`, chosen per
  appearance), the state green and the inverted ink, with a faint lit top edge
  and a soft drop shadow (*toned down 2026-12-06: shadow 7% in light, 30% in
  dark, 6pt blur, 3pt drop; closer tones; the edge at 55% and 22%. It had read
  as trying to be realistic.*) This is a drawing, not a surface: it is the one place a
  gradient is allowed, and only of these colours.
- **Data:** the newest blocks come from the server's `GET /blocks`, asked after
  each sync on the engine's server turn (`WalletEngine.recentBlocks`), and
  published as `WalletManager.recentBlocks`. A failure keeps the last ones
  known. A payment's own block height comes from BDK's chain position
  (`WalletTransaction.confirmedHeight`), so its block shows even before the
  server lists it.
- **Accessibility:** one element whose label reads the title, the detail and
  each block. A new title is announced; "16 min late" becoming "17 min late" is
  not. The words are worked out in `BlockConfirmation` (tested in
  `BlockConfirmationTests`) and drawn by `BlockConfirmationCard`.
- **The same blocks elsewhere** *(2026-12-06, a consistency pass the user
  asked for)*: the search's 79 secrets are the guarding grid's rounded
  squares, the short last row centred, the nine found lit green; the "Bitcoin
  sent" screen showed the waiting glass block, a fifth full, where the 64pt
  green check stood (*amended 2026-12-06: it now shows the check grid,
  below*); and the vault's row on the Wallet tab
  used to show the vault's own block in small *(amended 2026-12-13: unified
  with activity rows in `LedgerRowIcon` — Quiet Cells in Blocks, Quiet Buds in
  Tulip, with inverted ink kept strictly for a live protected vault)*. The empty vault screen's mark is the padlock grid, open
  (`PadlockGrid`): the same 79 cells that close into the guarding grid once
  bitcoin is protected, the user's pick from four directions; it replaced the
  chrome padlock there. Left alone on purpose: History rows' direction
  arrows, and the green checks on restore and in Settings, which are not
  payments.
  *(Amended 2026-12-06: Home's empty state shows the newest blocks, not the
  crystal ball; the user's pick from three directions. Later the same day the
  chrome artwork was retired everywhere: History's empty states show their
  system glyph. See The No-Chrome Rule, §7.)*
- **The check grid** *(2026-12-06, the user's pick, "Check", from three
  directions built on the vault's grid, after rounds of Tide and Lands)*: the
  vault's 79 secrets as a payment's mark, on the "Bitcoin sent" screen and as
  the vault's last scene once its bitcoin is back and settled (`CheckGrid`).
  108pt, the guarding grid's size and tones: 26% ink, the rows under its level
  50%. The sent screen's grid is the amount's picture: grid, amount, "Bitcoin
  sent", "to bc1q…", "Waiting for a block, in 6 min" (late in the caution
  colour), and the fee and total on one line by Done (stacked when they do not
  fit). Its level starts at a fifth and climbs to full when the payment is
  due (`BlockConfirmation.fill`, against `usualWait`), looked at every 15
  seconds; the screen stays live, and when the wallet sees the payment in a
  block the title and the line under it fade through to "Confirmed" (green)
  and "In block 978,930", the due line goes, with a success haptic and an
  announcement. *(2026-12-10, iOS: on the sent screen the check is drawn in
  ink at once, `CheckGrid(marked:)`: 95% ink, cell by cell in the order a
  check is drawn, starting 0.3 s in while the cells settle. A sent payment
  with no mark read as nothing having happened. Found, the ink turns to the
  found colour as before, so colour still means confirmed. The user picked
  this from three looks shown side by side. The vault's last scene is
  unchanged.)*
  - **Still while it waits.** Nothing flickers: flicker is the search, the
    phone at work, and a payment waiting for a block is between blocks.
  - **In, cell by cell,** as the guarding grid comes in (0.26 s a cell over
    0.5 s of hashed offsets), with the words on the screen's own beats.
  - **Found:** the level tops up in 0.3 s on the strong ease-out
    (`blockTopUp`'s curve); 150 ms in, as a found block turns, the check lights
    in the order it is drawn, down the short leg and up the long one, 40 ms
    apart (the padlock's `rowStagger`), each cell going from ink to green and
    growing 1.3 times over 240 ms (`blockTurn`), as the search's found nine
    do. The other cells settle back to 26%. All lit in under a second.
    Mounted already landed (the vault), it lights the check once its cells are
    in.
  - **Reduce Motion:** no entrance and no climb; the check fades in over
    200 ms.
  Why: the grid has become felt's recurring motif, and the user asked the sent
  screen to lean into it; the check is drawn in its own cells the way the
  padlock is. A sent payment's receipt keeps the glass block in the strip: the
  check grid is the sent moment's mark and the vault's ending, not a second
  drawing for every waiting payment.
- **The leading block is the user's payment only when there is one.**
  Otherwise it is the upcoming block: glass, labelled with the next height,
  its liquid rising with the minutes since the newest block. Never a "Yours"
  block with nothing in it.
  Why: "Yours" promises a payment that does not exist; the upcoming block is
  something real that is happening now.
- **The upcoming block never says "late".** Under it, "in ~N min" for the
  first ten minutes after the newest block, then "soon" until a block is
  found. Its liquid stops at 85%. On Regtest it stays empty and says "next".
  A test pins it: for every minute count, the label is "soon" or starts with
  "in ~", never contains "late", and the fill is at most 0.85; Regtest gives
  "next". It lands in `BlockConfirmationTests` (and Android's) with the
  upcoming block itself.
  Why: blocks have no schedule; ten minutes is an average, so "late" or a full
  block would claim a promise the network never made.
- **Android:** the same, in Compose (ported 2026-12-07). See the parity checklist.

### Payment notifications

*Changed 2026-12-11, iOS.* The Live Activity that counted six blocks on the
Lock Screen and in the Dynamic Island is retired: it was more than a payment
needs. In its place, one system notification per payment (PRODUCT.md, Payment
notifications), posted by the app (`PaymentNotifier`, words in
`PaymentNotificationText`, tested in `PaymentNotificationTextTests`). It says
the payment is on its way, then is replaced by the same notification saying
it is in a block. Vault moves have their own words.

- **Android:** the same (ported 2026-12-11), in `Core/Notifications`
  (`PaymentNotifier`, `PaymentNotificationText`, tested in
  `PaymentNotifierTest` and `PaymentWatchTest`). Posted on a "Payments"
  channel at high importance, so it drops in from the top. Its background
  time is WorkManager's (`PaymentWatch`, `PaymentWatchWorker`): leaving felt
  with a payment waiting asks for a look five minutes later, needing a
  network; each look syncs the wallet, and asks for the next only while a
  payment still waits. Permission is asked as the person taps Send, and at a
  vault move's finish.

### Vault search screen

*Added 2026-12-07 as a pushed screen (Lanes); changed 2026-12-10 to the Grown
card, the user's pick from the second round of search prototypes, because it
keeps the person on the vault and says only what helps: how much work, how
fast, and how much to expect.* When **Move back to wallet** is tapped, the
search for the vault's spend stays on the vault screen. The vault's card grows
to fill it (`VaultSearchView`): its 79 secrets start at the size and place of
the card's own grid and grow to 264 pt at the top on the strong ease-out
(`FeltMotion.timelineArrival`), while the amount, the card and the rest of the
vault fade and lift 18 pt (`FeltMotion.labelOut`). The title stays "Quantum
vault". It opens on the search itself (a new `VaultSearchBoard.id`), so even a
search over in a few milliseconds shows. The tap itself is answered at once:
deciding the fee may wait on the server, and until the search starts the
button's label gives way to the CTA spinner (`LoadingButtonLabel` on iOS,
`PrimaryButton(loading)` on Android), so the button never sits unchanged
after a tap.

- Under the grid, centred: the tries so far in the `title` role, then this
  iPhone's speed as the search measures it ("About 38 million tries a
  second", rounded to the million and changed at most once a second;
  "Measuring the speed" until it is known), then the average from VaultKit,
  never written into the words: "About 3.7 billion on average. Keep felt open,
  or pause anytime.", which says "Resumed from … tries" after a pause and
  "Taking longer than usual, every try has the same odds. Safe to pause." once
  a search passes the average. The longest line is laid out from the start, so
  nothing moves when it changes. Nothing counts down.
- The average is that of the lock felt makes, Espresso's earlier lock with
  pins at Level 80: 2^31.79 tries. Espresso's newer lock needs about twenty
  times fewer at Level 80; felt stays on the lock with pins (VAULT.md,
  "Espresso's newer lock").
- **What's happening** sits in the bar above Pause while the
  search runs, in from 0.2 s after the card starts growing. It is the same
  setting as the vault screen's Details for nerds switch. On, the 256-square
  ledger and the live cores (`VaultTwoTierBoard`) show under the words with
  the line that says what a square is, followed by a plain-word "What's
  happening" explainer (`VaultExplainer.searchFacts`) covering the search, the
  256-square ledger, the live core strips and pausing. They mount without
  animating layout, so turning the switch animates only transforms and
  opacity: the grid shrinks to 60% and the words rise with it
  (`FeltMotion.nerdRaise`, a spring), then the boards and explanation fade up
  8 pt. Off, they fade first (`FeltMotion.nerdOut`, 150 ms strong ease-out),
  the grid settles back 100 ms later, and the scroll room is released once
  the fade finishes. Reversing a close mid-fade retargets immediately with no
  lead-in delay. The counts run on while hidden, so the boards appear already
  filled in.
- Found: shown only once the card has grown. The nine light one after
  another in `theme.found`, `FeltMotion.blockCascade` apart, each growing
  over 0.25 s on the strong ease-out; with the boards shown, the square that
  held the spend lights the same way. The words become "Found it" and "… tries
  in …", crossing with a 2 pt blur; one success haptic; and after 1.8 s the
  card gives the screen back (`FeltMotion.searchGiveBack`, quicker than it
  grew), the vault fading back in a beat behind it, already at Sending.
  Reduce Motion: no growing or rising, only fades; the nine and the square
  light at once.
- The search is never slowed or padded.
- Cancelled, paused or failed before a spend is found, the card gives the
  screen back at once.

### Rail accordions

*Added 2026-12-09, iOS: the move's timeline became the default style for felt's
explainer accordions (`RailAccordion`).*

- **The shape:** a soft filled card whose title row opens and folds it, and
  under it a rail of steps drawn whole from the start: a faint cell for a step
  to come, four small cells lighting in turn for the one under way, a solid
  cell once done (the found colour for the step that confirms the thing, red
  for one that did not pass), and a stretch of rail filling down to the next.
- **When open:** while the thing is under way the card is open and fills in;
  once settled it folds to its title, one line, and a trailing chevron
  (pointing down while folded and turning up when open, or swapping without
  rotation under Reduce Motion), and a tap opens it again,
  with what else there is to read under the rail (the checks in plain words,
  Statistics for nerds, the explorer link in plain text).
- **Times, stacked:** a step's duration on the right of its title, and under
  it, small and in the lightest grey, when it happened by the clock, to the
  second: when it landed, or "since" when a running one began. The first
  stamp carries the date when it was not today ("6 Dec at 17:22:00"). A step
  to come, or one not seen happening, has neither. The user picked this
  (Stacked) over a column of times left of the rail (Gutter) and offsets from
  one start time (Offsets), in a prototype since removed.
- **No icons in circles:** a list of checks under the rail is small cells
  and plain words (`RailCheckList`).
- **The brand behind it** is the caller's: Espresso's sunburst and cream.

### Details for nerds

*Added 2026-12-09: the user picked the Nerd switch from three directions
prototyped side by side (Folded cards, Nerd switch, Titles).*

The quantum vault screen keeps only what is needed to use the vault. Its
longer explainers sit behind one switch, the website's Nerd mode on the phone
(`NerdDetails`).

- **What hides behind it:** What to know, What is happening, Signature
  footprint, and See for yourself, in every stage. The blocks, Espresso's check
  and the receipt rows always stay on screen.
- **The switch:** a pill with the vault's nine cells, "Details for nerds" and
  a small square switch. Turned on, the nine scramble and settle in the found
  colour and the knob slides across; the sections rise in under it
  (`FeltMotion.disclosure`) and leave with a quick fade.
- **One setting:** it starts off and is kept across launches.

### The Send tab

*(2026-12-10, iOS. The user picked each part from directions prototyped side
by side in `dev/prototypes/send-address-first`: Window for the landing, Mark
for the recipient, Speeds with no total for the review, Flush for the
amount.)* The address comes first, and the whole payment is one page
(`SendView`, with its steps and their rules in `SendFlow`, walked by
`SendFlowTests`).

- **The window** (`SendWindow`). The block card's glass at 264 pt, centred
  10 pt under the bar: a `secondarySystemFill` frame over the page's own
  colour, so the block is solid, with corners at 22%, a 1 pt edge at 8% ink
  and a face inset 12.5%. The face is the live camera. Under it one line of
  `body` in secondary, and at the foot of the page Paste and Enter address,
  two quiet capsules side by side, where Receive has Copy and Share. At the
  accessibility text sizes they stand one over the other, and the room for
  the words under the block follows what the words take, so neither the
  hint nor a read address runs over the buttons. Where
  there is no camera to show (access off, the Simulator, a UI test) the face
  is a drawn code of 21 by 21 cells, its three corners at 50% ink and the
  rest at 12%. It stands still. A refusal takes the line's place in the
  caution colour for two to five seconds, by its length, and says what was
  given where felt can tell: a Lightning invoice, or which network an address
  is for. The camera runs only while the tab is
  waiting for an address with nothing over it: it is off under the Enter
  address sheet, and stays off while a typed address is on its way from the
  sheet as it closes.
- **The read.** A read address turns the face into that address's own QR in
  the padlock grid's cells. The cells search for a moment, as the vault's
  secrets do, and settle one by one inside half a second; the corners come
  in together. The whole address appears under the block in `monoBody`, in
  groups of four, lit group by group on the Copy reading's clock (§6,
  animation 10). It is held half a second, then the page turns.
- **The mark** (`RecipientMark`, the same block's last face). The block at
  the height of the address's lines, 44 pt at the default text size: nine
  cells by nine, three corners at 90% ink and the cells between set by the
  address at 55%, so one address always wears one mark. It is a mark, not a
  code, and cannot be scanned. It sits on the page's 24 pt margin, 8 pt under
  the bar, with the whole address 12 pt beside it. The row is not a
  button: it is where the address is checked, and Back is the one way back.
  VoiceOver reads it as one thing, "Recipient" and the address. A vault's address reads
  "Quantum vault" in the address's place. At the largest text sizes, where
  the room beside the mark no longer holds two of the address's groups on a
  line, the address goes under the mark instead, on the mark's margin and
  with the page's width, and the mark stops growing at 72 pt
  (`RecipientPlace.stacked`). Beside the mark it ran one group to a line down
  the whole first screen, and the amount was a scroll away.
- **The amount.** 14 pt under the mark's row, flush left on its margin (The
  Lockup Rule, amended 2026-12-10). A note about the amount takes the
  conversion's place.
- **Max** (`MaxCapsule`). A capsule 32 pt tall under the amount, on the same
  margin (The Max Capsule Exception). A balance too long for the line at a
  large text size is set smaller beside the word; it is never cut short.
- **The speeds** (`FeeSpeedTiles`). On the review the keypad gives way to
  three tiles in a row. Each has the speed's name in `body` semibold, how
  long it takes in `footnote` secondary, and its fee as an amount in
  `subheadline`, tabular. The choice is a quiet fill
  (`Color.primary.opacity(0.11)`, corners 24) that slides to the tile chosen.
  A speed the balance cannot cover is dimmed and cannot be chosen. Each
  tile is a button to VoiceOver, with its name, time and fee as its label. At
  accessibility text sizes the tiles stack as rows, the fee at the row's
  trailing edge: a long fee is set smaller and keeps to one line, and the
  words beside it wrap whole. There is no total line and no fee row to open.
- **The button.** One place at the foot of the page holds Continue, then
  "Send" with the amount, then Done, each fading through to the next where it
  stands. All are the quiet tonal capsule. Send listens 0.35 s after it takes
  Continue's place, so a double tap on Continue cannot pay.
- **The result** (`SendStatusBlock`). Where the speeds stood: the vault's
  searching cells with "Sending", then the check grid with its check in
  white, "Bitcoin sent" and when its block is due, then the check in colour
  and "Confirmed" with its block. A
  failure shows "Payment failed" and its reason with Try Again. A payment
  that could not be confirmed shows "Payment not confirmed" with View in
  History. Sent, one line above Done gives the network fee and the total.

The views this replaced are gone: the Send to sheet's review and status faces
(`PaymentStatusView`, `PayFlowScaffold`, `ConfirmCautionFace`, `SpinnerRing`),
the scan block beside the address field (`ScanBlockButton`) and the available
line (`SpendableBalanceRow`). Older notes in this file that name them describe
how things were.

Why: an on chain payment starts from an address. And a page that turns once,
with Back, took the place of a page that was covered by a sheet as soon as it
showed.

### Empty states

- **An empty state whose picture shows live data takes no title and no
  description.** The picture is the whole empty state; VoiceOver reads it as
  one element that says what it shows ("Next block 927,420, in about 7
  minutes. Block 927,419, just now…"). An empty state whose picture shows no
  data (a system glyph, or the vault's open padlock grid) keeps its title and
  description.
  Why: the zero balance and the empty upcoming block already say nothing has
  happened yet; words would restate what is on screen.
- **Home's empty state is the newest blocks:** the upcoming block and the
  three newest, as the block card draws them, and nothing else. Before the
  first sync answers, the four shapes stand faint with no words and fill in
  where they stand; placeholder slots always draw as blocks even in the Tulip
  theme so empty slots never read as blank flowers, and screen readers say
  "Newest blocks, loading." while fetching or "Newest blocks unavailable."
  when the server cannot be reached. No entrance: Home opens many times a day. When the next
  block is found its words change at once ("just now"), it tops up
  (`FeltMotion.blockTopUp`), and 150 ms in the mined block fades in over a
  still copy of the full glass (`blockTurn`), so the cross-fade never dips to
  the page. After `blockFoundHold` the chain moves right on `blockSlide`
  from the right end: the oldest leaves on `reflow`, then each newer block
  `blockCascade` later, the found block last, so every block moves into room
  already made; a new next block comes in from the left once the found block
  is mostly out of its place. Words travel with their blocks and swap without
  a cross-fade. Under Reduce
  Motion the whole strip cross-fades. Its words stop growing at xxxLarge and
  shrink to 70% before they are cut. Worked out in `NewestBlocks`, drawn by
  `NewestBlocksStrip`, tested in `BlockConfirmationTests`; the catalog's
  `empty-wallet` pages (`-loading`, `-live`, `-burst`, `-regtest`) show each
  case. Prototype: `dev/prototypes/home-empty-state` (Blocks).
- **Send's empty state is an empty glass block** *(2026-12-06, iOS;
  2026-12-10: it stands in for the window)*. With nothing spendable (a zero
  balance once the wallet's history has been read, and no payment started),
  the window, its line and its two buttons give way to `SendEmptyState`: the
  block card's glass (`SendWindow`'s geometry) at 116 pt in the empty vault's 140 pt frame,
  the Send arrow in the padlock grid's cells on its face at 55% ink with the
  rest at 10%, and no liquid, since nothing is in it. Under it "No Bitcoin to
  Send" and "Bitcoin you receive will be ready to send from here.", and
  no button: with nothing to send, no address is asked for. When bitcoin
  arrives, or an address is handed in by a link, the page cross-fades in
  (`FeltMotion.crossFade`).
  Nothing moves, on arrival or after: the Send tab opens as
  often as Home. The user picked Still from three readings of the block
  (Still, Lit line, Hollow) in `dev/prototypes/send-empty-state`.
  Why: at zero the keypad offers nothing to do, and a button that only opens
  the keypad onto a zero adds a step that leads nowhere.
- **Android:** the same empty block in Compose (ported 2026-12-07), standing in
  for the window since the address-first Send came to Android on 2026-12-10.
- **Too little to move in** *(2026-12-09, iOS)*. The empty vault always
  offers Move bitcoin in. When the wallet holds less than the vault's
  minimum plus about the fee of the payment that moves it in, the button
  opens `VaultShortfallSheet`: "Not Enough to Move In", one line with the
  minimum and why ("₿10,000 is the least you can move in. With less, moving
  back would eat too much of it."), then plain rows for In your wallet, Fee
  to move in (as "about", while the fee rates are known) and Still needed,
  and Receive bitcoin in the inverted ink. No picture: the open padlock grid
  is already behind the sheet. The fee to move in is the normal rate on a
  153 vB payment (one input of the wallet's, the vault's output and change),
  so "Move bitcoin in" leads to Send only when Send can pay it. The user
  picked Ask on tap over a line on the screen (Named gap) and a filling grid
  in `dev/prototypes/vault-move-in-minimum`.
  Why: a funded wallet below the minimum used to see only Receive bitcoin,
  with no reason given, and read it as a deposit the app had missed.
  Android followed on 2026-12-11 (`VaultShortfallSheet.kt`).
- **Experimental vault disclaimer** *(2026-12-12, iOS & Android)*. Before a
  wallet's first mainnet move into the vault, tapping Move bitcoin in (when the
  wallet holds enough) opens `VaultDisclaimerSheet`: "Experimental Vault", the
  unaudited research-code notice, and a single full-width `Hold to accept`
  capsule with no Cancel button and no picture (the open padlock grid is
  already behind the sheet, matching `VaultShortfallSheet`). Holding drives a
  radial Spark Field animation from the thumb's touch point over 1.2s: sparse
  rounded felt cells spark along radial rays ahead of an expanding solid
  inverted-ink core with inverted label masking and accelerating haptic ticks,
  releasing cleanly back to full scale over 180ms on completion. Under Reduce
  Motion the sweep collapses to a quiet inverted-ink opacity fill. Releasing
  early snaps back quickly (strong ease-out, 0.2s) and swaps the label in place
  to `Keep holding` for 1.2s with zero layout shift. Completing the hold
  persists acceptance under the `wallet.` prefix (reset on Delete Wallet),
  dismisses the sheet, and proceeds straight into Send. Mainnet only; Signet
  and Regtest skip it. VoiceOver and TalkBack activate directly on double-tap.

### Espresso's check

*Added 2026-12-06, iOS.* What Espresso Systems' public list of vault spends
says about a vault, as a section that opens: a second opinion that does not
come from this app. The user picked its look ("Current", a slowly turning glow
of Espresso's sunburst) from five prototyped side by side, over four calmer
refinements, after a review that argued against the endless turn.

- **Drawn as a rail** (see Rail accordions, *amended 2026-12-09*): In a
  Bitcoin block, On Espresso's list (with Look again while it is not there
  yet), Spend checked (seven cells lighting as the checks land). Open while
  under way, folded to "Checked by Espresso, Passed all 7 checks" once
  checked. Stamped with the spend's block time and when their list had it.
- **Where:** on the vault screen from the moment the bitcoin moves back out
  (Moving out, Back in your wallet), right under the block card and in place
  of the "See for yourself" link (*amended 2026-12-09: it sat under "What is
  happening", where it had to be scrolled for at the moment it mattered; it
  now arrives under the card, its room opening as it fades up*),
  and on the receipts of both of the vault's payments: the spend out from the
  moment it is sent, the payment in only once Espresso has checked the vault.
  Never while the bitcoin is moving in or protected: a vault's lock is written
  out on the chain only when it is spent, so before that no one can check it.
  The protected stage says so in "What is happening" ("Hidden until you move
  it back"). Bitcoin's main network only.
- **States, said in the line under the title:** "Once its block comes" (the
  spend is not in a block; Espresso checks only mined spends), "Looking at
  Espresso's list", "Not on their list yet" (with Look again; their list is
  rebuilt about once a block), "Not on Espresso's list" (the list has read past
  the spend's block without it), "Couldn't reach Espresso's list", "Passed all
  7 checks", and, in red with no glow, "N of 7 checks did not pass". Waiting
  states list what Espresso will check as empty circles.
- **Open:** a plain sentence of what Espresso did, the checks in plain words
  with green checks (or red crosses), Strength, Spend, Mined by, Vault made and
  when their list was updated, then **Statistics for nerds**: everything the
  list holds about the spend, the lock, the payment in, each check by its own
  name, and the list itself, codes in the mono face and selectable, with "Copy
  Espresso's entries as JSON". It ends with where it came from and an
  underlined "Open it in Espresso's explorer", which is the only thing that
  tells anyone which transaction was looked up.
- **The glow:** Espresso's sunburst (`EspressoMark`, drawn from the mark in
  their wordmark) sits behind the section's top right, 250 pt, partly cropped:
  a blurred copy (26 pt) in Espresso's tan under a sharp copy in their brown at
  16%. While waiting for Espresso's check it glows subtly in their colours (the
  blurred copy at 45% inside a 50% container) on the neutral surface; once
  checked, closed it shows at 45% (with the blur at 70%), and opening blooms it
  to full (opacity over 0.25 s on a strong ease-out; scale from 0.9 and a 10° turn over
  0.7 s on a strong ease-out) and tints the section Espresso's cream. It turns
  once every 140 s while on screen, drawn 20 times a second
  (`FeltMotion.espressoGlowFrameInterval`): a frame moves its edge about a
  quarter of a point, so the blurred mark is not redrawn at the display's
  full rate for a change nobody can see. Reduce Motion: no turn, no scale or
  turn on opening, only the fade.
- **The Espresso Exception** to the Semantic-Only Rule: Espresso's own brown
  (#b67237, #e0a06b in dark), tan and cream (`EspressoPalette`), used only
  behind their own mark in this section. Nothing else in the app uses them.
- **Data:** `EspressoChecks` downloads <https://quantum.espressosys.com/index.json>
  (about 1 MB, the whole list, so nothing says which vault is ours) only while
  a vault's spend is in a block and not yet found in it, and only while its
  vault screen or receipt is open: at most once a minute, with the list's
  version tag so an unchanged list is not downloaded again (the last copy is
  kept in memory and compared with any spend mined since); Look again reads it
  at once, and so does a spend never yet compared with the list. Only a spend
  Espresso lists at its block counts, never one in their list of unmined
  spends. Once found, the result is kept under the wallet's own prefix and
  never downloaded again; deleting the wallet deletes it. Vaults used before
  this record existed are registered once per run from the wallet's own
  payments. A listing whose checks felt cannot read says "Couldn't read
  Espresso's checks", with no glow: never passed on nothing.
- **Android:** the same, in Compose (ported 2026-12-07), and drawn as the
  same rail under the block card since 2026-12-11 (`EspressoCheckSection.kt`
  on `RailAccordion.kt`).

### SHRINCS key figure

*Added 2026-12-16, iOS, on SHRINCSnet only (exploratory). Picked from
Slots, Bytes and Figure, then refined, in a prototype of Checked by
SHRINCSnet. On Android since 2026-12-18 (`ShrincsKeyFigure.kt`, inside
`ShrincsnetCheckSection.kt` on `RailAccordion.kt`).*

- **What it is:** a SHRINCS key drawn as its two trees, inside Checked by
  SHRINCSnet once it is read and opened, on a payment out only. On the left
  the stateful tree (unbalanced, left-leaning, 64 levels: compact signature n
  is the right-hand leaf n levels down, the 65th the left-hand leaf at the
  bottom); on the right the stateless hypertree (5 layers, each drawn as a
  root and two leaves, over the 10 FORS trees). Labels under it, "Stateful
  tree" and "Stateless hypertree", and one sentence saying which leaf or path
  and the signature's size.
- **Accurate:** the path lit is the one the signature took: the leaf and the
  spine up to the stateful root for a compact signature, the leaves above it
  shown as used; for a stateless one, the FORS trees and one leaf and root of
  each layer, zigzagging up. From the sixth compact signature on, the spine's
  middle is skipped and labelled ("26 more levels") rather than squeezed.
- **One system:** one grid (18 points a level), one node (felt's rounded
  square, 8 points), one line weight (1.25), lines that stop short of the
  nodes they join, and one shape for values that form one value: a capsule
  (the FORS trees). Hollow is a leaf not used or not known to be; grey a node
  inside a tree or a leaf used before; SHRINCSnet's cyan the path. The key
  itself is not drawn: its two roots head their trees.
- **Motion:** the path draws from the leaf up to the root, as a verifier
  walks it, and its nodes light as it reaches them, each from 0.9 scale
  (`FeltMotion.shrincsKeyDraw`, 0.7 s on a strong ease-in-out, after 0.2 s,
  since the path travels and the root should light as it arrives). It draws
  each time the card is opened by hand; a reading that lands while watched
  settles and folds as Espresso's does, without showing it. Reduce Motion:
  drawn at rest.
- **Not on a payment in:** receiving signs nothing, so a lit path always
  means "this is what your signature did". The facts say what the next
  payment will sign with instead.

### Move complete

*Added 2026-12-09, iOS: a plain ending for a vault move, picked from Finish,
Settled card, and In place in `dev/prototypes/vault-move-ending`. Changed
2026-12-11: "Moving in" and "Moving out" until the block lands, and no pause
before a move in's finish. Changed 2026-12-13: no pause before a move out's
finish either, and the search overlay waits out `.sending` before dismissing
straight into the finish.*

- **When:** as soon as nothing is left for the person to do, not when the
  bitcoin has fully landed. A move out: once its spend is sent and the
  search's screen has gone (its block can take a while). The search's found
  cells already hold inside `VaultSearchView` (and stay up if broadcast is
  still in flight), so dismissing it lands straight on the finish with no
  brief flash of the in-progress block card. A move in: once the payment in is
  on its way; its moment, Bitcoin sent, has already played on Send, so Done
  there lands straight on the finish. A screen opened on a finished move shows
  it at once.
- **What it says** (`VaultMoveFinish`): the vault's padlock in its cells
  (`VaultReceiptGrid`), open for a move out and shut for a move in, dim until
  the bitcoin has landed; the title; the amount and where it is ("32,865
  sat on its way to your Bitcoin wallet", "back in your wallet", "on its way
  into the vault", "locked in the vault"); and one line that starts "Nothing
  left for you to do." and says what is still happening. Under it, Espresso's
  check card when checking.
- **The title says complete only once it is.** A move is not complete until
  it is in a block, so while it waits the title says which way it is going:
  "Moving in" or "Moving out", the words the vault row and history already
  use. Once its block lands with the screen open, the title crossfades to
  "Move complete" with the lines under it.
- **One button, Back to Home.** It leaves the vault. A finished move resets
  on its own when its screen is left, so there is no Done and the vault never
  sits on an old move. A move in watched on screen keeps its finish once it
  locks, until the screen is left; opened again, the vault shows itself.
- **Told by notification:** a move is a payment like any other, with its own
  words: "Moving into your vault", then "Locked in your vault"; "Moving out
  of your vault", then "Back in your wallet" (Payment
  notifications). With balances hidden, the notification names no amount.
- **Android:** the same finish (`VaultFinish` in `VaultMoveFinish.kt`), and
  the same payment notifications.

### Vault moves

*Added 2026-12-08, picked from prototypes (Named, then Padlock, then Linked
padlock).* Bitcoin moved into the vault and moved back out is the wallet's own,
so neither payment is "received" or "sent": it is money moving between your
own places.

- **Rows.** Titled **Moved into vault** and **Moved out of vault** (**Moving
  into vault** and **Moving out of vault** while a block is awaited), one source
  for the row, the receipt and History's search:
  `WalletTransaction.displayTitle(vaultMove:)`. The mark is a padlock in the
  unified row container (`LedgerRowIcon`, wrapped by `VaultMoveIcon`): `lock`
  for a move in and `lock.open` for a move out, always on the quiet
  `secondarySystemFill` surface *(amended 2026-12-13: historical move-in rows
  no longer wear the bright inverted-ink vault block, keeping inverted ink
  exclusively for the live protected vault row above)*. The amount carries no
  sign and is never green; pending is the muted amount, as on any row.
- **No arrival.** A move back plays no "+N" beat, no received haptic, no
  "Received" announcement and no "Payment coming in" notification.
- **Receipt picture.** In place of the block card, the vault's padlock grid
  (`VaultReceiptGrid`): the 79 cells with the padlock shut for a move in, open
  with nine cells green for a move out. It starts 300 ms after the receipt
  opens, as the sheet settles: the padlock lights row by row, 40 ms apart (the
  guarding grid's row stagger), each cell fading in and growing from 90% over
  220 ms on the strong ease-out; then the nine turn green `blockCascade` apart,
  growing to 115% as the search's found nine do. While the payment waits for
  its block the padlock is a tone dimmer, and it brightens over 300 ms
  (`blockTopUp`) when the block comes. Reduce Motion fades the grid in whole
  over 200 ms. Under it, the card's title and line (In the vault, or Back in
  your wallet, with the blocks it moved in), which cross-fade and are spoken
  when the move lands.
- **Linked halves.** The move in has a **Moved back out** row and the move out
  a **Moved in** row, each giving the other half's amount and time. A tap shows
  that receipt in the same sheet, title and all, cross-faded in place
  (`FeltMotion.crossFade`, the two overlapping so the sheet keeps its height
  through the fade) with a 2 pt blur while they pass (`BlurFade`, as on the
  Theme page), its padlock lighting again. Reduce Motion keeps the plain fade. The rows carry no glyph: the whole row presses.
- **The sum.** The move out adds it up: Moved in, Network fee (what the vault
  held less what came back), **Back in your wallet** in semibold, then one line
  on why moving back costs more. The vault is named in a To or From row, plain
  text, where an address would be.
- **Found from the words.** Every vault is worked out from the 12 words, so a
  move made before this rule, or before a restore, reads the same once the
  vault manager has looked at the wallet's history (`VaultManager.moves`).

### Notifications

- **Received delta beat** (home screen): when `walletPaymentReceived` fires, the
  hero balance rolls upward via `.contentTransition(.numericText())` +
  `.animation(.snappy, value:)` (the same numeric roll as the Send/Receive
  `CurrencyAmountDisplay`) and a transient **monochrome** `+amount` (`.secondary`,
  grouped through `AmountFormatter`, no unit, no directional arrow, no checkmark)
  takes over the fiat sub-amount slot beneath the balance, scaling in via
  `.scale(scale: 0.9).combined(with: .opacity)` / `.spring(0.5, 0.7)`, holding 2.5s, then
  fading as the fiat line returns; reduce-motion collapses it to an opacity
  cross-fade. The rolling total is the primary signal — the `+amount` just names
  the exact receipt. A `.success` haptic and a spoken announcement come only for
  a payment no other screen confirmed (`homeOwned`); one the Receive tab watched
  land has had both there, so the home beat stays silent to avoid a double-buzz.
  Defined in `MainWalletView` (`balanceStatusLine` /
  `receivedDeltaBeat`). *Amended 2026-07-05: de-greened — the green `✓` celebration
  was retired as corny; the balance roll now carries the moment.*
- **`ErrorBannerView`**: inline red banner for in-context errors. Screen-level
  async/system failures, `.footnote`, bordered. Prefer the `.errorBanner(_:)`
  modifier to pin it to the bottom safe area.
- **`InlineNotice`**: the control-tied notice for preconditions and validation —
  the thing that sits under a field or amount and says why you can't proceed.
  `.caption`, no border, optional `title`/`detail`/`tinted`. Shares
  `ErrorSeverity` with the banner. This is the surface most error copy uses
  (~38 call sites) and it was previously undocumented here.
  > These two disagree on body size and border, and are used interchangeably for
  > the same kinds of failure. See `inline-error-audit.md` for the divergence
  > inventory and the proposed collapse into one surface.

  *(2026-12-04: a notice that follows a screen's detail rows is no longer
  drawn this way. It sits in the rows' column at their size, with no glyph,
  under one hairline: `DetailNotes` on iOS. See The Aligned-Note
  Rule, §5. A notice under a field or an amount keeps the look above.)*

### Named Rules

**The CanvasDivider Rule.** Single-canvas detail screens use the canvas
hairline between rows: `CanvasDivider` on Android, a 0.5pt `Color(.separator)`
rule on iOS, where the `CanvasDivider` view was retired. Raw `Divider()` is legacy.
There are no card stacks. Home and History transaction activity are an explicit
carve-out: their rows flow without hairlines, separated by spacing and grouping.

*Carve-out (Settings, 2026-06-28):* the Settings screen and its detail
subscreens drop hairlines entirely — rows flow on the bare canvas, separated by
section-group spacing alone, each with a plain leading SF Symbol
(`SettingsRowIcon`). A "Family wallet" treatment requested by the user. Settings
is no longer governed by this rule; History still is. Icons stay plain and monochrome — no tile, no box, no color (the
Semantic-Only Rule holds).

**The Monochrome-Glyph Rule.** Iconography is monochrome SF Symbols at system
colors — never emoji. *Carve-out
(currency picker, 2026-06-28):* a flag **emoji** is permitted as the leading
avatar in `CurrencyPickerSheet`, and only there — clipped inside the circular
`CurrencyAvatar` so it reads as a contained flag chip (the Family idiom), not
loose inline emoji. Everywhere else the no-emoji rule stands.
*Carve-out (flow entry points, 2026-12-06):* see The Drawn-Entry Rule.

**The Drawn-Entry Rule.** An entry point inside a flow sheet (Send to,
Receive) is never a system list row of SF Symbol, title, subtitle and
chevron. It is drawn in the block style and set where the hand already is,
as the Send tab's window is (`SendWindow`; §5 The Send tab): the block
itself is the scanner, and the only one. Toolbar utility buttons (the Wallet
tab's scan button, which goes to the Send tab) keep their SF Symbols.
Why: a system list row reads as dated, and felt has its own drawings and
design language to use instead.

**The Picture-Is-the-Label Rule.** A control drawn in the block style whose
picture says what it does (a QR for Scan) has no visible label. The words
live only in its accessibility label ("Scan QR code"). This is the control's
side of the empty-state rule (§5 Empty states): a picture that already says
it takes no words.
Why: the QR already says Scan clearly enough, so words beside it repeat it.

**The Plain-Button Rule.** Utility actions (close `xmark`, copy, refresh,
chevron disclosure) use `.buttonStyle(.plain)` with an SF Symbol. They do not
wear a surface unless the symbol genuinely needs the affordance of being
"an interactive surface". Most
of the time, plain is correct.

**The Singular-Button Rule.** When a button needs a surface, that surface is
the quiet capsule of `.capsuleButton()` (or, for the home action row, the inline
`.quietSurface(in: Capsule(), interactive: true)` that matches it). There is no
stroked-capsule outline variant, no inverted-ink fill variant, no
`.buttonStyle(.bordered)`. Hierarchy between two CTAs comes from **order,
copy, and disabled state** — never from a parallel button vocabulary. A
"secondary" capsule button stacked under a "primary" one is intentional:
they are siblings, not parent-and-child.

**The Max Capsule Exception.** *Added 2026-12-10, iOS.* Max on the Send tab
is a switch drawn as one small capsule (`MaxCapsule`). Off, it is the quiet
tint (`Color.primary.opacity(0.11)`) with "Max" and what can be spent. On, it
fills with ink, its words take the page's colour, and it names what the fee
took ("Max less ₿705 fee"). It is the one inverted-ink fill on a canvas, and
the one selected state that fills where the Selection Tint would tint (§2):
it changes the amount above it, and at its size a tint did not read as on.
Nothing else borrows the fill. A second tap turns it off and clears the
amount, and so does Delete. A digit pressed while it is on starts a new
amount: what Max shows is the balance less the fee, not digits anyone typed,
so there is nothing for a key to add to. Its fill and its words change together, from one number, on
`FeltMotion.inkFlip` (§6, animation 12). The user picked it from directions
prototyped in `dev/prototypes/send-address-first/amount.html`.

**The One-Next-Screen Rule.** *Added 2026-12-10.* The step after an action is
the next screen, or the same page turning to its next step, with a Back
control. Never show a screen and at once present a sheet over it. A sheet
opens only when the user asks for it (Enter address, a receipt).
Why: a screen that is covered as soon as it shows reads as a layout jump.

**The Tiles-For-Choices Rule.** *Added 2026-12-10.* A choice among a few
options on a pay screen (the three fee speeds) is laid out in place as tiles,
each saying what the option means and what it costs, with the chosen one
marked by a quiet fill. Never a label and value row that opens a picker, and
never a stack of label and value rows on a pay screen.
Why: rows of labels and values read as a form to fill in; tiles show the
whole choice at a glance.

**The One-Interface Rule.** *Added 2026-12-10.* One job has one interface.
When a redesign replaces how something is done, find every other way into the
old interface and raise each one with the owner before the work is finished.
Never leave two interfaces for one job (the Wallet tab's full screen scanner
beside the Send tab's block).
Why: two different screens for the same job read as two apps.

**The Back-Only Rule.** *Added 2026-12-10.* Back is the only control that
goes back a step. A summary of an earlier step (the recipient's mark and
address on Send) is never tappable to return to that step.
Why: the address is there to be read and checked, and a touch on it while
checking must not leave the page.

**The Named-Refusal Rule.** *Added 2026-12-10.* A refusal or error names what
felt was given whenever felt can tell. The words are in
`docs/product/copy-guidance.md`, Refusals say what they were given.

**The Text-Link Rule.** A borderless, text-only tertiary action ("Show all",
"Check faucet status", "Copy Espresso's entries as JSON") always goes through
`.textLinkButton()` — `.subheadline.weight(.medium)`, `.secondary`. Never
hand-roll the font/color on a `.buttonStyle(.plain)` text link; that is how
one link once drifted to `.footnote` while its twins stayed `.subheadline`.
This is a *typography* standard, not a surface — it does not contradict the
Singular-Button Rule, because a text link has no surface. Raw
`.buttonStyle(.plain)` is now reserved for **icon-only** utilities (see the
Plain-Button Rule). A leading SF Symbol on a text link is allowed — it lives in
the call-site label, not the style.

**The Iconless-CTA Rule.** Primary `capsuleButton()` CTAs at the bottom of a
sheet are **text-only**. No leading SF Symbol, no `Label(_:systemImage:)`,
no `HStack { Image + Text }`. The verb already lives in the label
("Continue", "Send", "Done", "Get test bitcoin"), so an icon next to it is
visual noise that reduces the typographic weight of the action. Copy controls
do not morph or relabel after activation; the shared top-center confirmation
toast is the only in-app success feedback. Context-menu entries are the exception: they
use `Label(_:systemImage:)` because iOS context menus expect an icon column
and look wrong without one. Small inline copy chips (Settings rows) also keep
their icons — there, the SF Symbol *is* the affordance because there is no text label.

**The Iconless-Row Rule.** Two-column detail rows — the metadata list on a
transaction receipt and the facts in Espresso's check — are **label + value
only**. No leading SF Symbol, no `Label(_:systemImage:)`.
The label already names the field, so a glyph beside it is decoration that
competes with the value it is meant to introduce, and a column of unrelated
symbols reads as a toolbar rather than a receipt. Trailing affordances stay:
the `doc.on.doc` on a copyable row and `arrow.up.right` on an outbound link.
Navigation rows (Settings) are a different vocabulary and keep their
leading icons — there the glyph identifies a destination, not a field.

Transaction receipts group the status hero and amount with a 16pt/dp gap,
then separate that group from the detail rows by 24pt/dp. Detail rows use
12pt/dp vertical padding and retain native minimum touch heights (44pt on iOS,
48dp on Android). A 12pt/dp gap after the rows combines with the last row's
bottom padding to leave 24pt/dp before the actions. Stacked actions use a
12pt/dp gap, and the content ends with 16pt/dp padding above the native bottom
inset. The QR's size and white border stay unchanged.

**The Aligned-Note Rule (2026-12-04).** A note that follows a screen's detail
rows (a failed payment, a fee that changed, a failed status check on a
receipt) belongs to the rows, so it is set like them. Before, it was an `InlineNotice` at the page's own
inset, wider than the rows, a size larger, with a glyph at the screen's edge,
and read as a second layout under the first. Now:

- **Same column.** The rows' maximum width (320pt/dp on pay flows, the full
  width on History receipts) and centring, with the text's left edge on the
  row labels', through the rows' own inset (`paymentDetailColumn` on iOS,
  `paymentDetailWidth` and the row padding on Android).
- **Same type.** The rows' size: iOS `.footnote`, Android the Payment
  `InspectorRow` style (`bodyMedium`). A title is semibold on its own line,
  the body regular in the secondary colour beneath it.
- **No glyph.** The words carry the tier. An error's title is red and a
  caution's is the caution's ink (see Pending Orange); an information title is
  primary. A note with no title takes that colour on its words instead, so an
  error never reads as plain secondary text.
- **One hairline** above the group, inset to the text column: a 0.5pt
  `Color(.separator)` rule on iOS (its `CanvasDivider` view was retired in
  #285), `CanvasDivider` with no insets on Android. 8pt/dp above it (with the
  last row's padding, the gap a row group leaves), 10 between it and the
  first note, 12 between notes.
- **Accessibility holds.** VoiceOver still hears the tier first ("Caution.",
  then the note's title and words) and the announcement on appearance. TalkBack
  reads each note as one stop with the same prefix, through a polite live
  region.

On iOS the component is `DetailNotes { InlineNotice(…) }`, which sets the
notices inside it in this style and draws nothing when it holds none. No felt
screen sets a note after its detail rows today, and Android has no
counterpart yet; the rule holds for the first one that does. It applies only
where a note follows detail rows. A note under a text field or under an
amount, a status line, and a notice above a screen's rows keep their own look.

**The Confirmation Toast Rule.** Completed utility actions such as Copy use a
single top-center capsule with a short semantic message (for example, “Copied
Bitcoin address”). It enters with a restrained upward spring/slide and opacity,
exits with opacity only, never stacks, contains no status icon, and auto-dismisses
after roughly 2.2 seconds. Reduced Motion collapses the spatial transition to a
fade. One pass-through global overlay owns the toast for the entire app; screens
and native sheets must not mount competing hosts. The overlay stays at the
physical top center above sheets, their scrims, and any presenting-canvas blur.

**The Balance Column Rule (2026-12-05).** The home balance runs at most 80%
of the screen's width (`HomeBalanceColumn` on iOS, `HomeBalanceWidthFraction`
on Android). A short balance stays at the full hero size well inside it; a
long one shrinks to fit it, through the platforms' own shrink-to-fit
(`minimumScaleFactor`, Compose `TextAutoSize`), which also covers the largest
text sizes. Before, the shrink only began at the screen's edges, so an
eight-digit balance filled the phone at 64 pt; it now settles near 52 pt on a
390 pt phone, a nine-digit one near 47 pt. One continuous rule, no steps by
digit count, so a balance never jumps a size as it crosses a threshold. The
debug catalog's `tabs-worst` page shows Home with a nine-digit balance.

**The Private Balance Rule (2026-10-25).** Tapping the home balance steps
through bitcoin → fiat → private → bitcoin, skipping fiat when there's no fiat
line (fiat off, no price, under 1¢), so the hero is always a button. Private
(`settings.hideBalances`) is a device preference that persists across launches
and wallet resets; leaving it always lands on bitcoin. While private:
- the hero shows four fixed asterisks (`****`) and no ₿, sat or currency
  symbol, so neither the length nor the unit hints at the amount;
- the fiat line empties but keeps its slot, and the received beat reads `+****`
  with its usual timing and haptic;
- Recent and History rows show `****` with no sign, in the row's ink (green for
  a receipt), and the fiat line keeps its height without its value;
- the Wallet tab's vault row shows `****` in place of what the vault holds, and
  VoiceOver reads "amount hidden"; the vault's own screen keeps the real amount.

Screens opened on purpose keep real amounts: transaction detail and every pay
flow. VoiceOver and TalkBack read "Balance hidden" and name the
next step ("Hide balance", "Show balance in sats"). iOS blurs the lockup into
the asterisks (`.blurReplace`) and Android uses the balance cross-fade; bitcoin ↔
fiat keeps its usual motion, and Reduce Motion fades on both.

**The Bar-Band Rule (2026-08-05).** Onboarding draws no navigation bar, but every
step reserves the same 44 pt band below the status bar. Its leading position
holds the back button (`OnboardingBackButton`), one circular glyph, and is
never repurposed for anything else; a step may leave it empty. The title lands
on the same line on every step either way
(`barTopInset + barHeight + titleGap` == `titleTopInset`). On iOS the back
button is built from a private `OnboardingBarButton`, so any glyph added to the
band lands on identical geometry.

**Bar-band icons must set their content color explicitly.** The onboarding canvas
is painted with a background modifier, not a `Surface` — and only a `Surface`
provides an ambient content color. An icon that inherits the ambient value gets
the framework default (**black**) and disappears on the dark canvas. On Android
pass `IconButtonDefaults.iconButtonColors(contentColor = colorScheme.onSurface)`;
on iOS `.foregroundStyle(.primary)` already resolves per appearance. The Android
screenshot frame deliberately mirrors production here (background modifier, no
`Surface`) — wrapping previews in a `Surface` made them render correct while the
real app was black-on-black, which is exactly how this shipped unnoticed.

**The Seed Card Exception (2026-08-05).** The onboarding seed step
(`showMnemonic`) renders its 12 words inside a single container: a `.quaternary`
fill (`.quietSurface(in: RoundedRectangle(cornerRadius: 14))`), `surfaceContainerHigh` at `RoundedCornerShape(14.dp)` on Android. This is
the **only** screen permitted a content container, and the carve-out is narrow on
purpose:

- The phrase is **one object the user must act on**, not screen content. Bare
  words on the canvas read as output; a container reads as a thing to handle.
- The card is **load-bearing for the gesture**. Tap-to-reveal previously targeted
  an invisible rectangle with no edges. The container is what tells you where to
  tap, so it is an affordance, not decoration — exactly the case the
  No-Glass Rule permits.

The canvas around it stays bare. The Flat-By-Default Rule and the No-Shadow
Absolute still apply to it in full: no shadow, no border, no per-word chrome
inside it. The `Copy` link and the "never share" caution sit **outside** the
card on the bare canvas.

*Amended 2026-08-08 — the entry card.* The exception now covers a second
surface: the word-by-word **seed entry** card on `restoreInput` (and its
Settings twin), which holds one word at a time behind up to two **empty ghost
cards** standing for the words still to come. This is the single place in the
app permitted anything resembling a card stack, and the carve-out is narrower
than it looks:

- The ghosts hold **nothing**. They are the *shape of what is left*, not
  containers for content — the No-Nested-Containers rule is about content
  inside content, and there is none here.
- They earn their place by answering "how much more of this is there?", which
  the rail alone answers abstractly and the deck answers physically.
- **Alpha and scale only, never blur.** Skia renders blur one level differently
  across hosts, so a statically-blurred ghost could never pass Compose golden
  validation on Linux CI — and iOS has to draw the identical thing.
- Everything else holds: no shadow, no border beyond the input hairline, no
  per-word chrome, bare canvas around the block.

Reference: Family's recovery flow. Do not generalise this to any other screen —
if a second surface wants a stack, that is a new argument, not this one.

Reference: Family's Manual Backup screen. Implemented in
`OnboardingView.showMnemonicStage` and `OnboardingScreen.SeedPhraseReveal` — on
Android the surface is drawn *inside* `SeedPhraseReveal` (clip + background
before the clickable, inner padding after) so the whole card is the tap target
and the screenshot previews cannot drift from production.

## 6. Motion Vocabulary

Eleven numbered slots name the system's motion. Seven are live (4, 5, 6, 7, 9,
10 and 11); four are retired (1, 2, 3 and 8) and keep their numbers so the
numbers cited in code stay true. New custom motion must justify why none of the
live ones fit before it earns its own name. All seven honor
`accessibilityReduceMotion` (existing code is not yet uniformly compliant; new
code must be).

1. **Row stagger** — *retired 2026-07-06.* History rows now appear in place with
   no entrance animation. The stagger (`.smooth(0.32).delay(index * 0.035s)`,
   gated on `hasAppearedOnce`) was meant to play once, but the History tab
   remounts on every visit (the `Color.clear` fast-boot swap in
   `MainTabView.tabContent`), so it replayed as a swoop-in on every visit and was
   removed. Left here for the record; the entrance
   vocabulary is now "appear in place." See §5 History Rows → Entrance.
2. **Badge symbol-replace** — *retired 2026-12-15.* felt's history rows carry
   no directional badge: the amount's colour and sign are the ledger signal
   (`TransactionAmountColumn`), so no glyph morphs when a payment clears.
3. **Chooser cascade** — *retired 2026-12-15.* Receive and Send are tabs in
   felt, not options in an action sheet, so there is no chooser to cascade.
4. **Press feedback** — `PressableButtonStyle` scales to 0.97 on press
   (`.snappy(0.09)`), springs back to 1.0 on release (`.snappy(0.18)`).
   Color/opacity unchanged. Apply only where the button style doesn't
   already carry feedback; `capsuleButton()` ships its own pressed opacity drop.
   *Amended 2026-08-06:* the asymmetry is the point — feedback belongs on
   touch-**down** and must feel immediate, while the release is the system
   responding and can settle. `FullWidthCapsuleButtonStyle` and
   `TextLinkButtonStyle` had been shipping a symmetric `.snappy(0.18)` and now
   share the same 0.09-down / 0.18-up pair. Android states the identical ratio
   in its own measure (`fastSpatialSpec` down / `defaultSpatialSpec` up for
   scale; the effects pair for text-link opacity, which must not carry
   overshoot).
5. **Sheet cross-fade** — in-sheet flow swap, e.g. the backup sheet turning
   from its warning to the twelve words, or a flow flipping between two faces
   of one task, as Restore in Settings does from the words to the search.
   Each branch ships `.transition(.opacity)` and the container animates on the
   discriminator. Use this whenever a sheet has two faces of the same task;
   the alternative (push navigation, modal stacking) breaks the "the sheet is
   the unit of intent" principle in docs/product/PRODUCT.md.
6. **Payment-received celebration** — a payment landing gets the app's one
   bounce, once. On the Wallet tab the received "+N" comes in on
   `FeltMotion.celebration` as the balance rolls and the new row arrives, with
   one success haptic, and leaves on `crossFade` after 2.5 s. A payment the
   Receive tab watched land is confirmed there instead: the amount has taken
   the QR's place, the block confirmation card turns to "Received" (#9), and
   the success haptic plays once. The tab stays put, with no sideways
   navigation or dismiss-and-present sequence. Done is explicit; a received
   payment does not dismiss itself.
7. **Active progress** — a native progress indicator represents work actually
   in flight, such as asking the Signet faucet for test bitcoin or a restore
   looking for the wallet's bitcoin. Idle QR screens
   have no repeating waiting animation. A background poll or status check is
   not user-visible work and never shows a spinner or "Checking…" (removed
   2026-10-02: it flickered on every poll and jumped the layout). Reduce Motion retains clear state changes
   with opacity and removes decorative spatial movement.
8. **Route swap** — *retired 2026-12-15.* It named a motion for a screen felt
   does not have; the number is kept so the later slots keep theirs.

9. **Block arrival** *(added 2026-12-06, the block confirmation card)* — the
   blocks of the strip slide to their new places on `FeltMotion.blockSlide`
   (`.smooth(0.6)`), each `blockCascade` (45 ms) after the one before it. A new
   block comes in from the leading edge, 46pt out, from 0.9 scale and
   transparent; one that leaves a waiting payment out comes from behind it. The
   oldest fades out, 28pt on, at 0.9. A waiting payment's liquid rises on
   `blockFill`, linear because it is a clock. When the payment's block comes,
   the liquid tops up on `blockTopUp` (0.3 s ease-out), the block cross-fades
   to green (or to the vault's lock) and settles from 1.1 on `blockSettle`
   (`.smooth(0.55)`): no bounce, which stays the celebration's. Only transform
   and opacity move. Reduce Motion: the blocks take their places at once and
   change by a plain cross-fade; the liquid stands still between ticks; the
   secrets flicker five times slower. None of the eight fit: this is the one
   place a row of objects re-orders itself while the user watches, because a
   block arrived.
10. **Copy reading** *(added 2026-12-06; on Android since 2026-12-07)* — copying the
   Receive tab's address (Copy, a tap on the code, a tap on the address, or
   the code's menu) reads it once: the code's cells shrink into the
   cells of the vault's padlock grid row by row from the top, while the
   address's groups light one after another, left to right, a soft
   `tertiarySystemFill` behind each and its ink at full strength, then settle
   back. One clock drives both, so the code and the address are read
   together: a group every 30 ms, each group or row rising over the first 22%
   of 280 ms on the strong ease-out (0.23, 1, 0.32, 1) and settling on
   ease-in-out; 0.58 s for an 11-group address. At its peak a module is the
   padlock grid's cell, 58% of its pitch with corners at 28% of its side. The
   haptic is a Core Haptics ratchet, one light transient per group as it
   starts to light (intensity 0.4, the last 0.65, sharpness 0.85), in place
   of the stock success notification. Copy's word gives way to "Copied" with
   no check, the old word blurring out on `FeltMotion.labelOut` (0.16 s) and
   the new one coming into focus on `labelIn` (0.26 s, 0.06 s later). A copy
   while the reading runs copies again and keeps "Copied" up, but never
   restarts the reading or its ticks. At rest the code is its cells at 85% of the
   pitch (QR cells, §5); the finders and the f stay still while it is read. Reduce Motion: nothing is
   read, one light impact plays and the word fades. Values live in
   `FeltMotion.CopyReading`, pinned by `CopyReadingTests`. None of the nine
   above fit: this is the one moment the code and the address are shown to be
   the same thing, and the user picked it from prototyped directions
   (Read-through, over Dot check, Cells and Read-back). Android reads the
   same way on the same clock, its ticks a `VibrationEffect` composition of
   plain ticks, not low ticks, which are too soft to feel and too long for
   the stride (one light tap where the phone has none).
11. **Mark carry** *(added 2026-12-10, iOS; the Send tab)* — when an address
   has been read, the window's block shrinks into the recipient's mark at the
   top of the page and the address comes to sit beside it, on
   `FeltMotion.markCarry`: 0.3 s on the strong ease-out (0.23, 1, 0.32, 1),
   the same 0.3 s the faces under it take to trade places. The block and the
   address are the same two views throughout, laid out once where the landing
   has them, and only their scale and offset change, so nothing is laid out
   or drawn again on the way. The address keeps the carry's clock, set where
   its text is drawn: a line of text is moved where it is drawn, and on any
   other clock it trails the block. While it is carried the address goes out
   of sight and comes back, out in 90 ms and in over the 210 ms after
   (`SharedAxis.stagedOut`, `stagedIn`): its straight path crosses the
   block's corner, and in sight the whole way it was seen to. The page under the mark waits 0.14 s,
   until the address has passed where the amount stands, and then fades in
   over 0.16 s (`payFaceIn`), ending with the carry. Back plays it the other
   way: the page is gone in 90 ms, as any face leaves, and the block, which
   is solid, grows back over it. The block's face trades the code for the mark
   by opacity where it stands (`crossFade`). Before the carry the read code
   settles in a little under half a second (`codeSettleSpread`,
   `codeSettleCell`) and the read is held 0.5 s (`readHold`); both are short
   because the keypad cannot be used until they are over, and a tap on the
   page during the hold turns it at once (`SendFlow.finishReading`). An
   address handed in from outside the tab is not held. Max fills and empties on `inkFlip`, 0.2 s on the same strong
   ease-out, its fill and its words worked out from one number so they pass
   each other in a single frame. The speeds' choice slides on `flip`. The
   keypad, the speeds and the result trade places by the staged fade
   (`SharedAxis.fadeThrough`) and never move. Reduce Motion: nothing travels;
   the window fades out as the mark fades in, and Max and the faces keep
   their fades. None of the ten above fit: this is the one place a
   picture the user was looking through becomes the name of who is being
   paid. Filmed and read frame by frame on the simulator before it was
   settled.

*(2026-12-10: the staged fade's leaving half eases out, as its arriving half
always did (`SharedAxis.stagedOut`, 90 ms). It used to ease in, which kept
the old face at nearly full strength for most of those 90 ms. Nothing in the
app eases in now, and `MotionGuardTests` has no exception left.)*

*(2026-12-07: switching between Receive, the wallet and Send is left to the
system. On iOS 26 the tab view already cross-fades the outgoing tab into the
incoming one in about a tenth of a second, which is as much motion as a switch
made dozens of times a day should carry. A second fade on top was built,
filmed and removed: it made the outgoing tab linger as a ghost under the
incoming one. Add no tab transition of felt's own, no slide, scale or blur.)*

**Allowed easings.** `.smooth(duration:)` for entrances and reflows.
`.snappy(duration:)` for state flips and presses (.09 / .18 / .25 / .28 / .35
are the canonical durations). `.easeInOut(duration: 0.2–0.3)` for
cross-fades and value-driven container animations.
`.spring(response: 0.5, dampingFraction: 0.7)` for the celebration only.
Linear only where the motion is a clock: `FeltMotion.blockFill` for a waiting
block's liquid, and `holdFill` for a press-and-hold confirmation filling.
*(2026-12-06: `blockScene`, `.smooth(0.5)`, for the strip giving way to the
settled block or the vault's guarding grid. The guarding grid's blink and
lock-in are drawn frame by frame for one pulse per block and stop between
blocks.)*
No bounce, no elastic, no custom cubic-bezier, no `.interactiveSpring`.

*(2026-11-26: these values now live in
`ios/felt/DesignSystem/FeltMotion.swift` as named roles: `press`,
`flip`, `settle`, `reflow`, `crossFade`, `stepSwap`, `reducedFade`,
`valueRoll`, `celebration`, `toastEnter` and `toastExit`. A call site names a
role, and `MotionGuardTests` keeps hand-typed curves from spreading. Two values
the list above left out are sanctioned by name. The confirmation toast enters
on `.spring(response: 0.38, dampingFraction: 0.9)`. The bare `.snappy`, which
is SwiftUI's half-second default, is `valueRoll` where a money value rolls to a
new value and `settle` where an error line or banner arrives. A bare `.snappy`
is never typed at a call site: it reads as quick while being the slowest curve
in the app. Anything tapped often takes `flip`, a quarter second; that covers
each digit typed on the number pad, the bitcoin and fiat flip on an amount,
the home balance step and the unit pager dots.)*

*(2026-12-07, motion review: `arrival`, `.smooth(0.4)`, names the one curve
two places shared: a payment landing in Home's recent list or in History, the
rows below gliding down under the balance's roll. A row's amount takes `flip`
when the balance above it is tapped, the same beat as the hero, not
`valueRoll`. Anything that only fades keeps its fade under Reduce Motion, on
`reducedFade`: the confirmation toast, the error banner, the Receive tab's
code, address and payment face, the block card's words and the server line
under the balance. Only movement is dropped. Transient surfaces leave quicker
than they came, on `crossFade`: the error banner and the received "+N", which
no longer leaves on the celebration's bounce. A button's word giving way to a
spinner (`LoadingButtonLabel`) uses `labelOut` and `labelIn`, as Copy does.
Suggestion chips under seed entry change with each key typed, so they swap
with no animation, as the system's keyboard suggestions do. A drawn clock runs
only while something moves: the scan button's mark redraws for its settle and
each rise, and stands still between.)*

**Carve-outs** *(added 2026-07-06 — motion audit, design-motion-principles /
Jakub-Krehel production-polish lens; both refine the seven, neither adds a new
curve or a delight beat):*

- **Subtler exits.** Exits are quieter than entrances. An element that *enters*
  with move/scale + opacity *leaves* with opacity alone (or a ≤50% move). This
  applies to transient surfaces — the error banner
  (`.asymmetric(insertion: .move(edge:.bottom)+opacity, removal: .opacity)`)
  and the Wallet tab's received "+N". The seven
  named animations keep their **entrance** recipes verbatim; only the removal
  edge changes. Honors `accessibilityReduceMotion` (reduce-motion is a plain
  `.opacity` both ways).
- **Blur-to-sharp materialize.** A blur radius `4 → 0` is an allowed *entrance*
  modifier on **confirmation glyphs only**, so the glyph comes *into focus* as it
  scales in, riding the existing `.smooth(0.3)` / celebration curve (no new
  timing). Never on a money value (Numbers Are Sacred), never ambient, always
  dropped under `accessibilityReduceMotion`. Bounce stays reserved for the one
  celebration beat: a failure or historical-review glyph never bounces.
  (`AnyTransition.materializeBlur` lives in `SurfaceModifiers.swift`; the
  onboarding exemption below additionally rides it on stage and headline
  entrances — pre-wallet only.)
- **Blur as a cross-fade *mask*** *(added 2026-08-06 — onboarding button-morph
  pass; **onboarding exemption only**, see below).* Distinct from the entrance
  modifier above: a 1.5–4 pt blur may ride **both halves** of a button's content
  or slot cross-fade (label↔label, label↔spinner, slot↔slot). The rationale is
  perceptual, not decorative — in an unmasked cross-fade the eye resolves the
  outgoing and incoming states as two distinct objects overlapping, so the
  change reads as a *replacement*. Blurred, they blend and it reads as one
  object *transforming*, which is what a morph is supposed to be. Because it is
  a mask, the usual "exits subtler than entrances" rule does not strip the blur
  from the outgoing half — a mask on one half only does nothing; the exit is
  instead made subtler by being *shorter* (~160 ms vs ~260 ms) and carrying no
  scale. Radii stay small: this must never be legible as an effect. Primitives:
  `AnyTransition.materializeBlur(radius:)` (iOS, already existed) and
  `AnimatedVisibilityScope.morphBlur(radius:)` (Android, `Materialize.kt` — the
  entrance-only `Modifier.materializeBlur()` cannot blur a child on its way out).
  Both no-op under reduce motion; Android additionally no-ops below API 31.

  **Reach differs by platform, and the asymmetry is deliberate rather than an
  oversight.** On iOS the morph lives entirely in `OnboardingChassis.swift`, so
  it is genuinely pre-wallet-only and stays barred inside the wallet proper
  until deliberately propagated. On Android it lives in the shared
  `PrimaryButton` / `GhostButton` (`ui/components/Buttons.kt`) and therefore
  reaches every CTA in the app. That is the correct call: the thing being fixed
  there is a **label→spinner hard cut**, which is a defect wherever it appears,
  and gating a component's own internal correctness behind a call-site flag
  would be worse than the inconsistency it avoids. Android's wallet-proper CTAs
  consequently gain the blur mask early; iOS's do not until the propagation
  pass, and until then the two platforms' non-onboarding CTAs are knowingly a
  half-step apart.

**Onboarding exemption** *(added 2026-08-05 — onboarding restyle,
docs/product/onboarding-restyle-brief.md, user-directed):* pre-wallet
onboarding surfaces — `OnboardingView`, `OnboardingChassis`, i.e. everything
before `completeOnboarding()` /
`completeRestore()` hands off to the wallet — are **exempt from the
seven-named-animation budget**. Nothing defined under this exemption may be
reused inside the wallet proper. The exemption's terminal beat is the **Seal
handoff** (`OnboardingHandoff.swift` / `OnboardingHandoff.kt`): the root gate
flips behind an opaque backdrop, then the last step's Seal cell grid (the
closed padlock, or the green check after a restore) flies from where it stands
down into the Wallet tab's icon over 360 ms, scaling to 0.22, while the
backdrop clears so the live wallet stands behind it, and the grid fades as it
lands. It is onboarding-owned, mounted at the app root only so it survives the
teardown it conceals, played exactly once, and never referenced by wallet
code. Under Reduce Motion it is skipped and the wallet is simply there. The
wallet composes beneath it with no entrance animation of its own. Two rules survive the exemption unchanged:
**Numbers Are Sacred** (the restored balance and the recovered-sats total keep
`.monospacedDigit()` + `.contentTransition(.numericText())`; no count-up, no
odometer, no roll) and **Reduce Motion** (every onboarding animation honors
`accessibilityReduceMotion` / `rememberReducedMotion()`; reduced-motion paths
are opacity-or-nothing). The shared cross-platform spec — Android expresses
the same intent with M3 Expressive motion-scheme springs per
docs/android/DESIGN-ANDROID.md rather than copying the tween values:

| Element | Out | In |
| --- | --- | --- |
| Stage swap | blur 0→6, opacity 1→0, ~180 ms ease-out | scale 0.96→1, blur 6→0, opacity 0→1, ~280 ms `.smooth`; overlaps the tail of *out* by ~80 ms |
| Element cascade inside a stage | — | 70 ms stride, reusing `rise(index:)` (iOS) / `Modifier.riseIn` (Android) |
| Chassis container | never animates | never animates |
| CTA content change (label ⇄ label ⇄ spinner) | blur 0→2, opacity 1→0, ~160 ms ease-out | blur 2→0, opacity 0→1, ~260 ms `.smooth` (Android also scales 0.96→1) |
| CTA slot occupancy / style | opacity alone | scale 0.96→1, blur 4→0, opacity 0→1, on the step's own `.easeInOut(0.28)` (Android: M3 `defaultSpatialSpec` height spring, blur 3) |
| Press feedback | existing 0.97 scale, `.snappy(0.09)` down / `.snappy(0.18)` up | — |

Three notes on that table, all added by the 2026-08-06 button-morph pass:

- **"Chassis container never animates" means the container.** Its padding,
  background, and position are fixed. The *slots inside it* do animate their
  height — that is how the stack grows upward from its fixed bottom edge as a
  step's action set changes, and Android has always done it
  (`SizeTransform` in `OnboardingChassis.kt`). iOS previously had no slot
  transition at all and snapped; it now matches.
- **"CTA content change" is one transition, not two.** Label→label and
  label→spinner are the same morph: iOS keys a `CapsuleContent` enum, Android
  uses a nullable label (`null` == loading) as the `AnimatedContent` target.
  Branching the spinner *outside* the animation — which is what Android shipped
  until now — produces a hard cut, and it was the single most visible snap in
  the flow.
- **The CTA never resizes mid-morph.** iOS reserves the footprint with an
  invisible spacer glyph; Android's 64 dp `heightIn` covers both label and spinner already.

The welcome stage carries **no ambient loop**: an idle loop earns nothing after
the first launch. What it carries instead is the Squared f drawn in the Seal
cell grid (`SealCellGrid`, `.welcomeF`), which writes itself once and fuses
into bars, then stands still. While the wallet is being made the grid
flickers, because that is work in flight.

Exits stay subtler than entrances throughout (the carve-out above). The
layout grammar (revised by design review 2026-08-05): **every** step, welcome
included, titles itself at the top (`OnboardingStepHeader`, riding the stage
swap) with its actions anchored to the bottom edge and a circular `.quaternary`
back button
(`OnboardingBackButton`) wherever a retreat exists.
Every step's title lands on the same line whether or not it has a retreat:
the back button fills a bar band below the safe area, and a step without one
(the terminal restore screens) **reserves that band** instead of riding up
against the status bar — the title has to stay put across the stage swap.
`OnboardingMetrics` (`OnboardingChassis.swift`) is the only place that
geometry is stated; no step hand-rolls its own top spacing, and no stage
re-applies the header's gutter. Android states the same rule in its own
measure — see UX_SPEC.md §2.
The indicator slot is resolved as "no indicator" (the flow branches into
paths of different lengths, so page dots would imply a linear path that does
not exist).

"Anchored to the bottom edge" means the bottom of the **available content
area**, which the software keyboard shrinks. `restoreInput` deliberately raises
a keyboard on arrival (see below), and the chassis rides up with it — iOS via
`.safeAreaInset(edge: .bottom)`, Android via `imePadding()`. The UI tests
measure against that edge, not the window, or the invariant would read as
broken on exactly the step that exercises it hardest.

`restoreInput` is the one step that **focuses on arrival**. Word-by-word seed
entry is keyboard-driven from the first frame, so the "land calm — don't pop
the keyboard on arrival" rule that every other step keeps is suspended here,
and only here. On iOS that also means all smart-substitution traits and
`inlinePredictionType` are off — not for tidiness, but because the predictive
bar changes the keyboard's height, which would move the CTA mid-step. Android
cannot suppress Gboard's strip; `imePadding()` absorbs the difference.

The step's progress rail carries one gesture beyond tap-to-jump: press-and-hold
then drag scrubs through the words, the focused word updating live with one
selection tick per word change, releasing wherever the finger is. The
long-press gate is the whole design — quick taps never satisfy it and plain
drags still scroll, so it adds nothing to either path's cost.

## 7. Do's and Don'ts

### Do

- **Do** reach for system semantic colors first: `Color.primary`,
  `Color.secondary`, `Color.accentColor`, `Color(.systemBackground)`,
  `Color(.separator)`. The only acceptable state colors are `.green`,
  `.orange`, `.red`, and they appear at full opacity for foreground or at the
  stated tints (10% for pending, 18% for error).
- **Do** apply `.monospacedDigit()` and `.contentTransition(.numericText())`
  to every value that represents money, every time. Balance, amount, fee.
- **Do** use `Capsule()` for full-width primary and secondary buttons, and
  `RoundedRectangle(cornerRadius: 12)` for inline chips and notifications.
  Stick to the spacing scale (4, 6, 8, 12, 16, 20, 24, 28).
- **Do** use `.quietSurface(in:)`, `.inputSurface(in:)` and `.capsuleButton()`
  for surfaces, and `.withoutSharedBackground()` on every toolbar item. Never
  add Liquid Glass (The No-Glass Rule, §4).
- **Do** use `CanvasDivider()` when a single-canvas detail needs explicit row
  separation. Home and History transaction activity intentionally omit it.
- **Do** name iOS text styles (`.body`, `.largeTitle`, `.caption`) so Dynamic
  Type scales for free. Pair balance/amount text with `.minimumScaleFactor(0.5)`
  and `.lineLimit(1)` so AX5 doesn't truncate a money value.
- **Don't** add an entrance stagger (or any offset/fade swoop-in) to a list that
  lives on a tab or is opened often. History's rows once had a "play once"
  entrance, and because the view remounted on every visit it replayed as an
  unwanted swoop every time (see #1, Row stagger). Rows appear in place;
  reserve motion for reflows (`.snappy(0.25)` scroll-reset) and explicit user
  actions (a copy's reading, a read address carried to its mark), never for
  arriving at a tab.
- **Do** swap in-sheet faces with a 0.25s opacity cross-fade
  (`.transition(.opacity)` + `.animation(.easeInOut(duration: 0.25), value:)`)
  rather than pushing a sub-view through a `NavigationLink`. Sheets are units
  of intent; cross-fade keeps the unit intact. Push navigation is for
  content-detail relationships.
- **Do** promote the parent sheet's detent programmatically when its content
  outgrows the current size (e.g. the backup sheet growing to hold the twelve
  words once they are revealed). The detent serves the content, not the other
  way around.
- **Do** honor `accessibilityReduceMotion` on every custom animation. (The
  current named animations are not yet uniformly compliant; new code must be.)

### Don't

- **Don't** draw liquid chrome, or any rendered 3D object. **The No-Chrome
  Rule.** No reflective metal, no iridescent film, no roses or scenery
  reflected in a surface, no studio lighting, no ray-marched or
  shader-rendered objects, no product-shot PNGs. felt's pictures are drawn in
  code from what the wallet already shows: blocks (glass with liquid, solid
  faces in the system greys, the state green, the inverted ink) and the
  rounded-square cells of the vault's grid. Where neither fits, use the SF
  Symbol and words. If a design reaches for a crystal ball, a chrome padlock,
  an hourglass, a coin purse or any other object "in the house look", it has
  drifted.
  Why: the chrome artwork (the crystal ball, hourglass, magnifier, flower pot
  and padlock drawn by `dev/artwork`) was retired on 2026-12-06 along with its
  renderer.
- **Don't** show a value twice on one screen. If a block height, a time or an
  amount is already visible (on a block, in the hero, in a row), never repeat
  it as a caption, a key number or a detail row.
  Why: a block height already on screen is enough; a second copy only adds
  something to read.
- **Don't** define a custom `extension Color`. There is no `Color.feltOrange`,
  no `Color.brandInk`. If you reach for one, the design has drifted.
- **Don't** use `.black` or `.white` outside the scanner overlay and QR code
  contexts. Use `Color.primary` and `Color(.systemBackground)` instead.
- **Don't** color a pending row green, a sent amount green, a chevron green,
  or anything other than a confirmed *incoming* amount and the block or check
  that marks a payment confirmed. **The One Green Rule.**
- **Don't** ship a loud "PENDING" pill or any full-saturation orange chip. The
  quiet-pending principle is encoded in a pending amount's muted ink, with no
  sign and no badge.
- **Don't** drop a `.shadow(...)` modifier on a card, a button, or a row, ever.
  **The Flat-By-Default Rule** is absolute — there are zero shadows in the app
  (see the No-Shadow Absolute). Depth is materials and hairlines.
- **Don't** ship the **hero-metric SaaS panel**: big number on tinted card,
  small label below, supporting stats around it. The balance is the only
  hero number the wallet gets, and it lives on the bare canvas. No
  "supporting tile" pattern qualifies.
- **Don't** wrap a screen's content in nested cards or in a single full-bleed
  container with `cornerRadius: 16`. Use the bare canvas + `CanvasDivider`.
  *The onboarding seed phrase is the one screen with a content container — see
  The Seed Card Exception in §5. It earns it because the card is the
  tap-to-reveal affordance, not decoration. Do not generalize it.*
- **Don't** introduce a display font, a serif pairing, or a custom-loaded
  `.otf` **on iOS**. SF system styles only — see §3 for why this is an
  iOS-specific rule and why Android's Geist carve-out (2026-08-03,
  user-directed) does not contradict it.
- **Don't** write a bare `.system(size: N)`, a literal `.tracking()`, or a
  reserved height as a constant. Roles carry all three; `TypographyGuardTest`
  fails the build on the Android side and the same rule holds on iOS.
- **Don't** hand a pre-joined amount string to a hero. Pass `AmountParts` so the
  unit can be subordinated.
- **Don't** create a new modal for each state of a payment. A payment's states
  share one surface: on the Receive tab the amount takes the QR's place and
  the block confirmation card turns from "Pending" to "Received" where it
  stands; on the Send tab "Sending", "Bitcoin sent" and "Confirmed" take the
  fee speeds' place on the same page. Nothing is presented over either tab for
  a payment's state.
- **Don't** add bounce, elastic, or new `.spring` parameters outside the
  named animations (see § Motion Vocabulary). The single allowed spring is the
  payment-received celebration at `(0.5, 0.7)`; everything else lives in
  `.smooth(0.32)`, `.snappy(0.09–0.35)`, or `.easeInOut(0.2–0.3)`.
- **Don't** push a sub-view inside a sheet when the inner state is just
  another face of the same task. Use the 0.25s opacity cross-fade. Push
  navigation inside a sheet is reserved for content-detail relationships
  (a history row opening its transaction detail).
- **Don't** spawn a new sheet, full-screen cover, or alert for an attribute
  edit that fits in three rows. The right pattern is a `.medium`-detent
  sub-sheet that closes itself on selection.
- **Don't** echo the anti-references from docs/product/PRODUCT.md: no gamified crypto-app
  confetti, no neon-on-black "crypto default" palette, no mascots, no
  signature gradients, no holographic borders, no glowing rings. Money is not
  a game and the wallet should not fight iOS for attention.
