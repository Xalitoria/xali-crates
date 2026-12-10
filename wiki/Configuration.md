# Configuration

Configuration files are stored in `plugins/XaliCrates/`. Missing files are generated with defaults on startup; existing files are never overwritten unless saved via an editor or toggle command.

## File Layout

| Path | Purpose |
|---|---|
| `plugins/XaliCrates/config.yml` | Global settings (`database`, `keys`, `crates`, `lucky-chest`, `virtual`, `menus`, `redeem`, `holograms`, `particles`, `history`, `luck`, `animations`, `editor`). |
| `plugins/XaliCrates/language/<lang>.yml` | Player and staff messages using named `SafeFiller` placeholders (default: `en-us.yml`). |
| `plugins/XaliCrates/crates/<id>.yml` | One YAML file per crate or multi-crate. The lowercased filename without `.yml` is the crate ID. |
| `plugins/XaliCrates/animations/<id>.yml` | Editable animation presets (`STAGES`, procedural engines, or `EXTENSION`). |
| `plugins/XaliCrates/menus/*.conf` | Shipped XaliMenu definitions (`xalicrates:*` namespace). |
| `plugins/XaliCrates/extensions/*.jar` | Standalone code extensions. See [Extensions](Extensions). |

> [!NOTE]
> Durations use human-readable strings parsed by `parseDuration`, such as `3s`, `30m`, `1h 30m`, or `0s` (disabled).

---

## Config Examples

### Single-Server Setup (SQLite)

Typical single-server configuration with SQLite, physical-first keys, ground-item protection, XaliRedeem overflow, luck multipliers, and the encrypted web editor relay.

**File:** `plugins/XaliCrates/config.yml`
```yaml
debug: false
language: "en-us"

database:
  type: sqlite
  table-prefix: xalicrates_
  sqlite:
    filename: xalicrates.db

keys:
  source: PHYSICAL_FIRST
  physical-location: INVENTORY
  shift-click-open-all: true
  shift-click-confirm: true
  max-shift-click-opening: 64
  virtual-on-full-inventory: true
  alert-staff: true
  allow-key-sending: true
  protection:
    invulnerable: true
    no-despawn: true
    void-rescue: true

crates:
  required-slots: 1
  full-inventory: REDEEM
  push-back: true
  confirm-open: false
  confirm-timeout: "3s"
  keep-block-consistent: true

redeem:
  enabled: true
  overflow-title: "&d%crate% &7Overflow: &f%reward%"
  overflow-description:
    - "&7Your inventory was full while opening &d%crate%&7."
  notify-player: true

holograms:
  provider: AUTO
  offset: 0.0
  view-range: 32.0
  refresh-ticks: 20

particles:
  enabled: true
  view-distance: 25.0
  tick-interval: 2

history:
  enabled: true
  max-per-player: 500
  time-zone: "UTC"
  week-starts-on: "MONDAY"
  top-refresh: "60s"
  top-size: 50

luck:
  - permission: "crates.luck.vip"
    multiplier: 1.5
    priority: 10
    rarities: ["rare", "epic", "mythic"]
  - permission: "crates.luck.mvp"
    multiplier: 2.0
    priority: 20
    rarities: []

editor:
  enabled: false
  session-minutes: 60
  verify-ip: admin
```

### Multi-Server Setup (MariaDB)

Shared MariaDB configuration for networks syncing virtual keys, physical key serials, win caps, and leaderboards across servers.

**File:** `plugins/XaliCrates/config.yml`
```yaml
debug: false
language: "en-us"

database:
  type: mariadb
  table-prefix: xalicrates_
  mysql:
    host: "10.0.0.15"
    port: 3306
    database: "xalicrates"
    username: "xalicrates"
    password: "replace-with-strong-password"
    use-ssl: true
    pool-size: 10

keys:
  source: VIRTUAL_FIRST
  physical-location: INVENTORY
  require-pdc-tag: true
  accept-untracked: false
  shift-click-open-all: true
  shift-click-confirm: true
  max-shift-click-opening: 100
  virtual-on-full-inventory: true
  alert-staff: true
  on-invalid-commands:
    - "kick {player} Invalid crate key ({type}: {serial})"
  allow-key-sending: true

virtual:
  require-virtual-crate-and-key: false
  allow-key-deposit: true

holograms:
  provider: PACKETEVENTS
  offset: 0.0
  view-range: 32.0
  refresh-ticks: 20

history:
  enabled: true
  max-per-player: 500
  time-zone: "America/New_York"
  week-starts-on: "SUNDAY"
  top-refresh: "60s"
  top-size: 50

editor:
  enabled: false
  session-minutes: 60
  verify-ip: admin
  pack-url: "https://cdn.example.com/server-pack.zip"
  relay:
    url: "https://crate.xali.to/relay"
    trust-ip: true
```

