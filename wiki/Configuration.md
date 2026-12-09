# Configuration

XaliCrates stores all configuration files in `plugins/XaliCrates/`. Every YAML file is written with defaults only when missing — existing files are never overwritten on startup, so your comments and formatting remain intact unless you save a crate through an editor or toggle command.

## File Layout

| Path | Purpose |
|---|---|
| `plugins/XaliCrates/config.yml` | Global settings (`database`, `keys`, `crates`, `lucky-chest`, `virtual`, `menus`, `redeem`, `holograms`, `particles`, `history`, `luck`, `animations`, `editor`). |
| `plugins/XaliCrates/language/<lang>.yml` | All player and staff messages using named `SafeFiller` placeholders (default: `en-us.yml`). |
| `plugins/XaliCrates/crates/<id>.yml` | One typed YAML file per crate or multi-crate. The filename (lowercased, without `.yml`) is the crate ID. |
| `plugins/XaliCrates/animations/<id>.yml` | Editable animation presets (`STAGES`, procedural engines, or `EXTENSION` presets). |
| `plugins/XaliCrates/menus/*.conf` | Shipped XaliMenu definitions (`xalicrates:*` namespace). |
| `plugins/XaliCrates/extensions/*.jar` | Optional standalone code extensions. See [Extensions](Extensions). |

> [!NOTE]
> Durations across all config files use human-readable strings parsed by `parseDuration`, such as `3s`, `30m`, `1h 30m`, or `0s` (disabled).

---

## `config.yml` Reference

### Top-Level Settings

| Key | Type | Default | Description |
|---|---|---|---|
| `debug` | Boolean | `false` | Enables verbose debug logging. Also toggleable via `/xalicrates debug [on\|off]`. |
| `language` | String | `"en-us"` | Language file loaded from `plugins/XaliCrates/language/<language>.yml`. |

### `database`

| Key | Type | Default | Description |
|---|---|---|---|
| `database.type` | String | `"sqlite"` | Database backend: `sqlite`, `mariadb`, or `mysql`. |
| `database.table-prefix` | String | `"xalicrates_"` | Table name prefix (letters, digits, underscores only). |
| `database.sqlite.filename` | String | `"xalicrates.db"` | SQLite database file inside `plugins/XaliCrates/`. |
| `database.mysql.host` | String | `"localhost"` | MariaDB / MySQL host. |
| `database.mysql.port` | Int | `3306` | MariaDB / MySQL port. |
| `database.mysql.database` | String | `"xalicrates"` | Database name. |
| `database.mysql.username` | String | `"root"` | Database username. |
| `database.mysql.password` | String | `""` | Database password. |
| `database.mysql.use-ssl` | Boolean | `false` | Enables TLS/SSL for database connections. |
| `database.mysql.pool-size` | Int | `10` | Maximum HikariCP connection pool size. |

### `keys`

