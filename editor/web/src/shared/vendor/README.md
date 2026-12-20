# Vendored `editor-core` Libraries

This folder holds small third-party JavaScript libraries bundled directly inside `editor-core/web/src/vendor/`. Keeping them local lets the web editors enforce a strict `script-src 'self'` Content-Security-Policy, meaning the browser only runs scripts served from the editor itself and never fetches code from outside CDNs.

> [!NOTE]
> If you are reading this file inside `menu/editor/web/src/shared/vendor/` or `crates/editor/web/src/shared/vendor/`, treat it as a synced copy. The source of truth lives in `editor-core/web/src/vendor/` in the `xali` workspace. Edit there, then run `scripts/xali sync --editor-core` from the workspace root.

## `prism.js`

- **Upstream:** [Prism.js](https://prismjs.com/) `1.30.0` (`prism-core.min.js` + `prism-yaml.min.js`)
- **License:** MIT (Copyright (c) 2012 Lea Verou)
- **Wrapper:** Isolated ES module (`Prism.manual = true`, `disableWorkerMessageHandler = true`, zero `globalThis.Prism` mutation) so the same file runs cleanly in browsers and `node:test`.
- **Checksums (SHA-256):**
  - `prism-core.min.js`: `6caad316dd991f24f8004e0b9c19c055cb5829ff65e973fbee406f96d81b8e7e`
  - `prism-yaml.min.js`: `719c8e8b8c344dc9de510c729f65ba840b1502a0a8e7e25e2ad19ee715f65c02`
  - `editor-core/web/src/vendor/prism.js`: `9b66d38c549b3edda7dc35e0a3958dd41528f9f0b24535fd9fa832ba49022da7`
- **Update steps:** Copy `components/prism-core.min.js` and `components/prism-yaml.min.js` from an official `prismjs` release (for example, `npm pack prismjs@<ver>`) into the wrapper in `prism.js`. Update the hashes above, then run `scripts/xali sync --editor-core` and `node --test editor-core/web/test/` from the workspace root.

## `mixbox.js`

- **Upstream:** [Mixbox](https://scrtwpns.com/mixbox/) `2.0` (Secret Weapons) — realistic pigment-based color mixing used for Minecraft color gradients.
- **License:** Creative Commons Attribution-NonCommercial 4.0 (`CC BY-NC 4.0`, see the header in `mixbox.js`).
- **Checksum (SHA-256):**
  - `editor-core/web/src/vendor/mixbox.js`: `c8725227239c8af112bb9f929a8ae1fc6f3bcc93c2028a762d8975c842510873`
- **Update steps:** Replace `editor-core/web/src/vendor/mixbox.js` with the updated upstream file, refresh the SHA-256 hash above, then run `scripts/xali sync --editor-core` and `node --test editor-core/web/test/` from the workspace root.

> [!WARNING]
> **Non-commercial license:** Mixbox 2.0 is licensed under **CC BY-NC 4.0**, which allows non-commercial use only. If you create a commercial fork or commercial distribution of these editors, you must replace `mixbox.js` or purchase a commercial license from [Secret Weapons](https://scrtwpns.com/mixbox/).