---

## `config.yml` Reference

### Top-Level Settings

| Key | Type | Default | Description |
|---|---|---|---|
| `debug` | Boolean | `false` | Enables verbose debug logging. Also controlled via `/xalicrates debug [on\|off]`. |
| `language` | String | `"en-us"` | Language file loaded from `plugins/XaliCrates/language/<language>.yml`. |

### `database`

| Key | Type | Default | Description |
|---|---|---|---|
| `database.type` | String | `"sqlite"` | Backend: `sqlite`, `mariadb`, or `mysql`. |
| `database.table-prefix` | String | `"xalicrates_"` | Table name prefix (letters, digits, underscores only). |
| `database.sqlite.filename` | String | `"xalicrates.db"` | SQLite file path inside `plugins/XaliCrates/`. |
| `database.mysql.host` | String | `"localhost"` | MariaDB / MySQL host. |
| `database.mysql.port` | Int | `3306` | MariaDB / MySQL port. |
| `database.mysql.database` | String | `"xalicrates"` | Database name. |
| `database.mysql.username` | String | `"root"` | Database username. |
| `database.mysql.password` | String | `""` | Database password. |
| `database.mysql.use-ssl` | Boolean | `false` | Enables TLS/SSL connections. |
| `database.mysql.pool-size` | Int | `10` | Maximum HikariCP pool size. |

### `keys`

| Key | Type | Default | Description |
|---|---|---|---|
| `keys.source` | Enum | `PHYSICAL_FIRST` | Key types accepted and spending order: `PHYSICAL_FIRST`, `VIRTUAL_FIRST`, `PHYSICAL_ONLY`, `VIRTUAL_ONLY`. Overridable per crate (`key.source`). Legacy `keys.prioritize-physical: false` maps to `VIRTUAL_FIRST`. |
| `keys.physical-location` | Enum | `INVENTORY` | Required slot for physical keys: `INVENTORY`, `EITHER_HAND`, or `MAIN_HAND`. Overridable per crate (`key.physical-location`). |
| `keys.require-pdc-tag` | Boolean | `true` | Require the `xalicrates:key` PDC tag on physical keys. Disable only temporarily for keys migrated from another plugin (disables copy protection). |
| `keys.require-lore` | Boolean | `true` | Require matching lore when `keys.require-pdc-tag: false`. |
| `keys.require-enchants` | Boolean | `false` | Require matching enchantments when `keys.require-pdc-tag: false`. |
| `keys.shift-click-open-all` | Boolean | `true` | Allow shift-right-clicking a static crate to bulk-open keys. |
| `keys.shift-click-confirm` | Boolean | `true` | Require a second shift-right-click within `crates.confirm-timeout` showing the key count before bulk-opening. |
| `keys.max-shift-click-opening` | Int (`>= 1`) | `100` | Max keys spent per shift-right-click bulk open. |
| `keys.virtual-on-full-inventory` | Boolean | `true` | Physical keys do not stack. When `true`, overflow keys convert to virtual keys; when `false`, they follow `crates.full-inventory`. |
| `keys.accept-untracked` | Boolean | `false` | Accept legacy PDC-tagged keys without a database serial. Every copy works while enabled; disable once old keys are consumed. |
| `keys.use-in-creative` | Boolean | `false` | Allow Creative-mode players to spend physical keys (`xalicrates.admin` is always allowed). |
| `keys.alert-staff` | Boolean | `true` | Notify online staff with `xalicrates.alerts` when a copied, forged, or revoked key is used. |
| `keys.on-invalid-commands` | List\<String\> | `[]` | Console commands run on invalid key rejection. Tokens: `{player}`, `{uuid}`, `{crate}`, `{serial}`, `{type}` (`copied`, `forged`, `revoked`). |
| `keys.allow-left-click-interaction` | Boolean | `false` | Allow left-clicking a crate to open instead of previewing. |
| `keys.allow-key-sending` | Boolean | `true` | Allow virtual key transfers via `/xalicrates keys send`. |
| `keys.protection.invulnerable` | Boolean | `false` | Protect dropped physical keys (including inside shulkers/bundles) from lava, fire, explosions, cactus, lightning, and mob pickup. Overridable via `key.protection`. |
| `keys.protection.no-despawn` | Boolean | `false` | Prevent dropped physical keys from despawning. Overridable via `key.protection`. |
| `keys.protection.void-rescue` | Boolean | `false` | Rescue physical keys below world min-Y to the lowest safe floor, or atomically convert serialized keys to virtual keys when no floor exists. Overridable via `key.protection`. |

