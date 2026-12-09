# Commands and Permissions

Every command puts its verb first and reads left to right. Tab-completion and `/xalicrates help` automatically hide any command or section the sender does not have permission to execute.

## Root Commands and Aliases

| Command | Aliases | Base Permission | Behavior |
|---|---|---|---|
| `/xalicrates` | `/crates`, `/xcrates`, `/crate`, `/xcrate` | `xalicrates.use` | Opens the virtual crates hub (`menus.crates`), falling back to `help`. |
| `/xkeys` | `/keys`, `/cratekeys`, `/xcratekeys`, `/cratekey`, `/xcratekey` | `xalicrates.keys` | Shortcut mirroring `/xalicrates keys`. |
| `/xrewards` | `/rewards` | `xalicrates.preview` | Opens the crates hub when run without arguments, or previews `<crate>` when supplied. |

> [!NOTE]
> Arguments in `<>` are required; arguments in `[]` are optional. `<player|all>` accepts `all` to target every online player. Flags and modifiers after `<crate>` on `give`, `take`, `open`, `test`, and `migrate` may be written in **any order**. `-s`, `-silent`, and `--silent` are all accepted to suppress notifications or server-wide broadcasts.

---

## Player Commands

| Command | Permission | Description |
|---|---|---|
| `/xalicrates` | `xalicrates.use` | Opens the virtual crates XaliMenu hub. |
| `/xalicrates help` | `xalicrates.use` | Displays help sections available to the sender. |
| `/xalicrates preview <crate>` | `xalicrates.preview` | Opens the crate's XaliMenu reward preview (same as `/xrewards <crate>`). |
| `/xalicrates keys` | `xalicrates.keys` | Opens the virtual keys menu (falls back to chat list). |
| `/xalicrates keys list` | `xalicrates.keys` | Prints your virtual key and crate balances in chat. |
| `/xalicrates keys send <player> <crate> [amount]` | `xalicrates.keys.send` | Sends virtual keys to another player (`amount` defaults to `1`; requires `keys.allow-key-sending: true`). |
| `/xalicrates claim [all \| <crate> [all \| <amount>]]` | `xalicrates.claim` | Withdraws virtual keys into physical serialized key items (`claim` or `claim all` withdraws all keys; `claim <crate>` withdraws `1`). |
| `/xalicrates deposit [all \| <crate> [all \| <amount>]]` | `xalicrates.keys` | Deposits physical keys into virtual storage (`deposit` or `deposit all` deposits every key in your inventory; `deposit <crate>` deposits all keys of that crate; requires `virtual.allow-key-deposit: true`). |
| `/xalicrates history [limit]` | `xalicrates.history` | Opens your opening history menu, or prints `1..50` recent openings in chat when `[limit]` is specified. |
| `/xalicrates luckychest [on\|off]` | `xalicrates.luckychest.toggle` | Toggles or sets personal mining lucky-chest spawns. |
| `/xalicrates top [crate\|all] [period] [page]` | `xalicrates.top` | Shows top crate openers across all crates or one crate for any `Period` (`day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, `all`). Supports shorthand like `/xalicrates top week` or `/xalicrates top 2`. |

---

## Staff Commands: Keys, Crates, and Players

| Command | Permission | Description |
|---|---|---|
| `/xalicrates give <player\|all> <crate> [amount] [key\|crate] [physical\|virtual] [-s\|-silent]` | `xalicrates.admin.give` | Gives physical or virtual keys (default: `key`, `virtual` for offline players) or crates. Also accepts `<player> <amount> <crate>`. Max `2304` physical keys per player per command. `-s`/`-silent` skips target notifications (and silences self-targeted commands). |
| `/xalicrates take <player\|all> <crate> [amount] [key\|crate] [physical\|virtual] [-s\|-silent]` | `xalicrates.admin.take` | Takes physical or virtual keys or crates and reports the actual amount removed. Notifies online targets unless `-s`/`-silent` is passed. |
| `/xalicrates open <crate> [player\|all] [force] [-s\|-silent]` | `xalicrates.admin` | Opens a crate for yourself (when `<player>` is omitted) or for target player(s). `force` bypasses keys, cost, and cooldown; `-s`/`-silent` suppresses broadcasts. |
| `/xalicrates keys <player>` | `xalicrates.admin` | Lists an online or offline player's virtual keys and crates. |
| `/xalicrates history view <player> [limit]` | `xalicrates.admin` | Prints a player's recent crate openings in chat (default `15`, max `50`). |
| `/xalicrates list` | `xalicrates.admin` | Lists all loaded crates (enabled status, reward count, placed count) and any crates that failed to load. |
| `/xalicrates info <crate>` | `xalicrates.admin` | Displays a crate's settings, key rules, ground-item protection, counts, and any validation problems. |
| `/xalicrates enable\|disable <crate>` | `xalicrates.admin` | Emergency switch: turns a crate on or off immediately without reloading and persists `enabled` to its YAML file (backing up `.bak`). Disabled crates cannot be opened by any method. |
| `/xalicrates set <crate> [<world> <x> <y> <z>]` | `xalicrates.admin.edit` | Places a crate at the block or Nexo/ItemsAdder furniture you are looking at (within 6 blocks), or at explicit world coordinates. |
| `/xalicrates unset [all <crate>]` | `xalicrates.admin.edit` | Removes the placed crate you are looking at, or with `all <crate>` removes every placed instance of that crate. |

---

## Staff Commands: Files, Odds, Testing, and Key Ledger

| Command | Permission | Description |
|---|---|---|
| `/xalicrates create <id>` | `xalicrates.admin.edit` | Creates a new crate file `crates/<id>.yml`. |
| `/xalicrates clone <crate> <id>` | `xalicrates.admin.edit` | Duplicates an existing crate file under a new ID. |
| `/xalicrates delete <crate> [confirm]` | `xalicrates.admin.edit` | Without `confirm`, reports what would be deleted (including placed count). With `confirm`, removes placed instances and renames the file to `.bak`. |
| `/xalicrates add reward <crate> [weight]` | `xalicrates.admin.edit` | Creates a new reward in `<crate>` giving the item in your main hand (default weight `10`). |
| `/xalicrates odds <crate>` | `xalicrates.admin` | Lists every reward sorted by weight with exact chance, weight, and rarity. |
| `/xalicrates simulate <crate> [rolls]` | `xalicrates.admin` | Simulates `1..1,000,000` rolls (default `10,000`) without granting items and compares actual outcomes against expected percentages (top 12 shown). |
| `/xalicrates test <crate> <reward> [player] [dry] [-s\|-silent]` | `xalicrates.admin.give` | Tests delivering `<reward>` and playing its effects without consuming keys, cooldowns, win caps, or recording history. Pass `dry` (`--dry-run` / `-dry`) to inspect resolved odds, fallback, items, and expanded commands without running them. |
| `/xalicrates grant <player> <crate> <reward>` | `xalicrates.admin.give` | Directly grants a single reward to an online player without a key, opening effects, or history entry. |
| `/xalicrates placed [crate] [page]` | `xalicrates.admin` | Lists placed crates (12 per page). Senders with `xalicrates.admin.edit` can click entries to teleport. |
| `/xalicrates reset cooldown <player> [crate]` | `xalicrates.admin` | Clears a player's active crate cooldowns (online or offline). |
| `/xalicrates reset wins <all\|player> [crate] [reward]` | `xalicrates.admin` | Clears per-player `max-wins` counters, or with `all` clears all player + `global-max-wins` counters. |
| `/xalicrates lookup [key <serial> \| player <player>]` | `xalicrates.admin` | With no arguments, inspects the physical key in your main hand. `key <serial>` looks up by serial prefix; `player <player>` shows the newest 12 keys issued to that player. |
| `/xalicrates revoke <serial>` | `xalicrates.admin.take` | Revokes an unused physical key (requires at least 8 non-hyphen serial characters matching a single key). |

---

## Staff Commands: Editors, Extensions, Migration, and Maintenance

| Command | Permission | Description |
|---|---|---|
| `/xalicrates editor [crate]` | `xalicrates.admin.edit` | Opens the non-editable in-game admin crate editor. |
| `/xalicrates web [crate] [auto-reload]` / `web stop` | `xalicrates.admin.edit` | Starts or stops a live web editor session (`crate` and `auto-reload` in any order). |
| `/xalicrates share [readonly] [crate]` / `share stop` | `xalicrates.admin.edit` | Starts or stops a shared web editor link whose saves are held in `/xalicrates edits` (or disabled with `readonly`). |
| `/xalicrates edits [inspect\|apply\|drop <id>]` | `xalicrates.admin.edit` | Lists, inspects, applies (+ reloads), or discards held web editor saves. |
| `/xalicrates errors` | `xalicrates.admin` | Lists all configuration errors and warnings from the last load. |
| `/xalicrates menus reset [menu]` | `xalicrates.admin` | Restores one shipped menu (`crates`, `multi`, `preview`, `keys`, `history`) or all of them, keeping your file as `<name>.conf.bak`. |
| `/xalicrates animations reset [animation]` | `xalicrates.admin` | Restores one of the 11 shipped animation files or all of them, keeping your file as `<id>.yml.bak`. |
| `/xalicrates extensions [list\|info <id>\|reload]` | `xalicrates.admin` | Lists installed code extensions, inspects one extension's registered hooks, or reloads all extension jars in `plugins/XaliCrates/extensions/`. |
| `/xalicrates reload` | `xalicrates.admin` | Reloads `config.yml`, language files, crates, animations, holograms, leaderboards, notifies extensions (`onReload()`), and fires `CrateReloadEvent`. |
| `/xalicrates debug [on\|off]` | `xalicrates.admin` | Toggles or sets debug logging. |
| `/xalicrates particles [on\|off]` | `xalicrates.admin` | Toggles or sets ambient crate particles. |
| `/xalicrates migrate <specializedcrates\|crazycrates\|excellentcrates> [path] [--dry-run] [--overwrite] [--skip-data]` | `xalicrates.admin.migrate` | Migrates crate configs, placed crates, and player data from another crate plugin. |

---

## Permissions

### Registered Permission Nodes

XaliCrates registers all 16 permission nodes automatically on startup:

| Node | Default | Grants |
|---|---|---|
| `xalicrates.use` | `true` | Base `/xalicrates` hub and `/xalicrates help`. |
| `xalicrates.keys` | `true` | `/xkeys`, `/xalicrates keys`, `/xalicrates keys list`, and `/xalicrates deposit`. |
| `xalicrates.keys.send` | `true` | `/xalicrates keys send`. |
| `xalicrates.claim` | `true` | `/xalicrates claim`. |
| `xalicrates.preview` | `true` | `/xalicrates preview` and `/xrewards`. |
| `xalicrates.history` | `true` | `/xalicrates history`. |
| `xalicrates.top` | `true` | `/xalicrates top`. |
| `xalicrates.luckychest` | `true` | Eligibility to spawn mining lucky chests. |
| `xalicrates.luckychest.toggle` | `true` | `/xalicrates luckychest [on\|off]`. |
| `xalicrates.place.bypass` | `op` | Bypass block-placement restrictions for static crate items. |
| `xalicrates.alerts` | `op` | Receive anti-dupe alerts when a copied, forged, or revoked physical key is used. |
| `xalicrates.admin` | `op` | `list`, `info`, `enable`, `disable`, `open`, `keys <player>`, `history view`, `odds`, `simulate`, `placed`, `reset cooldown`, `reset wins`, `lookup`, `errors`, `menus reset`, `animations reset`, `extensions`, `reload`, `debug`, `particles`, creative key usage, and sneak-breaking placed crates to remove them. |
| `xalicrates.admin.give` | `op` | `give`, `test`, `grant`, and in-game editor buttons that give keys, crates, or rewards. |
| `xalicrates.admin.take` | `op` | `take` and `revoke`. |
| `xalicrates.admin.edit` | `op` | `create`, `clone`, `delete`, `add reward`, `set`, `unset`, `editor`, `web`, `share`, `edits`, and clickable teleport in `placed`. |
| `xalicrates.admin.migrate` | `op` | `migrate`. |

### Dynamic Per-Config Permission Nodes

Additional nodes are checked automatically when configured in `config.yml` or `crates/<id>.yml`:

- `crate.permission` — required to open a specific crate.
- `cooldown.bypass-permission` — bypasses that crate's cooldown.
- `reroll.permission` / `reroll.free-permission` — gates rerolling or makes rerolls free.
- `rewards.<id>.fallback.permission` / `fallback.bypass-permission` — triggers or bypasses a fallback reward.
- `luck[].permission` — applies permission-based reward weight multipliers from `config.yml`.
- `xalicrates.luckychest.<crateId>` — optional crate-specific lucky-chest permission when `lucky-chest.require-permission: true`.
