# Configuration

All configuration files live inside `plugins/XaliCrates/`. Missing files are generated on startup, and existing files are never overwritten unless you save changes through an editor or toggle command.

## File Layout

| Path | Purpose |
|---|---|
| `plugins/XaliCrates/config.yml` | Global settings for databases, keys, crates, menus, holograms, particles, leaderboards, luck, and the web editor. |
| `plugins/XaliCrates/language/<lang>.yml` | Customizable player and staff messages (default: `en-us.yml`). |
| `plugins/XaliCrates/crates/<id>.yml` | One YAML file per crate or multi-crate. The lowercase filename without `.yml` is the crate ID. |
| `plugins/XaliCrates/animations/<id>.yml` | Editable animation files (`STAGES`, procedural engines, or `EXTENSION`). |
| `plugins/XaliCrates/menus/*.conf` | Default XaliMenu layouts (`xalicrates:*` namespace). |
| `plugins/XaliCrates/extensions/*.jar` | Optional drop-in code extensions. See [Extensions](Extensions). |

> [!NOTE]
> Durations use readable text like `3s`, `30m`, `1h 30m`, or `0s` (disabled).

## Config Examples

### Single Server (SQLite)

A ready-to-use setup for a single server using SQLite, physical-first keys, dropped-key protection, XaliRedeem overflow, luck boosts, and the encrypted web editor relay.

**File:** `plugins/XaliCrates/config.yml`
```yaml
# Print extra troubleshooting details to console
debug: false
# Loads plugins/XaliCrates/language/en-us.yml
language: "en-us"

database:
  type: sqlite
  table-prefix: xalicrates_
  sqlite:
    filename: xalicrates.db

keys:
  # Try physical keys first, then virtual keys
  source: PHYSICAL_FIRST
  # Accept physical keys from anywhere in the player's inventory
  physical-location: INVENTORY
  # Let players shift-right-click a crate to open many keys at once
  shift-click-open-all: true
  # Ask for a second shift-right-click before bulk opening
  shift-click-confirm: true
  max-shift-click-opening: 64
  # Convert overflow physical keys into virtual keys when inventory is full
  virtual-on-full-inventory: true
  # Alert online staff if someone tries a copied or forged key
  alert-staff: true
  # Allow /xalicrates keys send
  allow-key-sending: true
  protection:
    # Protect dropped keys from fire, lava, explosions, and mob pickup
    invulnerable: true
    no-despawn: true
    void-rescue: true

crates:
  required-slots: 1
  # Send overflow rewards to /redeem when XaliRedeem is installed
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
  # Applies to PACKETEVENTS and PROTOCOLLIB holograms only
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
  # VIPs get 1.5x weight on rare, epic, and mythic rewards
  - permission: "crates.luck.vip"
    multiplier: 1.5
    priority: 10
    rarities: ["rare", "epic", "mythic"]
  # MVPs override VIPs (higher priority) with 2x weight on all rewards
  - permission: "crates.luck.mvp"
    multiplier: 2.0
    priority: 20
    rarities: []

editor:
  # Keep false to use the encrypted relay with no open ports
  enabled: false
  session-minutes: 60
  verify-ip: admin
```

### Multi-Server Network (MariaDB)

A shared MariaDB setup that syncs virtual keys, physical key IDs, win limits, and leaderboards across multiple servers.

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
  # Spend virtual keys before physical keys
  source: VIRTUAL_FIRST
  physical-location: INVENTORY
  require-pdc-tag: true
  accept-untracked: false
  shift-click-open-all: true
  shift-click-confirm: true
  max-shift-click-opening: 100
  virtual-on-full-inventory: true
  alert-staff: true
  # Optional console commands run when a copied, forged, or revoked key is rejected
  on-invalid-commands:
    - "kick {player} Invalid crate key ({type}: {serial})"
  allow-key-sending: true

virtual:
  require-virtual-crate-and-key: false
  allow-key-deposit: true

holograms:
  # PacketEvents renders per-player placeholders on crate holograms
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
  # Optional resource pack URL so the web editor renders custom textures
  pack-url: "https://cdn.example.com/server-pack.zip"
  relay:
    url: "https://crate.xali.to/relay"
    trust-ip: true
