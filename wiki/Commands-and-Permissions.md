# Commands and Permissions

Commands place the verb first and read left to right. Tab-completion and `/xalicrates help` hide commands the sender lacks permission to run.

## Root Commands and Aliases

| Command | Aliases | Base Permission | Behavior |
|---|---|---|---|
| `/xalicrates` | `/crates`, `/xcrates`, `/crate`, `/xcrate` | `xalicrates.use` | Opens the virtual crates hub (`menus.crates`), falling back to `help`. |
| `/xkeys` | `/keys`, `/cratekeys`, `/xcratekeys`, `/cratekey`, `/xcratekey` | `xalicrates.keys` | Shortcut for `/xalicrates keys`. |
| `/xrewards` | `/rewards` | `xalicrates.preview` | Opens the crates hub without arguments, or previews `<crate>`. |

> [!NOTE]
> `<>` marks required arguments; `[]` marks optional arguments. `<player|all>` accepts `all` for every online player. Flags after `<crate>` on `give`, `take`, `open`, `test`, and `migrate` may appear in **any order**. `-s`, `-silent`, and `--silent` suppress notifications or broadcasts.

---

## Common Command Examples

```text
# Give 1 physical key
/xalicrates give Alex mythic 1 physical

# Give 3 virtual keys silently (for vote plugins or webstores)
/xalicrates give Alex vote 3 virtual -s

# Give 1 virtual key to every online player
/xalicrates give all event 1 virtual

# Give a dynamic physical crate item
/xalicrates give Alex starter_box 1 crate physical

# Place or remove a crate at the block or Nexo/ItemsAdder furniture you look at
/xalicrates set mythic
/xalicrates unset
/xalicrates unset all mythic

# Preview rewards, list exact odds, or simulate 10,000 rolls
/xalicrates preview mythic
/xalicrates odds mythic
/xalicrates simulate mythic 10000

# Dry-run a reward without granting items or running commands
/xalicrates test mythic mythic_sword Alex dry

# Inspect the physical key in your hand or revoke an unused key by serial prefix
/xalicrates lookup
/xalicrates revoke a1b2c3d4

# Dry-run and run a migration from CrazyCrates
/xalicrates migrate crazycrates --dry-run
/xalicrates migrate crazycrates --overwrite
```

---

## Player Commands

