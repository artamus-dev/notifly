# Notifly landing page

Static HTML, CSS and a small interactive payment example. No build, packages, analytics or external font requests. All sample payment data is synthetic. Fonts and the mark are reused from Notifly's existing brand assets.

Open `index.html` directly, or from the repository root run:

```sh
python -m http.server 4173 --bind 127.0.0.1 --directory codex-static
```

Then visit <http://127.0.0.1:4173>. Publish the contents of this directory with any static host.

Check the demo with `node --test codex-static/demo.test.cjs` from the repository root. The page's content remains readable without JavaScript; confirmation and reset are progressively enhanced.

Product facts were checked against the local capture source, README, PRODUCT.md and draft privacy policy. Recheck pre-release, Play Store and sync status before publishing. The privacy link points to the project's draft policy, not a finalized published policy.
