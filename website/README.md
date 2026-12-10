# felt website

A static, dark site for felt: an experimental, self-custodial bitcoin wallet
for nerds, not safe for secure storage. Its first experiment, a quantum vault,
is shown with recordings from the app. No build step.

- `index.html`: the home page.
- `quantum-vault/how-it-works/index.html`: How the vaults work, at
  `/quantum-vault/how-it-works`: a card for each of felt's two quantum vaults,
  then the independence note and who made what. Links to the parts of the
  PQSB explainer that used to live here (`#nerd` and the rest) forward to
  `/quantum-vault/pqsb` before anything draws.
- `quantum-vault/pqsb/index.html`: Bitcoin PQSB, from Espresso Systems. Under
  its title is the vault's story in four steps (Deposit, Sealed, Unlock,
  Settled), at `#story`: they play by themselves while on screen, one
  recording of the app after another, and stop on the last; the tabs above
  start any step. It never holds the page's scroll. The story was on the home
  page until felt had a second vault; `/#story` forwards here.
- `quantum-vault/shrincs/index.html`: Liquid SHRINCS, from Blockstream
  Research. Its pictures are drawn in the vault's cells by the page's own
  script.
- The three vault pages share the home page's bar, footer and Tulip theme.
  Their paths are absolute
  (`/styles.css`, `/media/`). Each ends with the same independence note:
  felt is not associated with, endorsed, sponsored, reviewed or approved by
  Espresso Systems, Blockstream, the Liquid Network or SideSwap. Keep it on
  every vault page.
- `donate/index.html`: Donate, at `/donate`, linked from the footer of every
  page under felt. One card like the app's receive screen: the coin above it
  (Bitcoin, Monero, Ethereum, Solana), and for bitcoin a switch between
  On-chain, Lightning and Silent payment, in that order. Each QR code is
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
- `styles.css`: dark only, in the system font. Both pages use it.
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
  `search-72.mp4` and `search-80.mp4` are the app's "Opening the vault" screen
  at levels 72 and 80, cut from the highlights `search-levels` footage and made
  in the iPhone Simulator on a Mac: the first half second of level 72 is played
  four times slower, and level 80 is cut short. The page says so under them.
- Each vault page has a Nerd mode (also at `#nerd`). The home page's old
  links into it (`#how`, `#nerd` and the parts of Nerd mode), and `#story`,
  forward to the PQSB page before anything draws.
  - PQSB: every statement comes from Espresso's paper and repository at commit
    `4fac166`, linked beside each part. Their paper is not openly licensed, so
    quote it only in short passages, and ask Espresso before quoting more.
  - SHRINCS: every sentence in quotation marks is copied word for word from
    Blockstream Research's SHRINCS specification at commit `85e7794` and
    shrincs-cpp (both CC0), or from Jonas Nick's Delving Bitcoin post, and is
    linked under it. Headings use the specification's own terms. Lines in bold
    that start a felt note are felt's own words: they say where felt differs,
    including that felt's vault has no stateless half yet.
  - Check either against its sources before changing a word or a figure.
- Experiments: an index of names under "Experiments". Each one opens like an
  accordion, as many at once as you like, to show only its story, which ends
  with a card to the experiment's own page where it is explained in depth.
  Every experiment follows that pattern. The quantum vault is the first: its
  story is one picture of what both vaults have in common, drawn in cells by
  the page's script. The wallet (the Squared f) stands between Bitcoin PQSB's
  padlock of 79 cells and Liquid SHRINCS's tree, each on the same nine by
  nine field. A light carries the bitcoin into one vault and back, then into
  the other, and three words under the wallet follow it: Move in, Protected,
  Move back, the app's own. PQSB opens when its search finds the nine cells
  that fit; SHRINCS when the next leaf signs and its hash climbs to the key.
  Pointing at a vault, or tapping it, sends the bitcoin that way. It plays
  only while on screen and never holds the page's scroll; with Reduce Motion
  nothing travels, both vaults stand protected, and choosing one shows it
  opened.
  - An empty cell of this picture is drawn at 0.085, fainter than the site's
    other cells (0.14 to 0.16), so the tree's connectors stand clear of the
    field. The stylesheet and the script hold the same number.
  - The words under the picture name each vault's network and design, and
    say once that the Liquid vault holds L-BTC. The swap and the peg are for
    the Liquid SHRINCS page.
  - Its card, in words only, leads to How the vaults work.
  `#quantum-vault`, or a link to anything inside it, opens it. Under it the
  index goes on in three empty rows drawn in dots, each fainter than the
  last, to say more experiments are coming; the next one takes the first
  row's place. Footer parts marked
  `data-exp="<experiment id>"` join the footer only while that experiment is
  open, and fade in where they stand when first seen.
- `img/`: favicon, app icon (the Squared f) and `og.png`, the 1200 by 630 link
  preview: the icon on black, from `docs/brand/app-icon-dark.svg`, above the
  same experimental notice as the banner at the top of the page. Bump the
  `?v=` on its two meta tags when it changes, so link previews refresh.
- The Tulip theme: a small tulip fixed in the bottom left corner of the screen
  turns the whole site into the app's Tulip look and back. Every page stays as
  it is; its pictures change, as in the app. Every grid of cells is drawn as
  buds, a cell lit as found opens into a pink bloom, a connector that lights
  is a stem's green, the wallet's f and the felt mark are pink, the icon's
  grid is buds with its f in pink, and the experimental notice keeps its
  words without the white band. On the home page only,
  `media/tulip-field.mp4` plays as a field under the title, never behind the
  words or numbers below it.
  - Cells drawn as HTML elements get their shape from a mask in `styles.css`.
    Cells drawn in SVG are made with `window.feltCell` from `tulip.js`, which
    gives each one a rounded square, a bud or a bloom, and follows its class
    while the theme is on. So `tulip.js` loads before the pages' own scripts.
  - The choice is kept in `localStorage` (`felt-theme`) for the next page and
    the next visit, and each page's head sets the class before first paint.
    `#tulip` opens a page in the theme.
  - The other look opens out of the tulip in a soft circle (one view
    transition) and a tap part way turns it back; the keyboard and Reduce
    Motion get one short fade, and Reduce Motion shows the film's still. A
    reader already past the title stays where they were reading.
  - The recordings of the app are of its default look and stay as they are.
  - Nothing of the film is fetched until the tulip is reached for, or the
    theme is on.
  The film is a 1939 home movie of tulips from the Prelinger collection at the
  Internet Archive (item `Medicusc1939_5`, public domain), slowed to half speed
  and looped without a seam by `dev/tulip/make-website-loop.sh`. The versions
  it was chosen from are in `dev/prototypes/website-tulip`.
- `read-spend.py`: kept so links to it from the old guide still work.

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