| Command | Permission | Description |
|---|---|---|
| `/xalicrates` | `xalicrates.use` | Opens the virtual crates XaliMenu hub. |
| `/xalicrates help` | `xalicrates.use` | Displays available help sections. |
| `/xalicrates preview <crate>` | `xalicrates.preview` | Opens the crate's XaliMenu reward preview (same as `/xrewards <crate>`). |
| `/xalicrates keys` | `xalicrates.keys` | Opens the virtual keys menu (falls back to chat list). |
| `/xalicrates keys list` | `xalicrates.keys` | Prints virtual key and crate balances in chat. |
| `/xalicrates keys send <player> <crate> [amount]` | `xalicrates.keys.send` | Transfers virtual keys to another player (`amount` defaults to `1`; requires `keys.allow-key-sending: true`). |
| `/xalicrates claim [all \| <crate> [all \| <amount>]]` | `xalicrates.claim` | Withdraws virtual keys as physical serialized keys (`claim`/`claim all` withdraws all; `claim <crate>` withdraws `1`). |
| `/xalicrates deposit [all \| <crate> [all \| <amount>]]` | `xalicrates.keys` | Deposits physical keys into virtual storage (`deposit`/`deposit all` deposits all keys; `deposit <crate>` deposits all for that crate; requires `virtual.allow-key-deposit: true`). |
| `/xalicrates history [limit]` | `xalicrates.history` | Opens opening history menu, or prints `1..50` recent openings in chat when `[limit]` is given. |
| `/xalicrates luckychest [on\|off]` | `xalicrates.luckychest.toggle` | Toggles or sets personal mining lucky-chest spawns. |
| `/xalicrates top [crate\|all] [period] [page]` | `xalicrates.top` | Shows top openers across all crates or one crate for any `Period` (`day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, `all`). Accepts shorthand like `/xalicrates top week` or `/xalicrates top 2`. |

---

## Staff Commands: Keys, Crates, and Players

| Command | Permission | Description |
|---|---|---|
| `/xalicrates give <player\|all> <crate> [amount] [key\|crate] [physical\|virtual] [-s\|-silent]` | `xalicrates.admin.give` | Gives physical or virtual keys (default: `key`, `virtual` for offline players) or crates. Also accepts `<player> <amount> <crate>`. Max `2304` physical keys per player per command. `-s`/`-silent` suppresses target notices (and self-targeted output). |
| `/xalicrates take <player\|all> <crate> [amount] [key\|crate] [physical\|virtual] [-s\|-silent]` | `xalicrates.admin.take` | Removes physical or virtual keys or crates and reports the actual count taken. Notifies online targets unless `-s`/`-silent` is set. |
| `/xalicrates open <crate> [player\|all] [force] [-s\|-silent]` | `xalicrates.admin` | Opens a crate for yourself or target player(s). `force` bypasses keys, cost, and cooldown; `-s`/`-silent` suppresses broadcasts. |
| `/xalicrates keys <player>` | `xalicrates.admin` | Lists an online or offline player's virtual keys and crates. |
| `/xalicrates history view <player> [limit]` | `xalicrates.admin` | Prints a player's recent openings in chat (default `15`, max `50`). |
| `/xalicrates list` | `xalicrates.admin` | Lists loaded crates (enabled status, reward count, placed count) and failed crates. |
| `/xalicrates info <crate>` | `xalicrates.admin` | Shows crate settings, key rules, ground-item protection, counts, and validation issues. |
| `/xalicrates enable\|disable <crate>` | `xalicrates.admin` | Enables or disables a crate immediately without reloading and writes `enabled` to YAML (backing up `.bak`). |
| `/xalicrates set <crate> [<world> <x> <y> <z>]` | `xalicrates.admin.edit` | Places a crate at the block or Nexo/ItemsAdder furniture you look at (within 6 blocks), or at explicit coordinates. |
| `/xalicrates unset [all <crate>]` | `xalicrates.admin.edit` | Removes the looked-at placed crate, or all placed instances of `<crate>` with `all`. |

---

## Staff Commands: Files, Odds, Testing, and Key Ledger

| Command | Permission | Description |
|---|---|---|
| `/xalicrates create <id>` | `xalicrates.admin.edit` | Creates `crates/<id>.yml`. |
| `/xalicrates clone <crate> <id>` | `xalicrates.admin.edit` | Duplicates an existing crate file under `<id>`. |
| `/xalicrates delete <crate> [confirm]` | `xalicrates.admin.edit` | Without `confirm`, reports what would be deleted (including placed count). With `confirm`, removes placed instances and renames the file to `.bak`. |
| `/xalicrates add reward <crate> [weight]` | `xalicrates.admin.edit` | Adds a reward to `<crate>` using the item in your main hand (default weight `10`). |
| `/xalicrates odds <crate>` | `xalicrates.admin` | Lists rewards sorted by weight with exact chance, weight, and rarity. |
| `/xalicrates simulate <crate> [rolls]` | `xalicrates.admin` | Simulates `1..1,000,000` rolls (default `10,000`) and compares outcomes against expected odds (top 12 shown). |
| `/xalicrates test <crate> <reward> [player] [dry] [-s\|-silent]` | `xalicrates.admin.give` | Tests `<reward>` delivery and effects without consuming keys, cooldowns, win caps, or logging history. `dry` (`--dry-run` / `-dry`) inspects odds, fallback, items, and expanded commands without executing. |
| `/xalicrates grant <player> <crate> <reward>` | `xalicrates.admin.give` | Grants one reward directly to an online player without keys, effects, or history. |
| `/xalicrates placed [crate] [page]` | `xalicrates.admin` | Lists placed crates (12 per page). `xalicrates.admin.edit` enables click-to-teleport. |
| `/xalicrates reset cooldown <player> [crate]` | `xalicrates.admin` | Clears active crate cooldowns (online or offline). |
| `/xalicrates reset wins <all\|player> [crate] [reward]` | `xalicrates.admin` | Clears per-player `max-wins`, or all player + `global-max-wins` counters with `all`. |
| `/xalicrates lookup [key <serial> \| player <player>]` | `xalicrates.admin` | No args: inspects physical key in main hand. `key <serial>`: prefix lookup. `player <player>`: newest 12 keys issued. |
| `/xalicrates revoke <serial>` | `xalicrates.admin.take` | Revokes an unused physical key (requires >= 8 non-hyphen characters matching one key). |

---

## Staff Commands: Editors, Extensions, Migration, and Maintenance

| Command | Permission | Description |
|---|---|---|
| `/xalicrates editor [crate]` | `xalicrates.admin.edit` | Opens the in-game admin crate editor. |
| `/xalicrates web [crate] [auto-reload]` / `web stop` | `xalicrates.admin.edit` | Starts or stops a web editor session. See [Web Editor and Migration](Web-Editor-and-Migration). |
| `/xalicrates share [readonly] [crate]` / `share stop` | `xalicrates.admin.edit` | Starts or stops a shared web editor link (saves held in `/xalicrates edits`, or disabled with `readonly`). |
| `/xalicrates edits [inspect\|apply\|drop <id>]` | `xalicrates.admin.edit` | Lists, inspects, applies (+ reloads), or discards held web editor saves. |
| `/xalicrates errors` | `xalicrates.admin` | Lists configuration errors and warnings from the last load. |
| `/xalicrates menus reset [menu]` | `xalicrates.admin` | Restores one shipped menu (`crates`, `multi`, `preview`, `keys`, `history`) or all, backing up `<name>.conf.bak`. |
| `/xalicrates animations reset [animation]` | `xalicrates.admin` | Restores one of the 11 shipped animation files or all, backing up `<id>.yml.bak`. |
| `/xalicrates extensions [list\|info <id>\|reload]` | `xalicrates.admin` | Lists extensions, inspects one extension's hooks, or reloads all jars in `plugins/XaliCrates/extensions/`. |
| `/xalicrates reload` | `xalicrates.admin` | Reloads `config.yml`, language, crates, animations, holograms, and leaderboards; calls `onReload()` on extensions and fires `CrateReloadEvent`. |
| `/xalicrates debug [on\|off]` | `xalicrates.admin` | Toggles or sets debug logging. |
| `/xalicrates particles [on\|off]` | `xalicrates.admin` | Toggles or sets ambient crate particles. |
| `/xalicrates migrate <specializedcrates\|crazycrates\|excellentcrates> [path] [--dry-run] [--overwrite] [--skip-data]` | `xalicrates.admin.migrate` | Migrates configs, placed crates, and player data from another plugin. |

---

## Permissions

### Registered Permission Nodes

All 16 permission nodes register automatically at startup:

| Node | Default | Grants |
|---|---|---|
| `xalicrates.use` | `true` | `/xalicrates` hub and `/xalicrates help`. |
| `xalicrates.keys` | `true` | `/xkeys`, `/xalicrates keys`, `/xalicrates keys list`, `/xalicrates deposit`. |
| `xalicrates.keys.send` | `true` | `/xalicrates keys send`. |
| `xalicrates.claim` | `true` | `/xalicrates claim`. |
| `xalicrates.preview` | `true` | `/xalicrates preview` and `/xrewards`. |
| `xalicrates.history` | `true` | `/xalicrates history`. |
| `xalicrates.top` | `true` | `/xalicrates top`. |
| `xalicrates.luckychest` | `true` | Eligibility to spawn mining lucky chests. |
| `xalicrates.luckychest.toggle` | `true` | `/xalicrates luckychest [on\|off]`. |
| `xalicrates.place.bypass` | `op` | Bypass block-placement restrictions for static crate items. |
| `xalicrates.alerts` | `op` | Receive anti-dupe alerts for copied, forged, or revoked keys. |
| `xalicrates.admin` | `op` | `list`, `info`, `enable`, `disable`, `open`, `keys <player>`, `history view`, `odds`, `simulate`, `placed`, `reset cooldown`, `reset wins`, `lookup`, `errors`, `menus reset`, `animations reset`, `extensions`, `reload`, `debug`, `particles`, creative key usage, and sneak-breaking placed crates. |
| `xalicrates.admin.give` | `op` | `give`, `test`, `grant`, and in-game editor buttons that give keys, crates, or rewards. |
| `xalicrates.admin.take` | `op` | `take` and `revoke`. |
| `xalicrates.admin.edit` | `op` | `create`, `clone`, `delete`, `add reward`, `set`, `unset`, `editor`, `web`, `share`, `edits`, and clickable teleport in `placed`. |
| `xalicrates.admin.migrate` | `op` | `migrate`. |

### Dynamic Config Permission Nodes

Checked automatically when set in `config.yml` or `crates/<id>.yml` (see [Configuration](Configuration)):

- `crate.permission` — required to open the crate.
- `cooldown.bypass-permission` — bypasses the crate's cooldown.
- `reroll.permission` / `reroll.free-permission` — allows rerolling or makes rerolls free.
- `rewards.<id>.fallback.permission` / `fallback.bypass-permission` — triggers or bypasses a fallback reward.
- `luck[].permission` — applies permission luck multipliers from `config.yml`.
- `xalicrates.luckychest.<crateId>` — optional per-crate permission when `lucky-chest.require-permission: true`.

### Quick LuckPerms Setup

Player nodes default to `true`. Negate any player feature you want disabled and assign staff nodes explicitly:

```text
# Optional: disable key sending for default players
/lp group default permission set xalicrates.keys.send false

# Moderators: alerts, inspection, lookup, take, and revoke
/lp group moderator permission set xalicrates.alerts true
/lp group moderator permission set xalicrates.admin true
/lp group moderator permission set xalicrates.admin.take true

# Admins: full access including giving keys, editing crates, and migrating
/lp group admin permission set xalicrates.alerts true
/lp group admin permission set xalicrates.place.bypass true
/lp group admin permission set xalicrates.admin true
/lp group admin permission set xalicrates.admin.give true
/lp group admin permission set xalicrates.admin.take true
/lp group admin permission set xalicrates.admin.edit true
/lp group admin permission set xalicrates.admin.migrate true
```
