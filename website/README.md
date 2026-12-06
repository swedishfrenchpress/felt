# felt website

One static page for felt's research build: what it is, Espresso's quantum-safe
vault (PQSB), a two-part test guide, things to know, and an FAQ. No build step.

- `index.html`: the page. Download links are set in the `LINKS` object at the
  bottom. An empty link shows its button as "link coming soon".
- `styles.css`: light mode only. Display type is Archivo (condensed width) from
  Google Fonts, body text is the system font.
- `img/`: app icon, the vault guide's iOS simulator screenshots, pieces of the vault's screens (`vault-parts/`) and pictures of linked sites (`links/`).

## Deploy on Vercel

Live at <https://felt-quantum-vault.vercel.app>, from the Vercel project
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
