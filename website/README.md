# felt website

A static, dark site for felt: an experimental, self custodial bitcoin wallet
for nerds, not safe for secure storage. Its experiments are a quantum vault,
shown with recordings from the app, and SHRINCS on SHRINCSnet. No build step.

- `index.html`: the home page.
- `quantum-vault/how-it-works/index.html` and `quantum-vault/pqsb/index.html`:
  redirect to `/quantum-vault` (preserving any hash) so links to the old paths
  keep working.
- `quantum-vault/index.html`: Bitcoin PQSB, from Espresso Systems. Under
  its title is the vault's story in four steps (Deposit, Sealed, Unlock,
  Settled), at `#story`: they play by themselves while on screen, one
  recording of the app after another, and stop on the last; the tabs above
  start any step. It never holds the page's scroll. `/#story` forwards here.
- The vault page shares the home page's bar, footer and Tulip theme. Its paths
  are absolute (`/styles.css`, `/media/`). It ends with the independence note:
  felt is not associated with, endorsed, sponsored, reviewed or approved by
  Espresso Systems. Keep it on every vault page. It is a section of the page,
  not part of the footer.
- `shrincs/index.html`: SHRINCS, at `/shrincs`: hash-based signatures from
  draft BIP 363 on SHRINCSnet, a third party's test network. The home page's
  picture, then four short parts (the address, the signature, Checked by
  SHRINCSnet, still a draft) and links to BIP 363, the Delving design,
  SHRINCSnet and bdk_shrincs. Keep its words small while the BIP is a draft,
  and keep them true to `docs/product/PRODUCT.md`: never call it quantum
  safe (its P-521 leaf is not, until the Tripwire). Its footer says felt is
  independent of SHRINCSnet and the BIP's authors.
- `media/shrincs/`: stills of a real SHRINCSnet receipt in the app, cut from
  the highlights launch films `shrincs-receipt` and `shrincsnet-quickbeat`
  (December 2026): the key figure for a compact and a stateless signature,
  and Checked by SHRINCSnet. Block numbers and times show, since the network
  is the point here. Cut new ones if the receipt changes.
- `shrincs.js`: the SHRINCS picture, used by the home page and `/shrincs`.
- `donate/index.html`: Donate, at `/donate`, linked from the footer of every
  page under felt. One card like the app's receive screen: the coin above it
  (Bitcoin, Monero, Ethereum, Solana), and for bitcoin a switch between
  On chain, Lightning and Silent payment, in that order. Each QR code is
  drawn in felt's cells by the page's script, on a canvas, from module grids
  made by `dev/donate/make-codes.mjs`. When the coin or the way changes, the
  three corner marks hold, the lit cells fold away to the middle of the tile
  and the new code's cells grow back out from it; where the new code has more
  or fewer modules, the marks glide to their new places. A change made part
  way through another carries on from where each cell is. With Reduce Motion
  nothing moves: the old code fades into the new one. Nothing else on the
  card moves either: every name and address is also laid, unseen, where the
  one on show is, so each keeps the room of the longest, and the bitcoin
  switch keeps its room when hidden. On phones the card is one column: the
  code, one slot holding the bitcoin switch for Bitcoin and the coin's name
  for the others, Copy, then the address. A screen reader hears only the
  name when the coin or the way changes. When an address changes, change it in the
  page's script and its no-script list, run that script again, paste its
  CODES block in, and scan every code before it goes live. The Lightning
  code holds the address's LNURL, which more wallets read. In the Tulip
  theme the codes stay black on white, so cameras still read them.
- The footer of every page ends with two icons in its corner, GitHub and X
  (`x.com/feltwallet`), above the unaudited line.
- `styles.css`: dark only, set in Allo Sharp (`ROND 0`, optical size auto,
  `ss02`, self-hosted from `fonts/AlloVariable.woff2` under SIL OFL 1.1 in
  `fonts/OFL.txt`). Every page uses it.
