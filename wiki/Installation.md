# Installation

This page covers server requirements, installing XaliCrates and its dependencies, configuring database storage, managing the shipped XaliMenu files, and building from source.

## Requirements

| Requirement | Version / Details |
|---|---|
| **Server platform** | Paper or Folia `26.x` (`api-version: 26.2`, `folia-supported: true`, `load: POSTWORLD`) |
| **Java runtime** | Java `25` |
| **Required plugin** | **XaliMenu** `0.8.0` or newer (required; `load: BEFORE`) |

> [!IMPORTANT]
> XaliCrates requires **XaliMenu** (`0.8.0+`) to start because XaliMenu renders all player-facing menus (crates hub, multi-crates, reward previews, virtual keys, and opening history). Admin crate editor screens remain hardcoded Bukkit inventories owned by XaliCrates.

## Installing the Plugin

1. Download the latest `XaliCrates` Paper jar from [GitHub Releases](https://github.com/Xalitoria/xali-crates/releases) and ensure `XaliMenu` (`0.8.0+`) is also installed.
2. Place both jars into your server's `plugins/` directory.
3. Start the server. On first start, Paper downloads XaliCrates' runtime library dependencies (`com.xalitoria.util:paper`, `com.xalitoria:database`, `Exposed`) automatically, and XaliCrates generates:
   - `plugins/XaliCrates/config.yml`
   - `plugins/XaliCrates/language/en-us.yml`
   - `plugins/XaliCrates/crates/` (starter crate configs when empty)
   - `plugins/XaliCrates/animations/` (11 default editable animation files when `animations.write-defaults: true`)
   - `plugins/XaliCrates/menus/` (5 shipped XaliMenu `.conf` menus when `menus.write-defaults: true`)
   - `plugins/XaliCrates/extensions/` (directory for optional code extension jars)
4. Check the console or run `/xalicrates errors` to verify everything loaded cleanly.

## Optional Hooks

XaliCrates detects optional plugins automatically at startup (`load: BEFORE`, `required: false`). No extra bridge plugins are needed:

- **XaliRedeem**: Stores overflow items when `full-inventory: REDEEM`, handles `redeem.mode: ALWAYS` rewards as dynamic pending rewards, and grants configured static vouchers (`redeem.voucher`).
- **Vault** / **VaultUnlocked**: Enables economy opening costs (`cost.amount`, `cost.currency`) and reroll costs (`reroll.cost`, `reroll.currency`). VaultUnlocked adds multi-currency support (including XaliEco currencies).
- **PlaceholderAPI**: Registers the `%xcrates_...%` expansion and expands third-party placeholders in crate text, reward items, animation titles, and holograms.
- **Nexo** and **ItemsAdder**: Adds `nexo:<id>` and `itemsadder:<namespace>:<id>` (or `ia:<namespace>:<id>`) custom items, title glyphs (`<shift:N>`, font images), custom blocks, and single/multi-block furniture crates. Both can run simultaneously on the same server.
- **HeadDatabase**: Adds `hdb:<id>` / `headdatabase:<id>` custom player heads.
- **Hologram Providers**: `DecentHolograms`, `CMI`, `HolographicDisplays` (API 3), `packetevents`, or `ProtocolLib`. If none are installed, XaliCrates uses Paper's native `TextDisplay` entities (`NATIVE`).

## Database Setup

XaliCrates stores placed crate locations, serialized physical key ledgers, virtual key and crate balances, per-player/per-location cooldowns, per-player and global reward win caps, pending deferred rewards, and opening history in a SQL database configured under `database` in `plugins/XaliCrates/config.yml`.

### SQLite (Default)

No external server is required. SQLite runs out of the box with foreign keys enabled:

```yaml
database:
  type: sqlite
  table-prefix: xalicrates_
  sqlite:
    filename: xalicrates.db
```

### MariaDB / MySQL

For multi-server networks or high-concurrency servers sharing virtual keys, physical key serial ledgers, and leaderboards, use MariaDB or MySQL:

```yaml
database:
  type: mariadb # Use "mariadb" for MariaDB servers, "mysql" for MySQL servers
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
> Always set `database.type: mariadb` when connecting to MariaDB (especially MariaDB 11+). The MySQL JDBC driver cannot read MariaDB 11 metadata reliably. Table prefixes may only contain letters, digits, and underscores.

## Shipped XaliMenu Menus

XaliCrates keeps its default player menus inside `plugins/XaliCrates/menus/` and registers that directory with XaliMenu under the namespace `xalicrates`:

| File | Menu ID | Purpose | Required Args |
|---|---|---|---|
| `crates.conf` | `xalicrates:crates` | Virtual crates hub (`/xalicrates`) | None |
| `multi.conf` | `xalicrates:multi` | Multi-crate chooser opened from placed multi-crates | `["multi"]` |
| `preview.conf` | `xalicrates:preview` | Reward odds & preview menu (`/xalicrates preview <crate>`) | `["crate"]` |
| `keys.conf` | `xalicrates:keys` | Virtual key balance, claim, and deposit GUI (`/xkeys`) | None |
| `history.conf` | `xalicrates:history` | Personal recent crate openings (`/xalicrates history`) | None |

> [!TIP]
> XaliCrates writes a shipped menu only when its file is missing (`menus.write-defaults: true`) and never overwrites a file you have edited. Edit any file directly (or through XaliMenu's web editor) and run `/xmenu reload`. To restore defaults at any time, run `/xalicrates menus reset [menu]` — your previous file is kept beside it as `<name>.conf.bak`.

To use a custom menu from `plugins/XaliMenu/menus/`, point the corresponding key under `menus:` in `config.yml` (such as `menus.crates: my-crates`) to your menu's name or namespaced ID.

> [!NOTE]
> Earlier versions wrote menus into `plugins/XaliMenu/menus/` (`crates.conf`, `crates-multi.conf`, `crates-preview.conf`, `crates-keys.conf`, `crates-history.conf`). Those files are no longer used by default; XaliCrates logs a notice if any remain so you can delete them or point `config.yml` at them explicitly.

## Building from Source

XaliCrates uses Gradle `9.9.2` (via wrapper), Kotlin `2.4.21`, and Java `25`.

```console
user $ git clone https://github.com/Xalitoria/xali-crates.git
user $ cd xali-crates
user $ ./gradlew :paper:shadowJar
```

If you are building inside the multi-repo Xali workspace, run from the workspace root:

```console
user $ ./gradlew :crates:paper:shadowJar
user $ ./gradlew :crates:test
```

The shaded plugin jar is written to `build/libs/` (or `build/libs/crates/` in the workspace). To regenerate the web editor's `schema.json` after modifying configuration models or KDoc comments:

```console
user $ ./gradlew :crates:editor:schema
```

## Next Steps

- Review every global setting in [Configuration](Configuration).
- Design crates, keys, and reward pools in [Crates and Rewards](Crates-and-Rewards).
- Customize opening animations and visual effects in [Animations and Effects](Animations-and-Effects).
