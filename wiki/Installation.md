# Installation

This page shows how to install XaliCrates, connect optional plugins, pick a database, customize default menus, and build from source.

## Requirements

| Requirement | Details |
|---|---|
| **Server platform** | [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) `26.2+` |
| **Java runtime** | Java `25` |
| **Required plugins** | **[XaliMenu](https://wiki.xalitoria.com/xali-menu/)** `0.8.0` or newer, plus **[PlaceholderAPI](https://hangar.papermc.io/HelpChat/PlaceholderAPI)** (required by XaliMenu) |

> [!IMPORTANT]
> XaliCrates needs **XaliMenu** (`0.8.0+`) to start, and XaliMenu itself requires **PlaceholderAPI**. XaliMenu renders all player menus (crates hub, multi-crates, reward previews, virtual keys, and history). Admin editor menus are built into XaliCrates.

## Plugin Installation

1. Download the `XaliCrates` Paper jar from [GitHub Releases](https://github.com/Xalitoria/xali-crates/releases), along with `XaliMenu` (`0.8.0+`) and `PlaceholderAPI`.
2. Put all three jars into your server's `plugins/` folder.
3. Start the server. Paper downloads required runtime libraries automatically, and XaliCrates creates these files and folders:
   - `plugins/XaliCrates/config.yml` — global settings
   - `plugins/XaliCrates/language/en-us.yml` — chat and menu messages
   - `plugins/XaliCrates/crates/` — starter crate files (created when empty)
   - `plugins/XaliCrates/animations/` — 11 editable animation files
   - `plugins/XaliCrates/menus/` — 5 default XaliMenu `.conf` files
   - `plugins/XaliCrates/extensions/` — folder for optional code extensions
4. Run `/xalicrates errors` or check the console to make sure everything loaded cleanly.

## Optional Hooks

XaliCrates detects optional plugins automatically when installed:

- **[XaliRedeem](https://wiki.xalitoria.com/xali-redeem/)**: Saves overflow items (`full-inventory: REDEEM`), sends redeem-only rewards (`redeem.mode: ALWAYS`) to `/redeem`, and grants static vouchers (`redeem.voucher`).
- **Vault / VaultUnlocked**: Charges money to open crates (`cost.amount`, `cost.currency`) and reroll rewards (`reroll.cost`, `reroll.currency`). VaultUnlocked supports multiple currencies, including XaliEco.
- **PlaceholderAPI**: Optional for XaliCrates itself, though already required by XaliMenu. Registers `%xcrates_...%` placeholders and expands other plugins' placeholders in crate names, reward items, animation titles, and holograms.
- **Nexo and ItemsAdder**: Adds `nexo:<id>`, `itemsadder:<namespace>:<id>`, and `ia:<namespace>:<id>` items, custom title glyphs, custom blocks, and single- or multi-block furniture crates. Both plugins can run together.
- **HeadDatabase**: Adds custom player heads using `hdb:<id>` or `headdatabase:<id>`.
- **Hologram plugins**: Works with DecentHolograms, CMI, HolographicDisplays (API 3), PacketEvents, and ProtocolLib. If none are installed, XaliCrates uses Paper's built-in text displays (`NATIVE`).

## Database Setup

XaliCrates saves placed crates, physical key IDs, virtual balances, cooldowns, win limits, pending rewards, and opening history in a database configured under `database` in `plugins/XaliCrates/config.yml`.

> [!NOTE]
> Restart the server after changing `database` settings so XaliCrates reconnects cleanly. `table-prefix` can only contain letters, numbers, and underscores.

### SQLite (Default)

Best for single servers. No external database is needed.

**File:** `plugins/XaliCrates/config.yml`
```yaml
database:
  # Local file database (best for single servers)
  type: sqlite
  # Prefix added to every table name
  table-prefix: xalicrates_
  sqlite:
    # Stored inside plugins/XaliCrates/
    filename: xalicrates.db
```

### MariaDB / MySQL

Best for multi-server networks that share virtual keys, physical key tracking, win limits, and leaderboards.

**File:** `plugins/XaliCrates/config.yml`
```yaml
database:
  # Always use "mariadb" for MariaDB (especially MariaDB 11+), or "mysql" for MySQL
  type: mariadb
  table-prefix: xalicrates_
  mysql:
    host: localhost
    port: 3306
    database: xalicrates
    username: xalicrates
    password: "strong-password"
    # Enable TLS encryption if your database requires it
    use-ssl: false
    # Max simultaneous database connections
    pool-size: 10
```

> [!WARNING]
> Always set `database.type: mariadb` when connecting to MariaDB (especially MariaDB 11+). Using `mysql` with MariaDB 11 can cause startup errors.

## Shipped XaliMenu Menus

XaliCrates writes its default menus into `plugins/XaliCrates/menus/` and registers them with XaliMenu under the `xalicrates:` namespace:

| File | Menu ID | Purpose | Required Args |
|---|---|---|---|
| `crates.conf` | `xalicrates:crates` | Virtual crates hub (`/xalicrates`) | None |
| `multi.conf` | `xalicrates:multi` | Multi-crate picker | `["multi"]` |
| `preview.conf` | `xalicrates:preview` | Reward odds and preview (`/xalicrates preview <crate>`) | `["crate"]` |
| `keys.conf` | `xalicrates:keys` | Virtual key balance, claim, and deposit menu (`/xkeys`) | None |
| `history.conf` | `xalicrates:history` | Personal opening history (`/xalicrates history`) | None |

> [!TIP]
> XaliCrates only creates missing menu files (`menus.write-defaults: true`) and never overwrites your edits. Edit them in place (or in XaliMenu's web editor) and run `/xmenu reload`. To restore defaults, run `/xalicrates menus reset [menu]` — your edited copy is saved as `<name>.conf.bak`.

To use your own menu from `plugins/XaliMenu/menus/`, change the matching menu ID under `menus:` in `config.yml` (for example, `menus.crates: my-crates`).

> [!NOTE]
> Older versions placed `crates.conf`, `crates-multi.conf`, `crates-preview.conf`, `crates-keys.conf`, and `crates-history.conf` inside `plugins/XaliMenu/menus/`. XaliCrates ignores those old files now. See [Troubleshooting](Troubleshooting) if a startup message mentions them.

## Building from Source

You need Java `25`. The repository includes the Gradle wrapper.

```bash
git clone https://github.com/Xalitoria/xali-crates.git
cd xali-crates
./gradlew :paper:shadowJar
./gradlew test
```

The built plugin jar is saved to `build/libs/xali-crates-<version>-paper.jar`. To rebuild the web editor's `schema.json` after changing config models:

```bash
./gradlew :editor:schema
```

## See Also

- [Configuration](Configuration) — Starter configs, full setting reference, and validation.
- [Crates and Rewards](Crates-and-Rewards) — Crate types, keys, rewards, rerolls, and holograms.
- [Animations and Effects](Animations-and-Effects) — Built-in animations, `STAGES` grids, and effects.