| Key | Type | Default | Description |
|---|---|---|---|
| `keys.source` | Enum | `PHYSICAL_FIRST` | Which key types may open a crate and in what order: `PHYSICAL_FIRST`, `VIRTUAL_FIRST`, `PHYSICAL_ONLY`, or `VIRTUAL_ONLY`. Overridable per crate (`key.source`). Legacy configs with `keys.prioritize-physical: false` automatically map to `VIRTUAL_FIRST`. |
| `keys.physical-location` | Enum | `INVENTORY` | Where a physical key must be held to open a crate: `INVENTORY` (anywhere), `EITHER_HAND` (main or off-hand), or `MAIN_HAND`. Overridable per crate (`key.physical-location`). |
| `keys.require-pdc-tag` | Boolean | `true` | Require the `xalicrates:key` PDC tag on physical keys. Disable only temporarily when honoring keys migrated from another plugin (disables copy protection). |
| `keys.require-lore` | Boolean | `true` | Require matching lore when `keys.require-pdc-tag: false`. |
| `keys.require-enchants` | Boolean | `false` | Require matching enchantments when `keys.require-pdc-tag: false`. |
| `keys.shift-click-open-all` | Boolean | `true` | Allow shift-right-clicking a static crate to bulk-open multiple keys at once. |
| `keys.shift-click-confirm` | Boolean | `true` | Warn with the key count and require a second shift-right-click within `crates.confirm-timeout` before bulk-opening. |
| `keys.max-shift-click-opening` | Int (`>= 1`) | `100` | Maximum keys opened in a single shift-right-click bulk open. |
| `keys.virtual-on-full-inventory` | Boolean | `true` | Physical keys never stack. When `true`, overflow keys convert to virtual keys; when `false`, they follow `crates.full-inventory`. |
| `keys.accept-untracked` | Boolean | `false` | Accept legacy PDC-tagged keys without a database serial. Every copy works while enabled, so disable once old keys are consumed. |
| `keys.use-in-creative` | Boolean | `false` | Allow players in Creative mode to spend physical keys (`xalicrates.admin` is always allowed). |
| `keys.alert-staff` | Boolean | `true` | Notify online staff with `xalicrates.alerts` when a copied, forged, or revoked key is used. |
| `keys.on-invalid-commands` | List\<String\> | `[]` | Console commands run when a copied, forged, or revoked key is rejected. Placeholders: `{player}`, `{uuid}`, `{crate}`, `{serial}`, `{type}` (`copied`, `forged`, `revoked`). |
| `keys.allow-left-click-interaction` | Boolean | `false` | Allow left-clicking a crate to open it instead of previewing. |
| `keys.allow-key-sending` | Boolean | `true` | Allow players to transfer virtual keys via `/xalicrates keys send`. |
| `keys.protection.invulnerable` | Boolean | `false` | Protect dropped physical keys (including inside shulker boxes and bundles) from lava, fire, explosions, cactus, lightning, and mob pickup. Overridable via `key.protection`. |
| `keys.protection.no-despawn` | Boolean | `false` | Prevent dropped physical keys from despawning. Overridable via `key.protection`. |
| `keys.protection.void-rescue` | Boolean | `false` | Rescue physical keys falling below world min-Y to the lowest safe floor, or atomically convert serialized keys to virtual keys when there is no floor. Overridable via `key.protection`. |

### `crates`

| Key | Type | Default | Description |
|---|---|---|---|
| `crates.open-in-hand` | Boolean | `true` | Allow opening physical crate items by right-clicking air. |
| `crates.sneak-for-open-in-hand` | Boolean | `true` | Require sneaking to open a crate item in hand. |
| `crates.required-slots` | Int (`0..36`) | `1` | Default empty inventory slots required when `full-inventory` is `DENY`. |
| `crates.full-inventory` | Enum | `REDEEM` | Default overflow handling: `DENY` (refuse opening), `DROP` (drop at feet), or `REDEEM` (store in XaliRedeem when installed). |
| `crates.explosions-destroy-dynamic` | Boolean | `true` | Allow explosions to destroy dynamic crates. |
| `crates.push-back` | Boolean | `true` | Knock players back from a placed crate when they fail key/permission/cooldown checks. |
| `crates.push-back-sound` | SoundConfig | `entity.villager.no` (`volume: 1.0`, `pitch: 1.0`) | Sound played on push-back. |
| `crates.place-creative` | Boolean | `true` | Allow placing physical crate items in Creative mode. |
| `crates.open-creative` | Boolean | `true` | Allow opening crates in Creative mode. |
| `crates.place-effect` | Boolean | `true` | Play placement particles/effects when placing a crate. |
| `crates.confirm-open` | Boolean | `false` | Require a second click within `crates.confirm-timeout` to confirm opening a crate. |
| `crates.confirm-timeout` | Duration | `"3s"` | Confirmation window for `confirm-open` and `keys.shift-click-confirm`. |
| `crates.keep-block-consistent` | Boolean | `true` | Keep placed vanilla crate blocks restored on chunk load (never overwrites custom Nexo/ItemsAdder furniture, custom blocks, or custom player heads). |
| `crates.max-concurrent-openings` | Int (`>= 1`) | `1000` | Server-wide cap on simultaneous active crate animations. |
| `crates.title-fade-in` | Duration | `"0s"` | Fade-in duration for `TITLE`/`SUBTITLE` open actions. |
| `crates.title-stay` | Duration | `"4s"` | Stay duration for `TITLE`/`SUBTITLE` open actions. |
| `crates.title-fade-out` | Duration | `"1s"` | Fade-out duration for `TITLE`/`SUBTITLE` open actions. |
| `crates.protection.invulnerable` | Boolean | `false` | Protect dropped physical crate items from damage and mob pickup. Overridable via `crate-protection`. |
| `crates.protection.no-despawn` | Boolean | `false` | Prevent dropped physical crate items from despawning. Overridable via `crate-protection`. |
| `crates.protection.void-rescue` | Boolean | `false` | Rescue dropped physical crate items from the void (or credit virtual crate balance when no floor exists). Overridable via `crate-protection`. |

