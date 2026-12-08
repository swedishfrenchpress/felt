# felt website

One static, dark page for felt: a bitcoin wallet with a quantum vault, shown
with the app's own drawings recorded from the app. No build step.

- `index.html`: the page.
- `styles.css`: dark only. The system font, and one small handwriting subset
  served from `fonts/`.
- `media/`: whole-screen recordings of the app cut from the highlights vault
  take (the highlights repo, project `felt`, made on the local test
  network). Block heights, block numbers and the `bcrt1` address are painted
  out, and the search shimmer is cut. Dropped frames are filled by motion
  interpolation to a steady 60 fps, the app plays 1.4 times faster than life,
  and each cut is a short crossfade. The
  hero's vault grid is not a clip: it is drawn and animated in code in
  `index.html`.
  Each clip has a poster frame; clips play while on screen and stay on their
  poster with Reduce Motion. `screen-espresso.mp4` is cut from the highlights
  Espresso take: the vault's "Checked by Espresso" and "Statistics for nerds",
  filled with Espresso's real listing for a mainnet vault.
  `search-72.mp4` and `search-80.mp4` are the app's "Opening the vault" screen
  at levels 72 and 80, cut from the highlights `search-levels` footage and made
  in the iPhone Simulator on a Mac: the first half second of level 72 is played
  four times slower, and level 80 is cut short. The page says so under them.
- "How the vault works" has a Nerd mode (also at `#nerd`). Every statement in it
  comes from Espresso's paper and repository at commit `4fac166`, linked beside
  each part. Check it against them before changing a word or a figure.
- `img/`: favicon, app icon (the Squared f) and `og.png`, the 1200 by 630 link
  preview: the icon on black, from `docs/brand/app-icon-dark.svg`, above the
  same experimental notice as the banner at the top of the page. Bump the
  `?v=` on its two meta tags when it changes, so link previews refresh.
- `fonts/caveat-note.woff2`: Caveat (SIL Open Font License), only the letters of
  the headline's handwritten "unaudited", preloaded so it never shifts.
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
