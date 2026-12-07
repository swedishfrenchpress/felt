# felt website

One static, dark page for felt: a bitcoin wallet with a quantum vault, shown
with the app's own drawings recorded from the app. No build step.

- `index.html`: the page. The TestFlight link is set in the `LINKS` object at
  the bottom. An empty link shows its button as "Link coming soon".
- `styles.css`: dark only, the system font only, no web fonts.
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
- `img/`: favicon, app icon (the Squared f) and `og.png`, the 1200 by 630 link
  preview: the icon alone on black, from `docs/brand/app-icon-dark.svg`.
- `fonts/caveat-note.woff2`: Caveat (SIL Open Font License), only the letters of
  the headline's handwritten "unaudited", preloaded so it never shifts.
- `read-spend.py`: kept so links to it from the old guide still work.

## Deploy on Vercel

Live at <https://feltwallet.com>, from the Vercel project
`felt-quantum-vault`. To publish changes from this folder:

```sh
vercel deploy --prod
```

To deploy on every push instead, connect the repository to that project in
Vercel and set **Root Directory** to `website`, framework preset **Other**,
with the build and output commands left empty.

## Preview locally

```sh
cd website && python3 -m http.server 8000
```
