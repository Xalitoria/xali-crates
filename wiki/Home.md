# XaliCrates

XaliCrates is a crate plugin for Paper and Folia servers. Players open crates with **physical keys** (special items in their inventory) or **virtual keys** (a saved key count in the database) to win items, commands, and animations. You can build and edit crates in-game or in your browser at [crate.xali.to](https://crate.xali.to).

## Features

- **Anti-dupe keys** — Every physical key has a unique tracked ID. Copied, forged, or rolled-back keys stop working right away. You can also use virtual keys, shared keys, and dropped-item protection.
- **Four crate types** — Place permanent static crates in your world (blocks or Nexo/ItemsAdder furniture) or group them into multi-crates. You can also give players hand-opened dynamic crates or spawn lucky chests while they mine.
- **Flexible reward pools** — Control reward weights, rarity tiers, guaranteed prizes, fallback rewards, win limits, permission luck boosts, bonus rolls, and Claim/Reroll menus.
- **Animations and effects** — Use instant opens, 11 built-in animations (`csgo`, `roulette`, `slot-machine`, `starburst`, and more), custom frame-by-frame grid animations, ambient particles, and auto-detected holograms.
- **In-game and web editors** — Edit crates in-game with `/xalicrates editor` or in your browser with `/xalicrates web`. You can also import crates from SpecializedCrates, CrazyCrates, and ExcellentCrates.
- **Developer friendly** — Build addons with the pure Java/Bukkit API (`net.xalitoria.crates:api`, licensed under **MPL-2.0**), 15 Bukkit events, or drop-in extension jars in `plugins/XaliCrates/extensions/`.

## Requirements

| Plugin | Requirement | What It Adds |
|---|---|---|
| **[XaliMenu](https://wiki.xalitoria.com/xali-menu/)** (`0.8.0+`) | **Required** | Powers all player menus (`xalicrates:crates`, `xalicrates:multi`, `xalicrates:preview`, `xalicrates:keys`, `xalicrates:history`). XaliMenu also needs **PlaceholderAPI**. |
| **[XaliRedeem](https://wiki.xalitoria.com/xali-redeem/)** | Optional | Saves extra items when a player's inventory is full (`full-inventory: REDEEM`), sends redeem-only rewards, and grants vouchers. |
| **[Vault](https://www.spigotmc.org/resources/vault.34315/)** / **[VaultUnlocked](https://modrinth.com/plugin/vaultunlocked)** | Optional | Charges money to open crates and reroll prizes. VaultUnlocked adds multi-currency support. |
| **[PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI)** | Required by XaliMenu *(optional for XaliCrates itself)* | Adds `%xcrates_...%` placeholders and expands other plugins' placeholders in crate text, items, titles, and holograms. |
| **[Nexo](https://polymart.org/product/6901/nexo)** / **[ItemsAdder](https://www.spigotmc.io/resources/itemsadder.73355/)** | Optional | Adds custom items (`nexo:`, `itemsadder:`, `ia:`), title glyphs, custom blocks, and custom furniture crates. |
| **[HeadDatabase](https://www.spigotmc.org/resources/head-database.14280/)** | Optional | Adds custom player heads using `hdb:<id>` or `headdatabase:<id>`. |
| **[DecentHolograms](https://modrinth.com/plugin/decentholograms)** / **[CMI](https://www.spigotmc.org/resources/cmi-298-commands-insane-kits-portals-essentials-economy-mysql-sqlite-much-more.3742/)** / **[HolographicDisplays](https://github.com/filoghost/HolographicDisplays)** / **[PacketEvents](https://modrinth.com/plugin/packetevents)** / **[ProtocolLib](https://github.com/dmulloy2/ProtocolLib/releases)** | Optional | Displays floating text above placed crates. With `holograms.provider: AUTO`, XaliCrates picks the first installed plugin or falls back to Paper's built-in text displays. |

## Quick Start

1. Install **XaliMenu** (`0.8.0+`), **PlaceholderAPI** (required by XaliMenu), and **XaliCrates** (`0.10.2`) on Paper or Folia `26.2+` with Java `25`. See [Installation](Installation).
2. Start your server once so XaliCrates creates `config.yml`, starter crates, animations, and menus.
3. Create a crate file in `plugins/XaliCrates/crates/` (or build one with `/xalicrates editor` or `/xalicrates web`):

   **File:** `plugins/XaliCrates/crates/vote.yml`
   ```yaml
   # Enable or disable this crate without deleting the file
   enabled: true
   # Name shown in chat, holograms, and menus
   display-name: "&a&lVote Crate"
   # STATIC crates are placed in the world or opened via /xalicrates
   obtain: STATIC

   opening:
     # Rolling animation to play when opening
     animation: csgo
     # Send overflow items to /redeem if XaliRedeem is installed
     full-inventory: REDEEM

   rewards:
     diamonds:
       # Higher weight means a higher chance to win
       weight: 70.0
       display-item: { material: diamond, amount: 4, name: "&b4x Diamonds" }
       give-item: { enabled: true }
     emerald_block:
       weight: 30.0
       display-item: { material: emerald_block, amount: 2, name: "&a2x Emerald Blocks" }
       give-item: { enabled: true }
   ```

4. Reload the plugin, look at a chest or block to link the crate, and give a player a physical or virtual key:

   ```text
   /xalicrates reload
   /xalicrates set vote
   /xalicrates give Steve vote 1 physical
   /xalicrates give Steve vote 1 virtual
   ```

   **What you see in-game:**

   ```text
   Configuration reloaded: 3 crates, 11 animations.
   XALICRATES > Placed Vote Crate at 12, 65, -8.
   Gave Steve 1x Vote Crate physical key.
   Gave Steve 1x Vote Crate virtual key.
   ```

   *(A fresh install starts with 2 starter crates — `starter` and `all-crates` — so adding `vote.yml` brings the total to 3. Giving keys to yourself prints `Gave yourself 1x ...` instead.)*

## Documentation

| Page | Covers |
|---|---|
| [Installation](Installation) | Server requirements, optional plugins, database setup, default menus, and building from source. |
| [Configuration](Configuration) | Starter single-server and multi-server `config.yml` files, setting reference, language files, and `/xalicrates errors`. |
| [Crates and Rewards](Crates-and-Rewards) | Crate types, physical and virtual keys, win caps, luck boosts, bonus rolls, rerolls, holograms, and lucky chests. |
| [Animations and Effects](Animations-and-Effects) | Built-in animations, custom presets, `STAGES` grids, win effects, rarity tiers, and ambient particles. |
| [Web Editor and Migration](Web-Editor-and-Migration) | Browser editor ([crate.xali.to](https://crate.xali.to)), reverse-proxy setup, `/xalicrates share`, and plugin migrators. |
| [Commands and Permissions](Commands-and-Permissions) | Full command guide, examples, flags, permission nodes, and LuckPerms setup. |
| [Placeholders](Placeholders) | PlaceholderAPI `%xcrates_...%` tags, built-in player tags, reward placeholders, and language placeholders. |
| [Public API](Public-API) | Gradle and Maven setup, `XaliCratesApi`, snapshot models, 15 Bukkit events, Kotlin and Java examples, and Folia rules. |
| [Extensions](Extensions) | Drop-in extension jars in `plugins/XaliCrates/extensions/*.jar` for custom animations, effects, and crate behaviors. |
| [Troubleshooting](Troubleshooting) | Step-by-step fixes for menus, keys, holograms, custom furniture, the web editor, migration, and extensions. |

## External Resources

- **Web Editor**: [crate.xali.to](https://crate.xali.to) (hosted crate and animation editor)
- **GitHub**: [Xalitoria/xali-crates](https://github.com/Xalitoria/xali-crates) ([Releases](https://github.com/Xalitoria/xali-crates/releases), [Issues](https://github.com/Xalitoria/xali-crates/issues), [License](https://github.com/Xalitoria/xali-crates/blob/main/LICENSE))
- **Licensing**: The XaliCrates plugin is licensed under **GPL-3.0-or-later**. The public API (`net.xalitoria.crates:api`) is licensed under **MPL-2.0**.
- **Maven Repository**: [maven.xali.host/releases](https://maven.xali.host/releases) (`net.xalitoria.crates:api`)
- **Documentation**: [PaperMC Docs](https://docs.papermc.io/paper/), [Adventure MiniMessage](https://docs.advntr.dev/minimessage/format.html), [PlaceholderAPI Wiki](https://wiki.placeholderapi.com/), [Nexo Docs](https://docs.nexomc.com/), [ItemsAdder Docs](https://itemsadder.devs.beer/), [DecentHolograms](https://modrinth.com/plugin/decentholograms)