```

## General and Database Settings

### Top-Level Settings

| Key | Type | Default | Description |
|---|---|---|---|
| `debug` | Boolean | `false` | Turns on extra debug messages in console. Also toggled with `/xalicrates debug [on\|off]`. |
| `language` | Text | `"en-us"` | Language file loaded from `plugins/XaliCrates/language/<language>.yml`. |

### Database (`database`)

| Key | Type | Default | Description |
|---|---|---|---|
| `database.type` | Text | `"sqlite"` | Storage backend: `sqlite`, `mariadb`, or `mysql`. |
| `database.table-prefix` | Text | `"xalicrates_"` | Prefix for table names (letters, digits, and underscores only). |
| `database.sqlite.filename` | Text | `"xalicrates.db"` | SQLite file path inside `plugins/XaliCrates/`. |
| `database.mysql.host` | Text | `"localhost"` | MariaDB or MySQL server address. |
| `database.mysql.port` | Number | `3306` | MariaDB or MySQL port. |
| `database.mysql.database` | Text | `"xalicrates"` | Database name. |
| `database.mysql.username` | Text | `"root"` | Database username. |
| `database.mysql.password` | Text | `""` | Database password. |
| `database.mysql.use-ssl` | Boolean | `false` | Encrypts the database connection with TLS/SSL. |
| `database.mysql.pool-size` | Number | `10` | Maximum number of pooled database connections. |

## Key Settings (`keys`)

### Key Usage and Bulk Opening

| Key | Type | Default | Description |
|---|---|---|---|
| `keys.source` | Mode | `PHYSICAL_FIRST` | Which key types work and which spend first: `PHYSICAL_FIRST`, `VIRTUAL_FIRST`, `PHYSICAL_ONLY`, or `VIRTUAL_ONLY`. Can be overridden per crate (`key.source`). |
| `keys.physical-location` | Mode | `INVENTORY` | Where a physical key must be held: `INVENTORY`, `EITHER_HAND`, or `MAIN_HAND`. Can be overridden per crate (`key.physical-location`). |
| `keys.shift-click-open-all` | Boolean | `true` | Allows shift-right-clicking a static crate to open multiple keys at once. |
| `keys.shift-click-confirm` | Boolean | `true` | Requires a second shift-right-click within `crates.confirm-timeout` before bulk opening. |
| `keys.max-shift-click-opening` | Number (`>= 1`) | `100` | Maximum keys spent in one shift-right-click bulk open. |
| `keys.virtual-on-full-inventory` | Boolean | `true` | Physical keys do not stack. When `true`, extra physical keys become virtual keys; when `false`, they follow `crates.full-inventory`. |
| `keys.use-in-creative` | Boolean | `false` | Lets Creative-mode players spend physical keys (`xalicrates.admin` always bypasses this). |
| `keys.allow-left-click-interaction` | Boolean | `false` | Leaves left-clicking a **non-crate block** while holding a physical key uncanceled (for example, so players can break blocks). Left-clicking a placed crate always previews rewards and never opens it. |
| `keys.allow-key-sending` | Boolean | `true` | Lets players send virtual keys using `/xalicrates keys send`. |

### Key Verification and Anti-Dupe

| Key | Type | Default | Description |
|---|---|---|---|
| `keys.require-pdc-tag` | Boolean | `true` | Requires XaliCrates' hidden item tag (`xalicrates:key`) on physical keys. Disable temporarily only for keys migrated from another plugin (disables anti-dupe checks while off). |
| `keys.require-lore` | Boolean | `true` | Requires matching item lore when `keys.require-pdc-tag` is `false`. |
| `keys.require-enchants` | Boolean | `false` | Requires matching enchantments when `keys.require-pdc-tag` is `false`. |
| `keys.accept-untracked` | Boolean | `false` | Accepts old tagged keys without a tracked serial ID. Disable once old keys are used up. |
| `keys.alert-staff` | Boolean | `true` | Notifies online staff with `xalicrates.alerts` when a copied, forged, or revoked key is used. |
| `keys.on-invalid-commands` | List of text | `[]` | Console commands run when an invalid key is blocked. Placeholders: `{player}`, `{uuid}`, `{crate}`, `{serial}`, `{type}` (`copied`, `forged`, or `revoked`). |

### Key Ground-Item Protection

All three options can be overridden per crate under `key.protection`.

| Key | Type | Default | Description |
|---|---|---|---|
| `keys.protection.invulnerable` | Boolean | `false` | Protects dropped physical keys (including inside shulkers and bundles) from lava, fire, explosions, cactus, lightning, and mob pickup. |
| `keys.protection.no-despawn` | Boolean | `false` | Stops dropped physical keys from despawning over time. |
| `keys.protection.void-rescue` | Boolean | `false` | Teleports dropped keys out of the void to safe ground, or turns tracked keys into virtual keys when no floor exists. |

## Crate Settings (`crates`)

### Opening, Inventory, and Confirmations

| Key | Type | Default | Description |
|---|---|---|---|
| `crates.open-in-hand` | Boolean | `true` | Lets players open physical crate items by right-clicking air. |
| `crates.sneak-for-open-in-hand` | Boolean | `true` | Requires sneaking to open a physical crate item in hand. |
| `crates.required-slots` | Number (`0..36`) | `1` | Free inventory slots needed when `full-inventory` is `DENY`. |
| `crates.full-inventory` | Mode | `REDEEM` | What happens when inventory is full: `DENY` (block open), `DROP` (drop at feet), or `REDEEM` (store in XaliRedeem when installed). |
| `crates.confirm-open` | Boolean | `false` | Requires clicking a crate twice within `crates.confirm-timeout` to open it. |
| `crates.confirm-timeout` | Duration | `"3s"` | Time window for `confirm-open` and `keys.shift-click-confirm`. |
| `crates.max-concurrent-openings` | Number (`>= 1`) | `1000` | Maximum number of active crate openings across the server at once (including instant and batch opens, not only animations). |

### World Behavior and Titles

| Key | Type | Default | Description |
|---|---|---|---|
| `crates.explosions-destroy-dynamic` | Boolean | `true` | Lets explosions break placed dynamic crates. |
| `crates.push-back` | Boolean | `true` | Gently pushes players away from a crate if they lack a key, permission, or cooldown. |
| `crates.push-back-sound` | Sound | `entity.villager.no` (`volume: 1.0`, `pitch: 1.0`) | Sound played on push-back. |
| `crates.place-creative` | Boolean | `true` | Allows placing physical crate items in Creative mode. |
| `crates.open-creative` | Boolean | `true` | Allows opening crates in Creative mode. |
| `crates.place-effect` | Boolean | `true` | Plays placement effects when placing a crate. |
| `crates.keep-block-consistent` | Boolean | `true` | Restores vanilla crate blocks on chunk load without overwriting Nexo/ItemsAdder furniture, custom blocks, or custom heads. |
| `crates.title-fade-in` | Duration | `"0s"` | Fade-in time for `TITLE` and `SUBTITLE` win effects. |
| `crates.title-stay` | Duration | `"4s"` | Stay time for `TITLE` and `SUBTITLE` win effects. |
| `crates.title-fade-out` | Duration | `"1s"` | Fade-out time for `TITLE` and `SUBTITLE` win effects. |

### Crate Ground-Item Protection

All three options can be overridden per crate under `crate-protection`.

| Key | Type | Default | Description |
|---|---|---|---|
| `crates.protection.invulnerable` | Boolean | `false` | Protects dropped physical crate items from damage and mob pickup. |
| `crates.protection.no-despawn` | Boolean | `false` | Stops dropped physical crate items from despawning. |
| `crates.protection.void-rescue` | Boolean | `false` | Teleports dropped crate items out of the void, or credits virtual crate balance when no floor exists. |

## Lucky Chests, Virtual Storage, Menus, and Redeem

### Lucky Chests (`lucky-chest`)

| Key | Type | Default | Description |
|---|---|---|---|
| `lucky-chest.allow-creative` | Boolean | `false` | Allows mining lucky chests to spawn in Creative mode. |
| `lucky-chest.allow-placed-blocks` | Boolean | `false` | Allows player-placed blocks to spawn lucky chests when mined. |
| `lucky-chest.despawn-after` | Duration | `"0s"` | Time before an unopened lucky chest disappears (`0s` = never). Can be overridden per crate. |
| `lucky-chest.give-item-instead` | Boolean | `false` | Gives a physical crate item instead of spawning a chest block. Can be overridden per crate. |

### Virtual Storage (`virtual`) and Menus (`menus`)

| Key | Type | Default | Description |
|---|---|---|---|
| `virtual.require-virtual-crate-and-key` | Boolean | `false` | Requires both a virtual crate and a key to open virtually. |
| `virtual.allow-key-deposit` | Boolean | `true` | Allows converting physical keys to virtual keys with `/xalicrates deposit`. |
| `menus.write-defaults` | Boolean | `true` | Creates missing default `.conf` files in `plugins/XaliCrates/menus/` on startup. |
| `menus.crates` | Text | `"xalicrates:crates"` | Menu opened by `/xalicrates`. Must not require arguments. |
| `menus.multi` | Text | `"xalicrates:multi"` | Menu opened for placed multi-crates. |
| `menus.preview` | Text | `"xalicrates:preview"` | Default reward preview menu. |
| `menus.keys` | Text | `"xalicrates:keys"` | Menu opened by `/xkeys`. |
| `menus.history` | Text | `"xalicrates:history"` | Menu opened by `/xalicrates history`. |

### XaliRedeem Overflow (`redeem`)

| Key | Type | Default | Description |
|---|---|---|---|
| `redeem.enabled` | Boolean | `true` | Turns on XaliRedeem integration when XaliRedeem is installed. |
| `redeem.overflow-title` | Text | `"&d%crate% &7Overflow: &f%reward%"` | Title shown in `/redeem` for saved overflow items. |
| `redeem.overflow-description` | List of text | `["&7Your inventory was full while opening &d%crate%&7."]` | Description lines shown in `/redeem` for overflow items. |
| `redeem.notify-player` | Boolean | `true` | Sends a chat message when overflow items go to `/redeem`. |

## Holograms, Particles, History, and Luck

### Holograms (`holograms`) and Particles (`particles`)

| Key | Type | Default | Description |
|---|---|---|---|
| `holograms.provider` | Mode | `AUTO` | Hologram backend: `AUTO`, `DECENTHOLOGRAMS`, `CMI`, `HOLOGRAPHICDISPLAYS`, `PACKETEVENTS`, `PROTOCOLLIB`, or `NATIVE`. `AUTO` checks in that exact order. |
| `holograms.offset` | Decimal | `0.0` | Extra vertical height added to every crate hologram. |
| `holograms.view-range` | Decimal (`> 0`) | `32.0` | View distance in blocks for `PACKETEVENTS`, `PROTOCOLLIB`, and `NATIVE` holograms. |
| `holograms.refresh-ticks` | Number (`1..1200`) | `20` | How often placeholders and viewers refresh (in ticks). Applies to `PACKETEVENTS` and `PROTOCOLLIB` only. |
| `particles.enabled` | Boolean | `true` | Turns ambient crate particles on or off (`/xalicrates particles [on\|off]`). |
| `particles.view-distance` | Decimal (`>= 0`) | `25.0` | Maximum distance in blocks where ambient particles appear. |
| `particles.tick-interval` | Number (`>= 1`) | `2` | Ticks between ambient particle updates. |

### History (`history`) and Luck (`luck`)

| Key | Type | Default | Description |
|---|---|---|---|
| `history.enabled` | Boolean | `true` | Saves crate openings for history menus and leaderboards. |
| `history.max-per-player` | Number (`>= 0`) | `500` | Maximum history entries kept per player (`0` = unlimited). |
| `history.time-zone` | Text | `"UTC"` | Time zone used for daily, weekly, monthly, and yearly leaderboard resets. |
| `history.week-starts-on` | Text | `"MONDAY"` | First day of the week for `week` leaderboards (`MONDAY` through `SUNDAY`). |
| `history.top-refresh` | Duration | `"60s"` | How often leaderboard rankings refresh. |
| `history.top-size` | Number | `50` | Number of top players kept per leaderboard snapshot. |
| `luck` | List of rules | `[]` | Permission luck boosts (`permission`, `multiplier: 1.0`, `priority: 0`, `rarities: []`). Highest matching `priority` wins; an empty `rarities` list boosts all rewards. |

## Animations and Web Editor

### Animations (`animations`)

| Key | Type | Default | Description |
|---|---|---|---|
| `animations.write-defaults` | Boolean | `true` | Creates missing default animation files in `plugins/XaliCrates/animations/` on startup. |
| `animations.<engine>` | Object | *(see [Animations and Effects](Animations-and-Effects))* | Fallback settings for `open-chest`, `roulette`, `csgo`, `slot-machine`, `match`, `choose`, `menu`, `enclose`, and `discover`. |

### Web Editor (`editor`)

| Key | Type | Default | Description |
|---|---|---|---|
| `editor.enabled` | Boolean | `false` | Turns on direct HTTP mode alongside the encrypted relay. |
| `editor.host` | Text | `"127.0.0.1"` | Local address for direct HTTP mode. |
| `editor.port` | Number (`1..65535`) | `8124` | Local port for direct HTTP mode. |
| `editor.public-url` | Text | `""` | Public HTTPS URL shown by `/xalicrates web` when `editor.enabled: true`. |
| `editor.site` | Text | `"https://crate.xali.to"` | Web editor website URL. |
| `editor.session-minutes` | Number (`>= 1`) | `60` | How many minutes `/xalicrates web` and `/xalicrates share` links stay active. |
| `editor.verify-ip` | Mode | `admin` | Save IP check: `admin` (session creator or any online `xalicrates.admin.edit`), `owner` (creator IP only; sessions started from console always hold saves), or `off`. Whenever this is not `off`, saves are held if any online non-admin shares the same IP. |
| `editor.trust-proxy` | Boolean | `false` | Reads the real browser IP from `X-Forwarded-For` behind a reverse proxy. Only applies when the direct connection comes from a loopback address (such as `127.0.0.1` or `::1`; non-loopback Docker bridges will not match). |
| `editor.trust-cloudflare` | Boolean | `false` | Reads the real browser IP from `CF-Connecting-IP` behind Cloudflare. Requires both `editor.trust-proxy: true` and a loopback proxy connection. |
| `editor.pack` | Text | `""` | Local `.zip` resource pack path sent to the web editor for textures. Auto-detects Nexo, Oraxen, or ItemsAdder when left blank. |
| `editor.pack-url` | Text | `""` | Public resource pack URL passed to the web editor. |
| `editor.relay.url` | Text | `"https://crate.xali.to/relay"` | Encrypted relay endpoint used when `editor.enabled: false`. |
| `editor.relay.token` | Text | `""` | Optional Bearer token for a self-hosted relay server. |
| `editor.relay.trust-ip` | Boolean | `true` | Uses the client IP forwarded by the relay for `editor.verify-ip`. Only trusts `https://` or loopback relay URLs. |