### `lucky-chest`

| Key | Type | Default | Description |
|---|---|---|---|
| `lucky-chest.allow-creative` | Boolean | `false` | Allow mining lucky chests to spawn in Creative mode. |
| `lucky-chest.allow-placed-blocks` | Boolean | `false` | Allow player-placed blocks to trigger lucky chests when mined. |
| `lucky-chest.despawn-after` | Duration | `"0s"` | Default despawn timer for un-opened lucky chests (`0s` = never). Overridable per crate. |
| `lucky-chest.give-item-instead` | Boolean | `false` | Give the player a physical crate item instead of spawning a world block. Overridable per crate. |

### `virtual`, `menus`, and `redeem`

| Key | Type | Default | Description |
|---|---|---|---|
| `virtual.require-virtual-crate-and-key` | Boolean | `false` | Require players to hold both a virtual crate and a key to open virtually. |
| `virtual.allow-key-deposit` | Boolean | `true` | Allow players to deposit physical keys into virtual storage via `/xalicrates deposit`. |
| `menus.write-defaults` | Boolean | `true` | Write missing shipped `.conf` menus into `plugins/XaliCrates/menus/` on startup. |
| `menus.crates` | String | `"xalicrates:crates"` | XaliMenu ID or name opened by `/xalicrates`. Must declare no `args`. |
| `menus.multi` | String | `"xalicrates:multi"` | XaliMenu ID or name opened for placed multi-crates (receives multi-crate ID as arg 0). |
| `menus.preview` | String | `"xalicrates:preview"` | Default XaliMenu ID or name for reward previews (receives crate ID as arg 0). |
| `menus.keys` | String | `"xalicrates:keys"` | XaliMenu ID or name opened by `/xkeys`. |
| `menus.history` | String | `"xalicrates:history"` | XaliMenu ID or name opened by `/xalicrates history`. |
| `redeem.enabled` | Boolean | `true` | Enable XaliRedeem integration when installed. |
| `redeem.overflow-title` | String | `"&d%crate% &7Overflow: &f%reward%"` | Title shown in `/redeem` for overflow items. |
| `redeem.overflow-description` | List\<String\> | `["&7Your inventory was full while opening &d%crate%&7."]` | Description lines shown in `/redeem` for overflow items. |
| `redeem.notify-player` | Boolean | `true` | Notify the player when overflow items are stored in XaliRedeem. |

### `holograms`, `particles`, `history`, and `luck`

