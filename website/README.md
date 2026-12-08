# felt website

One static, dark page for felt: an experimental bitcoin wallet for Bitcoin
designers and developers, not safe for secure storage. Its first experiment, a
quantum vault, is shown with recordings from the app. No build step.

- `index.html`: the page.
- `styles.css`: dark only, in the system font.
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
- "How the vault works" has a Nerd mode (also at `#nerd`, which opens the
  vault's box). Every statement in it comes from Espresso's paper and
  repository at commit `4fac166`, linked beside each part. Check it against them
  before changing a word or a figure.
- Experiments: each experiment is a closed box under "Experiments" that opens
  to reveal its story. The quantum vault is the first; its box holds the scroll
  story and "How the vault works", and a link to anything inside it opens it.
  Footer parts marked `data-exp="<experiment id>"` join the footer only while
  that experiment's box is open, and fade in where they stand when first seen.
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

Live at <https://feltwallet.com>, from the Vercel project
`felt-quantum-vault`, which is connected to this repository with **Root
Directory** set to `website`. A push to any branch builds a preview; merging to
`main` publishes. Do not run `vercel deploy` from inside this folder: it fails,
because the project already looks for `website` under it.

Bump the `?v=` number on `styles.css` in `index.html` whenever the styles
change.

## Preview locally

```sh
cd website && python3 -m http.server 8000
```
