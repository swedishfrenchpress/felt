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
- `quantum-vault/pqsb/index.html`: Bitcoin PQSB, from Espresso Systems.
- `quantum-vault/shrincs/index.html`: Liquid SHRINCS, from Blockstream
  Research, marked coming soon. Its pictures are drawn in the vault's cells
  by the page's own script.
- The three vault pages share the home page's bar, footer and Tulip theme;
  with the theme on, a title is all that shows. Their paths are absolute
  (`/styles.css`, `/media/`). Each ends with the same independence note:
  felt is not associated with, endorsed, sponsored, reviewed or approved by
  Espresso Systems, Blockstream, the Liquid Network or SideSwap. Keep it on
  every vault page.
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
  links into it (`#how`, `#nerd` and the parts of Nerd mode) forward to the
  PQSB page before anything draws.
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
  story is four steps (Deposit, Sealed, Unlock, Settled) that play by
  themselves while on screen, one recording after another, and stop on the
  last; the tabs above start any step. It never holds the page's scroll.
  Its card leads to How the vault works.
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
  turns the page into the app's Tulip look and back. On, only the hero shows,
  the icon's grid is buds with its f in pink, the experimental notice keeps its
  words without the white band, and `media/tulip-field.mp4` plays along the
  bottom. The other page opens out of the tulip in a soft circle (one view
  transition) and a tap part way turns it back; the keyboard and Reduce Motion
  get one short fade, and Reduce Motion shows the film's still. Leaving puts
  the page back where it was scrolled. `#tulip` opens the page in the theme.
  Nothing of it is fetched until the tulip is reached for.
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