| Key | Type | Default | Description |
|---|---|---|---|
| `holograms.provider` | Enum | `AUTO` | Hologram engine: `AUTO`, `DECENTHOLOGRAMS`, `CMI`, `HOLOGRAPHICDISPLAYS`, `PACKETEVENTS`, `PROTOCOLLIB`, or `NATIVE`. `AUTO` picks the first installed in that exact order. |
| `holograms.offset` | Double | `0.0` | Global vertical Y-offset added to every crate hologram. |
| `holograms.view-range` | Float (`> 0`) | `32.0` | View distance in blocks for `PACKETEVENTS`, `PROTOCOLLIB`, and `NATIVE` holograms. |
| `holograms.refresh-ticks` | Int (`1..1200`) | `20` | Placeholder and viewer refresh interval in ticks for packet and native holograms. |
| `particles.enabled` | Boolean | `true` | Global toggle for ambient crate particles. Also controlled via `/xalicrates particles [on\|off]`. |
| `particles.view-distance` | Double (`>= 0`) | `25.0` | Maximum distance in blocks at which ambient particles are rendered. |
| `particles.tick-interval` | Int (`>= 1`) | `2` | Ticks between ambient particle/effect updates. |
| `history.enabled` | Boolean | `true` | Record crate openings in the database for history menus and leaderboards. |
| `history.max-per-player` | Int (`>= 0`) | `500` | Maximum history rows retained per player (`0` = unlimited). |
| `history.time-zone` | String | `"UTC"` | IANA time zone used for calendar period boundaries (`day`, `week`, `month`, `year`). |
| `history.week-starts-on` | String | `"MONDAY"` | First day of the week for `week` leaderboards (`MONDAY`–`SUNDAY`). |
| `history.top-refresh` | Duration | `"60s"` | Minimum cache refresh interval for leaderboard snapshots. |
| `history.top-size` | Int | `50` | Number of ranked entries cached per leaderboard snapshot. |
| `luck` | List\<LuckMultiplier\> | `[]` | Permission-based reward weight multipliers (`permission`, `multiplier: 1.0`, `priority: 0`, `rarities: []`). Highest matching `priority` wins; empty `rarities` boosts all rewards. |

### `animations` and `editor`

| Key | Type | Default | Description |
|---|---|---|---|
| `animations.write-defaults` | Boolean | `true` | Seed missing shipped animation files in `plugins/XaliCrates/animations/` from the defaults below on startup. |
| `animations.<engine>` | Object | *(see [Animations and Effects](Animations-and-Effects))* | Fallback defaults for `open-chest`, `roulette`, `csgo`, `slot-machine`, `match`, `choose`, `menu`, `enclose`, and `discover`. |
| `editor.enabled` | Boolean | `false` | Enable the local direct HTTP server in addition to the encrypted relay. |
| `editor.host` | String | `"127.0.0.1"` | Bind address for direct HTTP mode. |
| `editor.port` | Int (`1..65535`) | `8124` | Port for direct HTTP mode. |
| `editor.public-url` | String | `""` | Public base URL advertised by `/xalicrates web` when `editor.enabled: true`. |
| `editor.site` | String | `"https://crate.xali.to"` | Web editor frontend URL. |
| `editor.session-minutes` | Int (`>= 1`) | `60` | Lifetime of `/xalicrates web` and `/xalicrates share` sessions in minutes. |
| `editor.verify-ip` | Enum | `admin` | Save IP policy: `admin` (session creator or any online `xalicrates.admin.edit`), `owner` (creator IP only), or `off`. |
| `editor.trust-proxy` | Boolean | `false` | Read client IP from `X-Forwarded-For` behind a reverse proxy. |
| `editor.trust-cloudflare` | Boolean | `false` | Read client IP from `CF-Connecting-IP` behind Cloudflare. |
| `editor.pack` | String | `""` | Path to a local resource pack zip served to the web editor for custom textures/glyphs. |
| `editor.pack-url` | String | `""` | Public resource pack URL passed to the web editor. |
| `editor.relay.url` | String | `"https://crate.xali.to/relay"` | Outbound encrypted relay endpoint. |
| `editor.relay.token` | String | `""` | Optional Bearer token for self-hosted relay instances. |
| `editor.relay.trust-ip` | Boolean | `true` | Trust the client IP header forwarded by the relay when enforcing `editor.verify-ip`. |