- `tulip.js`: the Tulip theme's script, loaded by both pages.
- `media/`: whole-screen recordings of the app cut from the highlights vault
  take (the highlights repo, project `felt`, made on the local test
  network). Block heights, block numbers and the `bcrt1` address are painted
  out, and the search shimmer is cut. Dropped frames are filled by motion
  interpolation to a steady 60 fps, the app plays 1.4 times faster than life,
  and each cut is a short crossfade.
  Each clip has a poster frame; clips play while on screen and stay on their
  poster with Reduce Motion. `screen-espresso.mp4` is cut from the highlights
  Espresso take: the vault's "Checked by Espresso" and "Statistics for nerds",
  filled with Espresso's real listing for a mainnet vault.
  `search-80.mp4` is the app's "Opening the vault" screen at level 80, cut from
  the highlights `search-levels` footage and made in the iPhone Simulator on a
  Mac: the search is cut short. The page says so under it.
- The vault page has a Nerd mode (also at `#nerd`). The home page's old
  links into it (`#how`, `#nerd` and the parts of Nerd mode), and `#story`,
  forward to the PQSB page before anything draws.
  - PQSB: every statement comes from Espresso's paper and repository at commit
    `4fac166`, linked beside each part. Their paper is not openly licensed, so
    quote it only in short passages, and ask Espresso before quoting more.
  - Check against its sources before changing a word or a figure.
- Experiments: an index of names under "Experiments". Each one opens like an
  accordion, as many at once as you like, to show only its story, which ends
  with a card to the experiment's own page where it is explained in depth.
  Every experiment follows that pattern. The quantum vault is the first: its
  story is one picture of moving bitcoin into Bitcoin PQSB and back, drawn in
  cells by the page's script. The wallet (the Squared f) stands on the left and
  Bitcoin PQSB's padlock of 79 cells stands on the right, each on the same nine
  by nine field. A light carries the bitcoin into the vault and back, and two
  steps between them follow it: Move in, Move back. PQSB opens when its search
  finds the nine cells that fit. Tapping the vault starts a trip again. It plays
  only while on screen and never holds the page's scroll; with Reduce Motion
  nothing travels, the vault stands protected, and tapping it toggles it opened.
  - Its card, in words only, leads to How Bitcoin PQSB works.
  SHRINCS is the second. Its row's glyph is its address's tree in cells, the
  P-521 leaf held back. Its story is the same kind of picture, drawn by
  `shrincs.js`: the wallet on the left and its SHRINCSnet address on the
  right, a Pay-to-Merkle-Root tree with a SHRINCS leaf and a P-521 leaf. A
  light carries the bitcoin to the address (Receive), the SHRINCS leaf lights
  in SHRINCSnet's cyan (`--cyan`, the app's #21B8F2) and its path climbs to
  the root as the signature does, and the light carries it back (Spend). The
  P-521 leaf is never used. With Reduce Motion it holds on the spend. Under
  it, one quiet line says BIP 363 is a draft and SHRINCSnet is a third
  party's test network; its card leads to `/shrincs`. `#shrincs` opens it.
  `#quantum-vault`, or a link to anything inside it, opens it. Under it the
  index goes on in two empty rows drawn in dots, each fainter than the
  last, to say more experiments are coming; the next one takes the first
  row's place. Footer parts marked
  `data-exp="<experiment id>"` join the footer only while that experiment is
  open, and fade in where they stand when first seen.
- `img/`: favicon, app icon (the Squared f) and `og.png`, the 1200 by 630 link
  preview: the borderless Squared f on black above the hero headline ("An
  experimental bitcoin wallet." in Allo Sharp, with the hand-drawn circle and
  red asterisk), paired with `media/og.mp4` (`og:video`, 60 fps Kinetic draw-in
  landing on the same frame). Bump the `?v=` on their meta tags when they
  change, so link previews refresh.