### `crates`

| Key | Type | Default | Description |
|---|---|---|---|
| `crates.open-in-hand` | Boolean | `true` | Allow opening physical crate items by right-clicking air. |
| `crates.sneak-for-open-in-hand` | Boolean | `true` | Require sneaking to open a crate item in hand. |
| `crates.required-slots` | Int (`0..36`) | `1` | Empty slots required when `full-inventory` is `DENY`. |
| `crates.full-inventory` | Enum | `REDEEM` | Overflow behavior: `DENY` (refuse open), `DROP` (drop at feet), or `REDEEM` (store in XaliRedeem when installed). |
| `crates.explosions-destroy-dynamic` | Boolean | `true` | Allow explosions to destroy dynamic crates. |
| `crates.push-back` | Boolean | `true` | Push players back from a placed crate on failed key/permission/cooldown checks. |
| `crates.push-back-sound` | SoundConfig | `entity.villager.no` (`volume: 1.0`, `pitch: 1.0`) | Sound played on push-back. |
| `crates.place-creative` | Boolean | `true` | Allow placing physical crate items in Creative mode. |
| `crates.open-creative` | Boolean | `true` | Allow opening crates in Creative mode. |
| `crates.place-effect` | Boolean | `true` | Play placement effects when placing a crate. |
| `crates.confirm-open` | Boolean | `false` | Require a second click within `crates.confirm-timeout` to confirm opening. |
| `crates.confirm-timeout` | Duration | `"3s"` | Confirmation window for `confirm-open` and `keys.shift-click-confirm`. |
| `crates.keep-block-consistent` | Boolean | `true` | Restore placed vanilla crate blocks on chunk load (never overwrites Nexo/ItemsAdder furniture, custom blocks, or custom player heads). |
| `crates.max-concurrent-openings` | Int (`>= 1`) | `1000` | Server-wide limit on simultaneous active crate animations. |
| `crates.title-fade-in` | Duration | `"0s"` | Fade-in duration for `TITLE`/`SUBTITLE` actions. |
| `crates.title-stay` | Duration | `"4s"` | Stay duration for `TITLE`/`SUBTITLE` actions. |
| `crates.title-fade-out` | Duration | `"1s"` | Fade-out duration for `TITLE`/`SUBTITLE` actions. |
| `crates.protection.invulnerable` | Boolean | `false` | Protect dropped physical crate items from damage and mob pickup. Overridable via `crate-protection`. |
| `crates.protection.no-despawn` | Boolean | `false` | Prevent dropped physical crate items from despawning. Overridable via `crate-protection`. |
| `crates.protection.void-rescue` | Boolean | `false` | Rescue dropped physical crate items from the void (or credit virtual crate balance when no floor exists). Overridable via `crate-protection`. |

### `lucky-chest`

| Key | Type | Default | Description |
|---|---|---|---|
| `lucky-chest.allow-creative` | Boolean | `false` | Allow lucky chests to spawn in Creative mode. |
| `lucky-chest.allow-placed-blocks` | Boolean | `false` | Allow player-placed blocks to trigger lucky chests when mined. |
| `lucky-chest.despawn-after` | Duration | `"0s"` | Despawn timer for unopened lucky chests (`0s` = never). Overridable per crate. |
| `lucky-chest.give-item-instead` | Boolean | `false` | Give a physical crate item instead of spawning a world block. Overridable per crate. |

### `virtual`, `menus`, and `redeem`

