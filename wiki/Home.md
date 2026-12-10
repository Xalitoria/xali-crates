# XaliCrates Wiki

XaliCrates is a Folia-safe crate plugin for Paper and Folia servers. It provides database-tracked physical keys, virtual and shared keys, world-placed crates, mining lucky chests, customizable opening animations, post-roll rerolls, permission luck multipliers, leaderboards, and a browser editor at [crate.xali.to](https://crate.xali.to).

## Features

- **Anti-dupe keys** — Physical keys carry unique database serials spent atomically (`UPDATE ... WHERE state = 'ACTIVE'`), plus virtual keys, shared `accepted-keys`, and dropped-item protection.
- **Crate types** — Static world crates (blocks, entities, or Nexo/ItemsAdder custom furniture), dynamic hand-opened crates, mining lucky chests, and multi-crates.
- **Reward engine** — Weighted pools, rarity tiers, guaranteed/fallback/linked rewards, win caps, permission luck multipliers, multi-reward `bonus-chances`, and post-roll Claim/Reroll GUIs.
- **Animations and effects** — `instant` plus 11 built-in animations (`csgo`, `roulette`, `slot-machine`, `starburst`, etc.), 9-column `STAGES` grids, ambient particles, and auto-detected holograms.
- **Editors and migration** — In-game editor (`/xalicrates editor`), encrypted browser editor (`/xalicrates web`), and migrators for SpecializedCrates, CrazyCrates, and ExcellentCrates.
- **Extensibility** — Pure Java/Bukkit API (`net.xalitoria.crates`) with 15 Bukkit events, plus standalone extension jars in `plugins/XaliCrates/extensions/*.jar`.

## Dependencies

| Plugin | Requirement | Purpose |
|---|---|---|
| **[XaliMenu](https://wiki.xalitoria.com/xali-menu/)** (`0.8.0+`) | **Required** | Renders all player menus (`xalicrates:crates`, `xalicrates:multi`, `xalicrates:preview`, `xalicrates:keys`, `xalicrates:history`). |
| **[XaliRedeem](https://wiki.xalitoria.com/xali-redeem/)** | Optional | Stores overflow items (`full-inventory: REDEEM`), `redeem.mode: ALWAYS` rewards, and static vouchers. |
| **[Vault](https://www.spigotmc.org/resources/vault.34315/)** / **[VaultUnlocked](https://modrinth.com/plugin/vaultunlocked)** | Optional | Economy costs for openings and rerolls (VaultUnlocked adds multi-currency support). |
| **[PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI)** | Optional | Registers `%xcrates_...%` and expands external placeholders in crate text, titles, items, and holograms. |
| **[Nexo](https://polymart.org/product/6901/nexo)** / **[ItemsAdder](https://www.spigotmc.org/resources/itemsadder.73355/)** | Optional | Custom items (`nexo:`, `itemsadder:`, `ia:`), title glyphs, custom blocks, and single/multi-block furniture crates. |
| **[HeadDatabase](https://www.spigotmc.org/resources/head-database.14280/)** | Optional | Custom player heads via `hdb:<id>` or `headdatabase:<id>`. |
| **[DecentHolograms](https://modrinth.com/plugin/decentholograms)** / **[CMI](https://www.spigotmc.org/resources/cmi-298-commands-insane-kits-portals-essentials-economy-mysql-sqlite-much-more.3742/)** / **[HolographicDisplays](https://github.com/filoghost/HolographicDisplays)** / **[PacketEvents](https://modrinth.com/plugin/packetevents)** / **[ProtocolLib](https://github.com/dmulloy2/ProtocolLib/releases)** | Optional | Crate holograms (`holograms.provider: AUTO` selects the first installed provider, or falls back to Paper's native `TextDisplay`). |

## Quick Start

1. Install **XaliMenu** (`0.8.0+`) and **XaliCrates** (`0.10.1`) on Paper or Folia `26.x` with Java `25`. See [Installation](Installation).
2. Start the server once to generate `config.yml`, starter crates, animations, and menus in `plugins/XaliCrates/menus/`.
3. Define a crate in YAML (or use `/xalicrates editor` / `/xalicrates web`):

**File:** `plugins/XaliCrates/crates/vote.yml`
```yaml
enabled: true
display-name: "&a&lVote Crate"
obtain: STATIC
opening:
  animation: csgo
  full-inventory: REDEEM
rewards:
  diamonds:
    weight: 70.0
    rarity: common
    display-item: { material: diamond, amount: 4, name: "&b4x Diamonds" }
    give-item: { enabled: true }
  emerald_block:
    weight: 30.0
    rarity: rare
    display-item: { material: emerald_block, amount: 2, name: "&a2x Emerald Blocks" }
    give-item: { enabled: true }
```

4. Reload, look at a block to bind the crate, and test with a physical or virtual key:

```text
/xalicrates reload
/xalicrates set vote
/xalicrates give Steve vote 1 physical
/xalicrates give Steve vote 1 virtual
```

## Documentation

| Page | Covers |
|---|---|
| [Installation](Installation) | Requirements, optional hooks, SQLite/MariaDB/MySQL setup, shipped menus, and building from source. |
| [Configuration](Configuration) | Single-server and multi-server `config.yml` examples, full key reference, language files, and `/xalicrates errors`. |
| [Crates and Rewards](Crates-and-Rewards) | Crate types, serialized keys, win caps, luck multipliers, bonus rolls, rerolls, holograms, and lucky chests. |
| [Animations and Effects](Animations-and-Effects) | Built-in animations, procedural presets, `STAGES` grids, `PRE_OPEN`/`OPEN` effects, and ambient particles. |
| [Web Editor and Migration](Web-Editor-and-Migration) | Browser editor ([crate.xali.to](https://crate.xali.to)), relay vs. direct HTTP, `/xalicrates share`, and plugin migrators. |
| [Commands and Permissions](Commands-and-Permissions) | Command reference, common examples, flags, permission nodes, and LuckPerms setup. |
| [Placeholders](Placeholders) | PlaceholderAPI `%xcrates_...%` reference, scoreboard/hologram examples, reward tokens, and `SafeFiller`. |
| [Public API](Public-API) | Gradle/Maven setup, `XaliCratesApi`, snapshot models, 15 Bukkit events, Kotlin/Java examples, and Folia rules. |
| [Extensions](Extensions) | Standalone jars in `plugins/XaliCrates/extensions/*.jar` for custom animations, effects, and behaviors. |
| [Troubleshooting](Troubleshooting) | Cause-and-fix recipes for menus, keys, holograms, furniture, web editor, migration, and extensions. |

## External Resources

- **Web Editor**: [crate.xali.to](https://crate.xali.to) (hosted live crate and animation editor)
- **GitHub**: [Xalitoria/xali-crates](https://github.com/Xalitoria/xali-crates) ([Releases](https://github.com/Xalitoria/xali-crates/releases), [Issues](https://github.com/Xalitoria/xali-crates/issues), [License](https://github.com/Xalitoria/xali-crates/blob/main/LICENSE))
- **Maven Repository**: [maven.xali.host/releases](https://maven.xali.host/releases) (`net.xalitoria.crates:api`)
- **Documentation**: [PaperMC Docs](https://docs.papermc.io/paper/), [Adventure MiniMessage](https://docs.advntr.dev/minimessage/format.html), [PlaceholderAPI Wiki](https://wiki.placeholderapi.com/), [Nexo Docs](https://docs.nexomc.com/), [ItemsAdder Docs](https://itemsadder.devs.beer/), [DecentHolograms](https://modrinth.com/plugin/decentholograms)