## Customizing Language Files

Messages live in `plugins/XaliCrates/language/<language>.yml` (default `en-us.yml`). The file is split into 10 sections: `commands`, `crate`, `keys`, `lucky`, `admin`, `editor`, `tools`, `migrate`, `extensions`, and `words` (localized time units for cooldowns).

Comments above each message list the exact placeholder names it supports. Here is a short example customizing a few messages:

**File:** `plugins/XaliCrates/language/en-us.yml`
```yaml
crate:
  disabled: "&cThis crate is closed right now."
  # Placeholders: {slots}
  inventory-full: "&cFree up {slots|number} inventory {slots|plural:slot,slots} first!"
  # Placeholders: {time}, {crate}
  cooldown: "&eWait &f{time|duration} &ebefore opening {crate} &eagain."

words:
  day: "day"
  days: "days"
  hour: "hour"
  hours: "hours"
  minute: "minute"
  minutes: "minutes"
  second: "second"
  seconds: "seconds"
  separator: " "
```

See [Placeholders](Placeholders#language-file-placeholders) for all formatting modifiers (`|number`, `|duration`, `|plural:one,many`).

> [!IMPORTANT]
> Version `0.7` and older used numbered tokens (`{0}`, `{1}`). If you are upgrading from `0.7` or older, rename your old language file and run `/xalicrates reload` to generate an updated one.

## Crate and Animation Files

- `crates/<id>.yml` defines a crate or multi-crate (`enabled`, `display-name`, `permission`, `obtain`, `display`, `crate-item`, `crate-protection`, `key`, `cost`, `cooldown`, `opening`, `reroll`, `hologram`, `ambient`, `effects`, `tiers`, `lucky-chest`, `menus`, `multi-crate`, `behaviors`, `rewards`). See [Crates and Rewards](Crates-and-Rewards).
- `animations/<id>.yml` defines a built-in engine preset (`CSGO`, `ROULETTE`, `SLOT_MACHINE`, `MATCH`, `CHOOSE`, `MENU`, `ENCLOSE`, `DISCOVER`, `DISCOVER_EULA`, `OPEN_CHEST`), a `STAGES` grid, or an `EXTENSION` preset. See [Animations and Effects](Animations-and-Effects).

## Config Validation (`/xalicrates errors`)

XaliCrates checks every file on startup and `/xalicrates reload`:

- **Errors** stop a broken crate or animation from loading. During `/xalicrates reload`, broken **crates** keep their last working version active so players are not interrupted, while broken **animations** are dropped until you fix them.
- **Warnings** let the file load while alerting you to problems:
  - Unknown or misspelled keys (only the **first** unknown key per file is reported).
  - Invalid materials, enchantments, item flags, sounds, particles, entities, or custom items from disabled plugins.
  - Missing `tiers` entries for a reward `rarity`, leftover legacy `item.nbt` fields from migration, rewards placed inside a multi-crate, or empty hologram animation `prefixes`.
  - A `STATIC` crate with no key, cost, cooldown, or permission.
  - Invalid numbers or durations in `config.yml`, or security notices when `keys.accept-untracked: true` or `keys.require-pdc-tag: false`.

Run `/xalicrates errors` to see every problem, or `/xalicrates info <crate>` to inspect one crate.

> [!WARNING]
> Saving a crate through `/xalicrates editor`, `/xalicrates web`, or `/xalicrates enable|disable` rewrites that file cleanly. Any YAML `#` comments in that file are removed, and the previous version is backed up as `<id>.yml.bak`.