| Key | Type | Default | Description |
|---|---|---|---|
| `virtual.require-virtual-crate-and-key` | Boolean | `false` | Require both a virtual crate and a key to open virtually. |
| `virtual.allow-key-deposit` | Boolean | `true` | Allow depositing physical keys into virtual storage via `/xalicrates deposit`. |
| `menus.write-defaults` | Boolean | `true` | Write missing shipped `.conf` menus into `plugins/XaliCrates/menus/` on startup. |
| `menus.crates` | String | `"xalicrates:crates"` | Menu opened by `/xalicrates`. Must declare no `args`. |
| `menus.multi` | String | `"xalicrates:multi"` | Menu opened for placed multi-crates (receives multi-crate ID as arg 0). |
| `menus.preview` | String | `"xalicrates:preview"` | Default reward preview menu (receives crate ID as arg 0). |
| `menus.keys` | String | `"xalicrates:keys"` | Menu opened by `/xkeys`. |
| `menus.history` | String | `"xalicrates:history"` | Menu opened by `/xalicrates history`. |
| `redeem.enabled` | Boolean | `true` | Enable XaliRedeem integration when installed. |
| `redeem.overflow-title` | String | `"&d%crate% &7Overflow: &f%reward%"` | Title shown in `/redeem` for overflow items. |
| `redeem.overflow-description` | List\<String\> | `["&7Your inventory was full while opening &d%crate%&7."]` | Description lines shown in `/redeem` for overflow items. |
| `redeem.notify-player` | Boolean | `true` | Notify the player when overflow items are stored in XaliRedeem. |

### `holograms`, `particles`, `history`, and `luck`

| Key | Type | Default | Description |
|---|---|---|---|
| `holograms.provider` | Enum | `AUTO` | Provider: `AUTO`, `DECENTHOLOGRAMS`, `CMI`, `HOLOGRAPHICDISPLAYS`, `PACKETEVENTS`, `PROTOCOLLIB`, or `NATIVE`. `AUTO` checks in that exact order. |
| `holograms.offset` | Double | `0.0` | Global vertical Y-offset added to all crate holograms. |
| `holograms.view-range` | Float (`> 0`) | `32.0` | View distance in blocks for `PACKETEVENTS`, `PROTOCOLLIB`, and `NATIVE` holograms. |
| `holograms.refresh-ticks` | Int (`1..1200`) | `20` | Placeholder and viewer refresh interval in ticks for packet and native holograms. |
| `particles.enabled` | Boolean | `true` | Global toggle for ambient crate particles (`/xalicrates particles [on\|off]`). |
| `particles.view-distance` | Double (`>= 0`) | `25.0` | Max distance in blocks for ambient particles. |
| `particles.tick-interval` | Int (`>= 1`) | `2` | Ticks between ambient particle/effect updates. |
| `history.enabled` | Boolean | `true` | Record openings in SQL for history menus and leaderboards. |
| `history.max-per-player` | Int (`>= 0`) | `500` | Max history rows kept per player (`0` = unlimited). |
| `history.time-zone` | String | `"UTC"` | IANA time zone for calendar period boundaries (`day`, `week`, `month`, `year`). |
| `history.week-starts-on` | String | `"MONDAY"` | First day of the week for `week` leaderboards (`MONDAY`–`SUNDAY`). |
| `history.top-refresh` | Duration | `"60s"` | Minimum cache refresh interval for leaderboard snapshots. |
| `history.top-size` | Int | `50` | Number of ranked entries cached per snapshot. |
| `luck` | List\<LuckMultiplier\> | `[]` | Permission weight multipliers (`permission`, `multiplier: 1.0`, `priority: 0`, `rarities: []`). Highest matching `priority` wins; empty `rarities` applies to all rewards. |

### `animations` and `editor`

