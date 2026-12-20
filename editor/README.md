# XaliCrates editor

**The XaliCrates editor** is a zero-build static web editor hosted at <https://crate.xali.to> for editing `crates/<id>.yml` and `animations/<id>.yml` files visually in your browser. Every form field, numeric limit, default value, and inline help tip is generated straight from XaliCrates' Kotlin models (`web/schema.json`). It shares its Minecraft item renderer, font/glyph preview, asset loader, and encrypted relay engine with the XaliMenu editor through [`editor-core`](../../editor-core/README.md).

## Contents

- [Features](#features)
- [Using it](#using-it)
- [YAML subset](#yaml-subset)
- [Source layout](#source-layout)
- [Commands](#commands)
- [See also](#see-also)
- [License](#license)

## Features

- **Crates tab:** Edit general, opening, cooldown, economy, and multi-crate settings, crate and key items, live hologram previews, an interactive reward odds bar, individual rewards (including XaliRedeem modes and fallbacks), ambient and opening effects, rarity tiers, and lucky-chest rules—all with live Minecraft and Nexo/ItemsAdder icons.
- **Animations tab:**
  - **Built-in animations you can edit:** Tune the 10 procedural animation types (`CSGO`, `ROULETTE`, `SLOT_MACHINE`, `MATCH`, `CHOOSE`, `MENU`, `ENCLOSE`, `DISCOVER`, `DISCOVER_EULA`, and `OPEN_CHEST`) plus `starburst.yml` (a `STAGES` preset file), or duplicate any of them into a custom variant with one click.
  - **Custom grid editor (`STAGES`):** Paint a 9×N Minecraft chest grid by clicking or dragging symbols, pick fillers from a palette, reorder stages on a timeline, Shift+click to toggle winning slots, and preview the animation live with play/pause controls.
- **Raw YAML tab:** Edit the live YAML directly with Prism.js syntax highlighting (bold keys/keywords and inline MiniMessage, legacy, and placeholder tags) and a floating `#RRGGBB`/`#RGB` color picker on hover or cursor focus (`Alt+Shift+C`). Includes strict YAML validation, Copy, Download `.yml`, Revert, and Apply (Import `.yml` and Export `.yml` sit in the top bar).
- **Preferences and accessibility:** Click the gear icon (`⚙`) for opt-in cookie-backed themes (`system`, `dark`, `light`), contrast modes (`standard`, `colorblind`, `high`), and fonts (`mono`, `sans`), plus keyboard-navigable tabs and accessible dialogs.
- **Multi-version and pack support:** Automatically matches your connected server's Minecraft version—or pick any version from `1.8.9` to `26.4.1` manually—to render modern `1.21.4+` item definitions (including `1.21.6+` `oversized_in_gui` clipping), legacy item models, pack overlays, and Nexo/Oraxen/ItemsAdder glyphs and `<shift:N>` offsets.
- **Encrypted relay and direct HTTP:** Connect through `/xalicrates web` (short 12-character `#<code>` AES-256-GCM relay link), `/xalicrates share` (saves held in `/xalicrates edits` for admin approval), a direct HTTP endpoint (`editor.enabled: true`), or offline standalone mode.

## Using it

1. Run `/xalicrates web [crate] [auto-reload]` in-game or in the console (requires `xalicrates.admin.edit`).
2. Click the printed link (`https://crate.xali.to/#<code>`). Everything after `#` stays in your browser and is used to derive the end-to-end encryption key.
3. Edit crates or animations visually, then press `Ctrl+S` (or click **Save**) to validate and write changes back to your server. Unless you passed `auto-reload`, run `/xalicrates reload` to apply saved changes live.
4. Run `/xalicrates share [readonly] [crate]` to let someone else propose edits—every save waits in `/xalicrates edits` until an admin inspects and approves it.

**Hosting and relay:** By default, `config.yml` points `editor.relay.url` at `https://crate.xali.to/relay`, using the same Cloudflare Worker / Node.js relay as XaliMenu (`menu/relay/wrangler.toml` mounts both `menu.xali.to/relay/*` and `crate.xali.to/relay/*`; hosted Worker deployment is tracked in [`menu/PLAN.md`](../../menu/PLAN.md#web-editor-and-relay)). When using direct HTTP instead of the relay, note that XaliCrates defaults `editor.port` to **`8124`** (while XaliMenu uses `8123`) so both plugins can run on the same server. For static hosting, reverse-proxy setup, IP verification (`editor.verify-ip`, `editor.trust-proxy`, `editor.trust-cloudflare`), and self-hosting the relay, see [XaliMenu editor setup](../../menu/editor/README.md#setting-it-up) and [XaliMenu relay](../../menu/relay/README.md).

## YAML subset

`web/src/yaml.js` is a dependency-free, fail-closed YAML parser and writer built for XaliCrates files.

- **Supported:** Nested maps, lists, single-line `[]`/`{}` lists and maps, multi-line text blocks (`|` and `>` with `-`/`+` newline trimming), single- and double-quoted strings, decimal/hex/octal numbers, booleans, nulls, `---`/`...` document markers, and `#` comments.
- **Rejected on purpose:** Tab indentation, duplicate keys, unsafe JavaScript property names (like `__proto__`), YAML anchors/aliases/tags, multi-line `[]`/`{}` blocks, inline nested lists (`- - 1`), and whole numbers larger than ~9 quadrillion (`±(2^53 - 1)`—wrap those in quotes).

## Source layout

Inside `crates/editor/web/src`:

| File(s) | Responsibility |
|---|---|
| `boot.js`, `app.js`, `shell.js` | Startup entry point, main coordinator, and top bar/tabs/banners/problems drawer UI. |
| `store.js`, `drafts.js`, `saveQueue.js`, `overwriteGuards.js` | Document state with per-document undo/redo, `localStorage` draft recovery, ordered server save/delete queue, and overwrite-confirmation guards. |
| `connection.js`, `source.js`, `relay.js` | Server handshake, direct HTTP vs encrypted relay sources (`xalicrates:session:v1` / `xc1`), and resource-pack loading. |
| `schema.js`, `form.js`, `suggestions.js`, `check.js`, `yaml.js` | Loads `schema.json`, renders schema forms with live Minecraft text previews, provides contextual tab-completion, validates files client-side, and parses/writes YAML. |
| `renderer.js` | Bridge to `editor-core` for Minecraft assets, resource packs, item icons, fonts, tooltips, and Nexo/Oraxen/ItemsAdder glyphs. |
| `cratesTab.js`, `animationsTab.js`, `animationHelpers.js`, `animationViews.js`, `rawTab.js`, `packTab.js` | The four editor tabs and animation grid helpers/views. |
| `shared/` | Shared editor engine synced from `editor-core` via `scripts/xali sync --editor-core` (do not edit directly here). |

## Commands

```console
user $ ./gradlew :crates:editor:schema
user $ ./gradlew :crates:editor:test
user $ node --test crates/editor/web/test/
```

## See also

- [XaliCrates](../README.md) — plugin setup, commands, and configuration
- [XaliMenu editor](../../menu/editor/README.md) — shared hosting, reverse proxy, and IP verification guide
- [XaliMenu relay](../../menu/relay/README.md) — Cloudflare Worker and self-hosted Node.js relay
- [Shared editor-core](../../editor-core/README.md) — common rendering and relay engine

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`LICENSE`](../LICENSE). Bundled third-party files in `web/src/shared/vendor/` keep their own licenses—see [`web/src/shared/vendor/README.md`](web/src/shared/vendor/README.md).
