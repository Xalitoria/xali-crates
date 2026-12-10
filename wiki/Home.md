# XaliCrates Wiki

XaliCrates is a Folia-safe crate plugin for Paper and Folia servers. It provides database-tracked physical keys, virtual and shared keys, world-placed crates, mining lucky chests, customizable opening animations, post-roll rerolls, permission luck multipliers, leaderboards, and a browser editor at [crate.xali.to](https://crate.xali.to).

## Features

- **Anti-dupe physical and virtual keys**: Each physical key carries a unique database serial spent atomically (`UPDATE ... WHERE state = 'ACTIVE'`). Copied, forged, and revoked keys are rejected and reported to staff. Supports virtual keys, shared keys (`accepted-keys`), and dropped-item protection (`invulnerable`, `no-despawn`, `void-rescue`).
- **Crate types**: Static placed crates (blocks, entities, or Nexo/ItemsAdder single- and multi-block custom furniture), dynamic place-and-open crates, mining lucky chests, and multi-crates.
- **Reward engine**: Weighted pools, rarity tiers, guaranteed rewards, fallback rewards, repeat rolls, linked rewards, pre-filled shulker rewards, per-player (`max-wins`) and global (`global-max-wins`) win caps, permission luck multipliers, multi-reward `bonus-chances` (`OVERALL`, `CHAINED`, `INDEPENDENT`), and post-roll Claim/Reroll GUIs with linear or exponential cost scaling.
- **Animations and effects**: `instant` plus 11 editable animations (`open-chest`, `roulette`, `csgo`, `slot-machine`, `match`, `choose`, `menu`, `enclose`, `discover`, `discover-eula`, `starburst`), 9-column `STAGES` grid animations, in-place inventory titles, `PRE_OPEN` and `OPEN` effects, ambient particles, and multi-provider holograms.
- **Editors and migration**: In-game editor (`/xalicrates editor`), encrypted-relay web editor (`/xalicrates web`, `/xalicrates share`), and built-in migrators for SpecializedCrates, CrazyCrates, and ExcellentCrates.
- **Extensibility**: Pure Java/Bukkit API (`net.xalitoria.crates`) with 15 Bukkit events, plus standalone extension jars in `plugins/XaliCrates/extensions/*.jar`.

## Dependencies

| Plugin | Requirement | Purpose |
|---|---|---|
| **XaliMenu** (`0.8.0+`) | **Required** | Renders all player menus (`xalicrates:crates`, `xalicrates:multi`, `xalicrates:preview`, `xalicrates:keys`, `xalicrates:history`). |
| **XaliRedeem** | Optional | Stores overflow items (`full-inventory: REDEEM`), `redeem.mode: ALWAYS` rewards, and static vouchers. |
| **Vault** / **VaultUnlocked** | Optional | Economy costs for openings and rerolls (VaultUnlocked adds multi-currency support). |
| **PlaceholderAPI** | Optional | Registers `%xcrates_...%` and expands external placeholders in crate text, titles, items, and holograms. |
| **Nexo** / **ItemsAdder** | Optional | Custom items (`nexo:`, `itemsadder:`, `ia:`), title glyphs, custom blocks, and single/multi-block furniture crates. |
| **HeadDatabase** | Optional | Custom player heads via `hdb:<id>` or `headdatabase:<id>`. |
| **DecentHolograms** / **CMI** / **HolographicDisplays** / **PacketEvents** / **ProtocolLib** | Optional | Crate holograms (`holograms.provider: AUTO` selects the first installed provider, or falls back to Paper's native `TextDisplay`). |

## Quick Start

1. Install **XaliMenu** (`0.8.0+`) and **XaliCrates** (`0.10.1`) on Paper or Folia `26.x` with Java `25`. See [Installation](Installation).
2. Start the server once to generate `config.yml`, `language/en-us.yml`, starter crates and animations, and the menus in `plugins/XaliCrates/menus/`.
3. Edit crates in-game with `/xalicrates editor` or in a browser with `/xalicrates web`.
4. Look at a block or Nexo/ItemsAdder furniture and place a crate:
   ```text
   /xalicrates set <crate>
   ```
5. Issue a test key and open the crate:
   ```text
   /xalicrates give <player> <crate> 1 physical
   ```
   Use `virtual` instead of `physical` to test opening via `/xalicrates`.

## Contents

- **[Installation](Installation)** — Requirements, installation, optional hooks, SQLite/MariaDB/MySQL setup, shipped menus, and building from source.
- **[Configuration](Configuration)** — Single-server and multi-server `config.yml` examples, full key reference, language files, and `/xalicrates errors`.
- **[Crates and Rewards](Crates-and-Rewards)** — Crate types, keys, ground-item protection, items, weights, win caps, luck, bonus rolls, rerolls, menus, holograms, lucky chests, and behaviors.
- **[Animations and Effects](Animations-and-Effects)** — Built-in animations, procedural presets, `STAGES` grids, in-place titles, `PRE_OPEN`/`OPEN`/tier effects, ambient particles, and extension presets.
- **[Web Editor and Migration](Web-Editor-and-Migration)** — Live web editor ([crate.xali.to](https://crate.xali.to)), relay vs direct HTTP, `/xalicrates share` & `/xalicrates edits`, in-game editor, and plugin migrators.
- **[Commands and Permissions](Commands-and-Permissions)** — Command reference, common examples, flags, permission nodes, and LuckPerms setup.
- **[Placeholders](Placeholders)** — PlaceholderAPI `%xcrates_...%` reference, usage examples, built-in `{player_...}` tokens, reward tokens, and `SafeFiller`.
- **[Public API](Public-API)** — Gradle/Maven setup, `XaliCratesApi` methods, snapshot models, 15 Bukkit events, Kotlin/Java examples, and Folia rules.
- **[Extensions](Extensions)** — Standalone extension jars in `plugins/XaliCrates/extensions/*.jar` for custom animations, effects, behaviors, and listeners.
- **[Troubleshooting](Troubleshooting)** — Cause and fix entries for menus, keys, holograms, furniture, web editor, migration, and extensions.