| Key | Type | Default | Description |
|---|---|---|---|
| `animations.write-defaults` | Boolean | `true` | Seed missing shipped animation files in `plugins/XaliCrates/animations/` on startup. |
| `animations.<engine>` | Object | *(see [Animations and Effects](Animations-and-Effects))* | Fallback defaults for `open-chest`, `roulette`, `csgo`, `slot-machine`, `match`, `choose`, `menu`, `enclose`, `discover`. |
| `editor.enabled` | Boolean | `false` | Enable the local direct HTTP server alongside the encrypted relay. |
| `editor.host` | String | `"127.0.0.1"` | Bind address for direct HTTP mode. |
| `editor.port` | Int (`1..65535`) | `8124` | Port for direct HTTP mode. |
| `editor.public-url` | String | `""` | Public base URL advertised by `/xalicrates web` when `editor.enabled: true`. |
| `editor.site` | String | `"https://crate.xali.to"` | Web editor frontend URL. |
| `editor.session-minutes` | Int (`>= 1`) | `60` | Session lifetime in minutes for `/xalicrates web` and `/xalicrates share`. |
| `editor.verify-ip` | Enum | `admin` | Save IP policy: `admin` (creator or any online `xalicrates.admin.edit`), `owner` (creator IP only), or `off`. |
| `editor.trust-proxy` | Boolean | `false` | Read client IP from `X-Forwarded-For` behind a reverse proxy. |
| `editor.trust-cloudflare` | Boolean | `false` | Read client IP from `CF-Connecting-IP` behind Cloudflare. |
| `editor.pack` | String | `""` | Path to a local resource pack `.zip` served to the web editor. |
| `editor.pack-url` | String | `""` | Public resource pack URL passed to the web editor. |
| `editor.relay.url` | String | `"https://crate.xali.to/relay"` | Outbound encrypted relay endpoint. |
| `editor.relay.token` | String | `""` | Optional Bearer token for self-hosted relay servers. |
| `editor.relay.trust-ip` | Boolean | `true` | Trust the client IP header forwarded by the relay when enforcing `editor.verify-ip`. |

---

## `language/<lang>.yml`

Messages are stored in `plugins/XaliCrates/language/<language>.yml` (default `en-us.yml`) across 10 sections: `commands`, `crate`, `keys`, `lucky`, `admin`, `editor`, `tools`, `migrate`, `extensions`, and `words` (`day`, `days`, `hour`, `hours`, `minute`, `minutes`, `second`, `seconds`, `separator`).

Each entry uses named `SafeFiller` placeholders listed in the `@YamlComment` directly above the key. See [Placeholders](Placeholders#language-file-placeholders-safefiller).

> [!IMPORTANT]
> Up to version `0.7`, messages used positional tokens (`{0}`, `{1}`) and combined key/crate keys. Positional tokens are no longer expanded, and `gave-all`, `took-all`, and `nothing-to-take*` are split into `-keys` and `-crates` keys. When upgrading from `0.7` or older, rename the old language file and run `/xalicrates reload` to generate a fresh file.

---

## `crates/<id>.yml` and `animations/<id>.yml`

- `crates/<id>.yml` defines a crate or multi-crate (`enabled`, `display-name`, `permission`, `obtain`, `display`, `crate-item`, `crate-protection`, `key`, `cost`, `cooldown`, `opening`, `reroll`, `hologram`, `ambient`, `effects`, `tiers`, `lucky-chest`, `menus`, `multi-crate`, `behaviors`, `rewards`). See [Crates and Rewards](Crates-and-Rewards).
- `animations/<id>.yml` defines a procedural engine (`CSGO`, `ROULETTE`, `SLOT_MACHINE`, `MATCH`, `CHOOSE`, `MENU`, `ENCLOSE`, `DISCOVER`, `DISCOVER_EULA`, `OPEN_CHEST`), a 9-column `STAGES` grid, or an `EXTENSION` preset. See [Animations and Effects](Animations-and-Effects).

---

## Validation (`/xalicrates errors`)

XaliCrates validates all files on startup and `/xalicrates reload`:

- **Errors** prevent a broken crate or animation from loading. On `/xalicrates reload`, the previous valid version remains active in memory.
- **Warnings** allow loading while flagging configuration issues:
  - Unknown or misspelled keys (reported one per file at a time).
  - Invalid materials, enchantments, item flags, sounds, particles, entity types, or custom items whose plugin is not enabled.
  - Missing `tiers` entry for a reward `rarity`, leftover `item.nbt` fields from migration, rewards inside a multi-crate, or empty hologram animation `prefixes`.
  - A `STATIC` crate with no key, cost, cooldown, or permission.
  - Invalid durations or numbers in `config.yml`, or security warnings when `keys.accept-untracked: true` or `keys.require-pdc-tag: false`.

Run `/xalicrates errors` for all issues or `/xalicrates info <crate>` for a single crate.

> [!WARNING]
> Saving a crate through `/xalicrates editor`, `/xalicrates web`, or `/xalicrates enable|disable` rewrites the file cleanly: **YAML comments in that file are removed**, and the prior file is backed up as `<id>.yml.bak`.