- The Tulip theme: a small tulip fixed in the bottom left corner of the screen
  turns the whole site into the app's Tulip look and back. Every page stays as
  it is; its pictures change, as in the app. Every grid of cells is drawn as
  buds, a cell lit as found opens into a pink bloom, a connector that lights
  is a stem's green, the wallet's f and the felt mark are pink, the icon's
  grid is buds with its f in pink, and the experimental notice band turns
  tulip pink (`#e0568b`) with dark ink (matching `<meta name="theme-color">`).
  On the home page only,
  `media/tulip-field.mp4` plays as a field behind the page under the title,
  positioned out of flow so switching themes never shifts the layout.
  - Cells drawn as HTML elements get their shape from a mask in `styles.css`.
    Cells drawn in SVG are made with `window.feltCell` from `tulip.js`, which
    gives each one a rounded square, a bud or a bloom, and follows its class
    while the theme is on. So `tulip.js` loads before the pages' own scripts.
  - The choice is kept in `localStorage` (`felt-theme`) for the next page and
    the next visit, and each page's head sets the class before first paint.
    `#tulip` opens a page in the theme.
  - Switching themes runs as live CSS transitions across the notice band,
    icon, asterisk, slot dots and archive film, staying interruptible at any
    point while videos keep playing; keyboard toggling switches immediately,
    and Reduce Motion keeps a quiet opacity fade with no scale motion and
    holds the film on its still.
  - The recordings of the app are of its default look and stay as they are.
  - Nothing of the film is fetched until the tulip is reached for, or the
    theme is on.
  The film is a 1939 home movie of tulips from the Prelinger collection at the
  Internet Archive (item `Medicusc1939_5`, public domain), slowed to half speed
  and looped without a seam by `dev/tulip/make-website-loop.sh`. The versions
  it was chosen from are in `dev/prototypes/website-tulip`.
- `read-spend.py`: kept so links to it from the old guide still work.

## Design rules

- **App walkthrough videos render as a bare rounded rectangle with no hardware bezel and no captions, chapter pills, or description text beneath or over the phone.**
  Why: keeps the app UI itself as the focus without fake device chrome or marketing clutter.
  <!-- 2026-12-14: chosen over phone bezel and caption strips -->
- **Every screen in a website app recording must be captured from current `main` in full realistic context (bottom sheets sliding over their parent screen; Home with top toolbar, balance hero, and bottom tab bar) — never from isolated component-catalog fragments or older builds.**
  Why: website recordings must accurately portray the real app UI.
  <!-- 2026-12-14: replaced catalog-only disclaimer and vault-row clips with full main recordings -->
- **In `html.tulip`, any copy over `tulip-field.mp4` (`.hero .lede`, `.hero-bdk`, `.exp-intro .lede`) uses `var(--ink)` (`#f5f5f7`) with `text-shadow: 0 1px 14px rgba(0, 0, 0, 0.65)`, never `--ink-2`.**
  Why: muted grey loses contrast against bright tulip petals in the background film.
  <!-- 2026-12-14: raised Tulip-mode copy contrast over the tulip film -->
- **Keep the website hero free of multi-row spec tables or feature-pillar lists; secondary credits under hero CTAs (`.hero-bdk`) use `text-decoration: none` with a quiet hover color brighten.**
  Why: avoids generic SaaS landing-page clutter and keeps the hero understated.
  <!-- 2026-12-14: chose Footnoted Split Stage without hero spec rows or underlined BDK link -->

## Deploy

Live at <https://feltwallet.com>, from the Vercel project `felt` (once named
`felt-quantum-vault`), which is connected to this repository with **Root
Directory** set to `website`.

- `main` is the live site: merging to `main` publishes it.
- `staging` is the one place to look at work before it goes live, at
  <https://staging.feltwallet.com>, behind the Vercel login. Push or merge work
  into `staging` to see it there.
- Vercel also builds a preview for every other branch at a long address of its
  own; those can be ignored.

Do not run `vercel deploy` from inside this folder: it fails, because the
project already looks for `website` under it.

Bump the `?v=` number on `styles.css` in every page whenever the styles
change, and on `tulip.js` whenever its script changes.

## Preview locally

```sh
cd website && python3 -m http.server 8000
```
