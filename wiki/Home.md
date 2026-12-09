# XaliCrates Wiki

**XaliCrates** is a Folia-safe Paper crate plugin featuring serialized anti-dupe physical keys, virtual and shared keys, static/dynamic/entity/mining lucky-chest crates, built-in and custom YAML opening animations, post-roll Claim/Reroll with scaling costs, per-player and global win caps, permission-based luck multipliers, period leaderboards, customizable [XaliMenu](https://github.com/Xalitoria/xali-menu) player menus, [XaliRedeem](https://github.com/Xalitoria/xali-redeem) overflow storage, an in-game admin editor, a live [web editor](https://crate.xali.to), a pure Java/Bukkit public API with hot-reloadable code extensions, and built-in migrators from SpecializedCrates, CrazyCrates, and ExcellentCrates.

## Key Features

- **Anti-dupe physical and virtual keys**: Every physical key carries a unique database-backed serial that is spent atomically (`UPDATE ... WHERE state = 'ACTIVE'`). Copied, forged, or revoked keys are rejected and reported to staff. Supports physical, virtual, and shared/universal (`accepted-keys`) keys, plus optional ground-item protection (`invulnerable`, `no-despawn`, `void-rescue`).
- **Flexible crate types**: Static placed crates (blocks, entities, or Nexo/ItemsAdder single- and multi-block custom furniture), dynamic place-and-open crates, mining-spawned lucky chests, and multi-crates.
- **Rich reward engine**: Weighted pools, rarity tiers, guaranteed rewards, fallback rewards, repeat rolls, linked rewards, pre-filled shulker rewards, per-player (`max-wins`) and server-wide (`global-max-wins`) caps, permission luck multipliers, multi-reward `bonus-chances` (`OVERALL`, `CHAINED`, `INDEPENDENT`), and post-roll Claim/Reroll GUIs with linear or exponential cost scaling.
- **Animations and effects**: `instant` plus 11 shipped animations (`open-chest`, `roulette`, `csgo`, `slot-machine`, `match`, `choose`, `menu`, `enclose`, `discover`, `discover-eula`, `starburst`), custom stage-based 9-column grid animations (`STAGES`), dynamic in-place inventory titles, `PRE_OPEN` and `OPEN` effects, ambient particle animations, and multi-provider holograms.
- **Editors and migration**: Edit crates in-game with `/xalicrates editor`, visually in the live [web editor](https://crate.xali.to) over an end-to-end encrypted relay (`/xalicrates web` / `/xalicrates share`), or migrate existing setups from SpecializedCrates, CrazyCrates, and ExcellentCrates.
- **Developer extensibility**: Pure Java/Bukkit API (`net.xalitoria.crates`) with 15 Bukkit events and standalone extension jars (`plugins/XaliCrates/extensions/*.jar`) for custom animations, opening/ambient effects, and crate behaviors.

## Dependencies

| Plugin | Requirement | Purpose |
|---|---|---|
| **XaliMenu** (`0.8.0+`) | **Required** | Renders all player-facing menus (`xalicrates:crates`, `xalicrates:multi`, `xalicrates:preview`, `xalicrates:keys`, `xalicrates:history`). |
| **XaliRedeem** | Optional | Stores full-inventory overflow items (`full-inventory: REDEEM`), `redeem.mode: ALWAYS` rewards, and static vouchers. |
| **Vault** / **VaultUnlocked** | Optional | Economy costs for crate openings and rerolls (VaultUnlocked supports multi-currency economies). |
| **PlaceholderAPI** | Optional | Exposes `%xcrates_...%` placeholders and expands external placeholders in crate text, titles, items, and holograms. |
| **Nexo** / **ItemsAdder** | Optional | Custom items (`nexo:`, `itemsadder:`, `ia:`), title glyphs, custom blocks, and single/multi-block furniture crates. |
| **HeadDatabase** | Optional | Custom head items via `hdb:<id>` / `headdatabase:<id>`. |
| **DecentHolograms** / **CMI** / **HolographicDisplays** / **PacketEvents** / **ProtocolLib** | Optional | Crate hologram rendering (`holograms.provider: AUTO` picks the first installed provider, falling back to Paper's native `TextDisplay`). |

## Quick Start

1. Install **XaliMenu** (`0.8.0+`) and **XaliCrates** (`0.10.1`) on a Paper or Folia `26.x` server running Java `25`. See [Installation](Installation).
2. Start the server once to generate `config.yml`, `language/en-us.yml`, starter crate/animation files, and the shipped menus in `plugins/XaliCrates/menus/`.
3. Run `/xalicrates editor` in-game or `/xalicrates web` to open the live browser editor at [crate.xali.to](https://crate.xali.to) and customize your crates and rewards.
4. Look at a block (or Nexo/ItemsAdder furniture) and run `/xalicrates set <crate>` to place the crate in the world.
5. Give yourself a test key with `/xalicrates give <player> <crate> 1 physical` (or `virtual`) and right-click the placed crate, or run `/xalicrates` to open the virtual crates hub.

## Wiki Index

- **[Installation](Installation)** — Server requirements, plugin jar installation, optional hooks, SQLite/MariaDB/MySQL database setup, shipped XaliMenu files, and building from source.
- **[Configuration](Configuration)** — Complete reference for `config.yml`, `language/<lang>.yml`, `crates/<id>.yml`, `animations/<id>.yml`, and configuration validation (`/xalicrates errors`).
- **[Crates and Rewards](Crates-and-Rewards)** — Crate types, physical vs virtual and shared keys, ground-item protection, reward weights, win caps, luck multipliers, bonus chances, rerolls, XaliMenu/XaliRedeem integration, placed crates, holograms, lucky chests, and behaviors.
- **[Animations and Effects](Animations-and-Effects)** — Built-in animations, custom `animations/<id>.yml` presets and `STAGES` grids, in-place inventory titles, `PRE_OPEN`/`OPEN`/tier effects, ambient particles, and extension hooks.
- **[Web Editor and Migration](Web-Editor-and-Migration)** — Live web editor ([crate.xali.to](https://crate.xali.to)), encrypted relay vs direct HTTP, `/xalicrates share` & `/xalicrates edits` approval queue, non-editable in-game editor, and SpecializedCrates/CrazyCrates/ExcellentCrates migration.
- **[Commands and Permissions](Commands-and-Permissions)** — Every player and staff command, alias, flag, tab-completion rule, and permission node.
- **[Placeholders](Placeholders)** — PlaceholderAPI `%xcrates_...%` reference, built-in `{player_...}` and reward `Placeholderable` tokens, and language `SafeFiller` syntax.
- **[Public API](Public-API)** — Maven/Gradle dependency setup, `XaliCratesApi` methods, immutable snapshot models, all 15 Bukkit events, Kotlin and Java examples, and Folia thread-safety rules.
- **[Extensions](Extensions)** — Building and deploying standalone code extensions in `plugins/XaliCrates/extensions/*.jar` for custom animations, effects, ambient effects, behaviors, and listeners.
- **[Troubleshooting](Troubleshooting)** — Fixes for common issues with XaliMenu, physical key serials and overflow, holograms and custom furniture, web editor relay sessions, migration, and extension loading.