---

## `language/<lang>.yml`

All player-facing and staff-facing messages live in `plugins/XaliCrates/language/<language>.yml` (default `en-us.yml`). The file is organized into 10 sections:

`commands`, `crate`, `keys`, `lucky`, `admin`, `editor`, `tools`, `migrate`, `extensions`, and `words` (`day`, `days`, `hour`, `hours`, `minute`, `minutes`, `second`, `seconds`, `separator`).

Every message uses named `SafeFiller` placeholders (such as `{crate}`, `{amount|number}`, `{time|duration}`, `{amount|plural:key,keys}`) documented in the `@YamlComment` directly above each key. See [Placeholders](Placeholders#language-file-placeholders-safefiller) for formatting details.

> [!IMPORTANT]
> Up to version `0.7`, messages used positional tokens (`{0}`, `{1}`) and combined key/crate texts. Positional tokens are no longer expanded, and `gave-all`, `took-all`, and `nothing-to-take*` are split into `-keys` and `-crates` keys. If upgrading from `0.7` or older, rename your language file and run `/xalicrates reload` to generate a fresh template.

---

## `crates/<id>.yml` and `animations/<id>.yml`

- Each crate file in `plugins/XaliCrates/crates/<id>.yml` defines a complete crate or multi-crate (`enabled`, `display-name`, `permission`, `obtain`, `display`, `crate-item`, `crate-protection`, `key`, `cost`, `cooldown`, `opening`, `reroll`, `hologram`, `ambient`, `effects`, `tiers`, `lucky-chest`, `menus`, `multi-crate`, `behaviors`, and `rewards`). See [Crates and Rewards](Crates-and-Rewards) for the full guide and examples.
- Each animation file in `plugins/XaliCrates/animations/<id>.yml` configures either a procedural engine (`CSGO`, `ROULETTE`, `SLOT_MACHINE`, `MATCH`, `CHOOSE`, `MENU`, `ENCLOSE`, `DISCOVER`, `DISCOVER_EULA`, `OPEN_CHEST`), a custom 9-column stage grid (`STAGES`), or a reusable code extension preset (`EXTENSION`). See [Animations and Effects](Animations-and-Effects).

---

## Configuration Validation (`/xalicrates errors`)

XaliCrates validates every file on startup and `/xalicrates reload`, separating problems into **errors** and **warnings**:

- **Errors** prevent a broken crate or animation file from loading. On `/xalicrates reload`, the previously working version remains active so a YAML typo never breaks a live crate.
- **Warnings** allow the file to load while reporting anything that will not behave as written:
  - Unknown keys (such as a misspelled `wieght` — one unknown key reported per file at a time).
  - Invalid materials, enchantments, item flags, sounds, particles, or entity types, or custom plugin items whose plugin is not enabled.
  - A reward whose `rarity` does not exist under `tiers`, an unapplied `item.nbt` field left over from migration, rewards defined inside a multi-crate, or a hologram animation with an empty `prefixes` list.
  - A `STATIC` crate with no key requirement, no economy cost, no cooldown, and no permission.
  - Invalid durations or numbers in `config.yml`, or security warnings when `keys.accept-untracked: true` or `keys.require-pdc-tag: false`.

Run `/xalicrates errors` at any time to inspect every error and warning from the latest load, or `/xalicrates info <crate>` for problems specific to one crate.

> [!WARNING]
> Saving a crate from `/xalicrates editor`, `/xalicrates web`, or `/xalicrates enable|disable` rewrites that crate's YAML file cleanly: **YAML comments in that file are removed**, and the previous version is backed up beside it as `<id>.yml.bak`.
