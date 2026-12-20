# XaliCrates

**XaliCrates** is a Folia-safe crates plugin for Paper and Folia servers. It supports serialized physical keys and virtual keys, animated crate openings, pity guarantees, win limits, luck boosts, XaliMenu GUIs, live browser editing at **[crate.xali.to](https://crate.xali.to)**, and one-command migration from other crate plugins.

**AI assistance:** We use AI to help write code, tests, and docs. A human carefully reviews and tests everything before release.

> [!WARNING]
> **0.x.x — Early Development:** XaliCrates is on `0.10.2` and in active development. Configs, commands, APIs, and saved data can change between minor updates. Back up your server and check the release notes or commit log before updating.

## Documentation

Read the full guides on the **[Xalitoria Wiki](https://wiki.xalitoria.com/xali-crates/)**, or browse the Markdown sources in [`wiki/`](wiki/):

- [Home](wiki/Home.md) — overview and quick start
- [Installation](wiki/Installation.md) — setup, databases, and optional plugin hooks
- [Configuration](wiki/Configuration.md) — `config.yml`, storage, holograms, luck boosts, and editor settings
- [Crates and Rewards](wiki/Crates-and-Rewards.md) — crate YAML files, weights, pity, win limits, rerolls, and lucky chests
- [Animations and Effects](wiki/Animations-and-Effects.md) — built-in and custom YAML opening animations, particles, and holograms
- [Web Editor and Migration](wiki/Web-Editor-and-Migration.md) — live editor at [crate.xali.to](https://crate.xali.to) and importing from CrazyCrates, ExcellentCrates, or SpecializedCrates
- [Commands and Permissions](wiki/Commands-and-Permissions.md) — player/staff commands and all `xalicrates.*` permission nodes
- [Placeholders](wiki/Placeholders.md) — PlaceholderAPI (`%xcrates_...%`) and message placeholders
- [Public API](wiki/Public-API.md) — `net.xalitoria.crates:api` (`0.10.2`, `MPL-2.0`)
- [Extensions](wiki/Extensions.md) — drop-in extension jars in `plugins/XaliCrates/extensions/`
- [Troubleshooting](wiki/Troubleshooting.md) — common fixes and diagnostics

## Features

- **Anti-dupe physical and virtual keys:** every physical key carries a unique database serial; players can claim, deposit, and send keys safely.
- **Rich reward rules:** weighted rolls, rarities, pity counters, per-player and global win caps, rerolls, fallback rewards, and mining lucky chests.
- **Custom animations and visuals:** 11 shipped animation styles, hologram support, ambient particles, and XaliMenu preview/history/keys GUIs.
- **Browser editor and importers:** edit crates visually at [crate.xali.to](https://crate.xali.to) (see [`editor/`](editor/README.md)) and migrate from other crate plugins.

## Requirements

- **Server:** Paper or Folia `26.2+` on **Java 25**.
- **Required plugin:** [XaliMenu](../menu/README.md).
- **Optional integrations:** PlaceholderAPI, XaliRedeem, Vault / VaultUnlocked, ItemsAdder, Nexo, HeadDatabase, DecentHolograms, CMI, HolographicDisplays, PacketEvents, ProtocolLib.

## Public API

Add `net.xalitoria.crates:api:0.10.2` as `compileOnly` (never shade it). See [Public API](wiki/Public-API.md).

## Building

From the workspace root (see [`../README.md`](../README.md)):

```console
user $ scripts/xali build crates --jar
```

The plugin jar is written to `build/libs/crates/`.

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`LICENSE`](LICENSE). The `api` module is licensed under the **Mozilla Public License Version 2.0** (`MPL-2.0`), see [`api/LICENSE`](api/LICENSE).
