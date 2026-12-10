# Installation

This page covers server requirements, plugin installation, optional hooks, database setup, shipped XaliMenu files, and building from source.

## Requirements

| Requirement | Details |
|---|---|
| **Server platform** | [Paper](https://papermc.io/downloads/paper) or [Folia](https://papermc.io/software/folia) `26.x` (`api-version: 26.2`, `folia-supported: true`, `load: POSTWORLD`) |
| **Java runtime** | Java `25` |
| **Required plugin** | **[XaliMenu](https://wiki.xalitoria.com/xali-menu/)** `0.8.0` or newer (`load: BEFORE`) |

> [!IMPORTANT]
> XaliCrates requires **XaliMenu** (`0.8.0+`) to start. XaliMenu renders all player-facing menus (crates hub, multi-crates, reward previews, virtual keys, and history). Admin editor screens are Bukkit inventories built into XaliCrates.

## Plugin Installation

1. Download the `XaliCrates` Paper jar from [GitHub Releases](https://github.com/Xalitoria/xali-crates/releases) and ensure `XaliMenu` (`0.8.0+`) is present.
2. Copy both jars into `plugins/`.
3. Start the server. Paper downloads runtime libraries (`com.xalitoria.util:paper`, `com.xalitoria:database`, `Exposed`) automatically, and XaliCrates creates:
   - `plugins/XaliCrates/config.yml`
   - `plugins/XaliCrates/language/en-us.yml`
   - `plugins/XaliCrates/crates/` (starter crate configs when empty)
   - `plugins/XaliCrates/animations/` (11 editable animation files when `animations.write-defaults: true`)
   - `plugins/XaliCrates/menus/` (5 shipped XaliMenu `.conf` files when `menus.write-defaults: true`)
   - `plugins/XaliCrates/extensions/` (directory for optional code extension jars)
4. Run `/xalicrates errors` or check the console to verify startup.

## Optional Hooks

XaliCrates detects optional plugins automatically (`load: BEFORE`, `required: false`):

- **XaliRedeem**: Stores overflow items (`full-inventory: REDEEM`), delivers `redeem.mode: ALWAYS` rewards into `/redeem`, and grants static vouchers (`redeem.voucher`).
- **Vault** / **VaultUnlocked**: Charges economy costs for openings (`cost.amount`, `cost.currency`) and rerolls (`reroll.cost`, `reroll.currency`). VaultUnlocked supports multi-currency economies (including XaliEco).
- **PlaceholderAPI**: Registers `%xcrates_...%` and expands external placeholders in crate text, reward items, animation titles, and holograms.
- **Nexo** and **ItemsAdder**: Adds `nexo:<id>` and `itemsadder:<namespace>:<id>` (or `ia:<namespace>:<id>`) items, title glyphs (`<shift:N>`, font images), custom blocks, and single/multi-block furniture crates. Both may run together.
- **HeadDatabase**: Adds `hdb:<id>` / `headdatabase:<id>` player heads.
- **Hologram Providers**: `DecentHolograms`, `CMI`, `HolographicDisplays` (API 3), `packetevents`, or `ProtocolLib`. Falls back to Paper's native `TextDisplay` (`NATIVE`).

## Database Setup

XaliCrates stores placed crates, physical key serials, virtual key/crate balances, cooldowns, win caps, pending rewards, and opening history in a SQL database configured under `database` in `plugins/XaliCrates/config.yml`.

### SQLite (Default)

Requires no external server. Foreign keys are enabled automatically.

**File:** `plugins/XaliCrates/config.yml`
```yaml
database:
  type: sqlite
  table-prefix: xalicrates_
  sqlite:
    filename: xalicrates.db
```

### MariaDB / MySQL

Use MariaDB or MySQL to share virtual keys, key serial ledgers, win caps, and leaderboards across multiple servers.

**File:** `plugins/XaliCrates/config.yml`
```yaml
database:
  type: mariadb # Use "mariadb" for MariaDB, "mysql" for MySQL
  table-prefix: xalicrates_
  mysql:
    host: localhost
    port: 3306
    database: xalicrates
    username: xalicrates
    password: "strong-password"
    use-ssl: false
    pool-size: 10
```

> [!WARNING]
> Set `database.type: mariadb` when connecting to MariaDB (especially MariaDB 11+). The MySQL JDBC driver does not read MariaDB 11 metadata reliably. `table-prefix` accepts letters, digits, and underscores only.

## Shipped XaliMenu Menus

Default menus live in `plugins/XaliCrates/menus/` and register with XaliMenu under the `xalicrates:` namespace:

| File | Menu ID | Purpose | Required Args |
|---|---|---|---|
| `crates.conf` | `xalicrates:crates` | Virtual crates hub (`/xalicrates`) | None |
| `multi.conf` | `xalicrates:multi` | Multi-crate chooser | `["multi"]` |
| `preview.conf` | `xalicrates:preview` | Reward odds & preview (`/xalicrates preview <crate>`) | `["crate"]` |
| `keys.conf` | `xalicrates:keys` | Virtual key balance, claim, and deposit GUI (`/xkeys`) | None |
| `history.conf` | `xalicrates:history` | Personal opening history (`/xalicrates history`) | None |

> [!TIP]
> XaliCrates only writes missing menu files (`menus.write-defaults: true`) and never overwrites edits. Edit files directly (or via XaliMenu's web editor) and run `/xmenu reload`. Restore defaults with `/xalicrates menus reset [menu]` (existing files are backed up as `<name>.conf.bak`).

To point XaliCrates at a custom menu in `plugins/XaliMenu/menus/`, set the matching key under `menus:` in `config.yml` (e.g., `menus.crates: my-crates`).

> [!NOTE]
> Older versions wrote `crates.conf`, `crates-multi.conf`, `crates-preview.conf`, `crates-keys.conf`, and `crates-history.conf` into `plugins/XaliMenu/menus/`. Those files are ignored by default; see [Troubleshooting](Troubleshooting) if a startup notice mentions them.

## Building from Source

Requires Java `25`. The repository includes the Gradle `9.9.2` wrapper (Kotlin `2.4.21`).

```console
user $ git clone https://github.com/Xalitoria/xali-crates.git
user $ cd xali-crates
user $ ./gradlew :paper:shadowJar
user $ ./gradlew test
```

The shaded jar is written to `paper/build/libs/xali-crates-<version>-paper.jar`. To regenerate the web editor's `schema.json` after editing configuration models or KDoc comments:

```console
user $ ./gradlew :editor:schema
```

## See Also

- [Configuration](Configuration) — `config.yml` examples, key reference, and validation.
- [Crates and Rewards](Crates-and-Rewards) — Crate definitions, keys, rewards, and holograms.
- [Animations and Effects](Animations-and-Effects) — Built-in animations, `STAGES`, and effects.
