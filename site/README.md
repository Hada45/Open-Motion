# Open Motion Website (`openmotionapp.my.id`)

Source for the official **Open Motion** landing page hosted on Cloudflare Workers at [https://openmotionapp.my.id](https://openmotionapp.my.id).

## Files

- `index.html` — Single-page landing site (ID / EN toggle, automatic latest GitHub release download links for Android & Windows, secondary link to the browser edition, Community & SignPath Foundation links).
- `logo.png` — Official Open Motion icon served at `/logo.png` and `/favicon.ico`.
- `worker.js` — Cloudflare Worker entrypoint serving `index.html` and `logo.png`.
- `wrangler.jsonc` — Cloudflare Workers configuration for `open-motion-website`.

> Note: The standalone browser/web editor hosted at [https://hada45.github.io/Open-Motion/](https://hada45.github.io/Open-Motion/) is deployed via GitHub Pages from the [`web`](https://github.com/Hada45/Open-Motion/tree/web) branch.
