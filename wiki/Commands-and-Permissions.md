# Commands and Permissions

Commands start with the action word and read left to right. Tab-completion hides commands a player cannot run, and `/xalicrates help` filters command sections by permission group.

## Root Commands and Aliases

| Command | Aliases | Base Permission | Behavior |
|---|---|---|---|
| `/xalicrates` | `/crates`, `/xcrates`, `/crate`, `/xcrate` | `xalicrates.use` | Opens the virtual crates hub (`menus.crates`), or prints help if unavailable. |
| `/xkeys` | `/keys`, `/cratekeys`, `/xcratekeys`, `/cratekey`, `/xcratekey` | `xalicrates.keys` | Shortcut for `/xalicrates keys`. |
| `/xrewards` | `/rewards` | `xalicrates.preview` | Opens the crates hub without arguments, or previews `<crate>`. |

> [!NOTE]
> `<>` marks required arguments and `[]` marks optional ones. `<player|all>` accepts `all` for every online player. Optional flags on `give`, `take`, and `open` (after `<crate>`), `test` (after `<crate> <reward>`), and `migrate` (after `<source>`) can go in **any order**. Add `-s`, `-silent`, or `--silent` to hide chat notices or broadcasts.

## Common Command Examples

```text
# Give 1 physical key (physical is the default)
/xalicrates give Alex mythic 1 physical

# Give 3 virtual keys silently (great for vote plugins or web stores — works offline)
/xalicrates give Alex vote 3 virtual -s

# Give 1 virtual key to every online player
/xalicrates give all event 1 virtual

# Give a dynamic physical crate item
/xalicrates give Alex starter_box 1 crate physical

# Place or remove a crate at the block or custom furniture you look at
/xalicrates set mythic
/xalicrates unset
/xalicrates unset all mythic

# Preview rewards, view base odds, or simulate 10,000 rolls
/xalicrates preview mythic
/xalicrates odds mythic
/xalicrates simulate mythic 10000

# Dry-run a reward without giving items or running commands
/xalicrates test mythic mythic_sword Alex dry

# Inspect the key in your hand or cancel an unused key by its 8-character ID
/xalicrates lookup
/xalicrates revoke a1b2c3d4
```

**What you see in-game for `/xalicrates odds mythic` and `/xalicrates test mythic mythic_sword Alex dry`:**

```text
> /xalicrates odds mythic
XALICRATES > Odds of Mythic Crate
diamonds 90.91% (weight 50.0, common)
mythic_sword 9.09% (weight 5.0, mythic)

> /xalicrates test mythic mythic_sword Alex dry
XALICRATES > Reward test: mythic_sword (Mythic Crate, Alex, dry-run)
Chance: 9.09% (base 9.09%, weight 5) | Rarity: MYTHIC | Obtainable: yes
Wins: 0/1 player | 2/10 global
Items: 1 | Commands: 0 | Linked: none | Effects: skipped (dry-run)
```

## Player Commands

| Command | Permission | Description |
|---|---|---|
| `/xalicrates` | `xalicrates.use` | Opens the virtual crates XaliMenu hub. |
| `/xalicrates help` | `xalicrates.use` | Shows command sections for your permission level (player vs staff groups). |
| `/xalicrates preview <crate>` | `xalicrates.preview` | Opens the crate's reward preview menu (same as `/xrewards <crate>`). |
| `/xalicrates keys` | `xalicrates.keys` | Opens your virtual keys menu (or lists them in chat). |
| `/xalicrates keys list` | `xalicrates.keys` | Prints your virtual keys and crates in chat. |
| `/xalicrates keys send <player> <crate> [amount]` | `xalicrates.keys.send` | Sends virtual keys to another player (`amount` defaults to `1`; requires `keys.allow-key-sending: true`). |
| `/xalicrates claim [all \| <crate> [all \| <amount>]]` | `xalicrates.claim` | Turns virtual keys into tracked physical keys (`claim` / `claim all` claims everything; `claim <crate>` claims `1`). |
| `/xalicrates deposit [all \| <crate> [all \| <amount>]]` | `xalicrates.keys` | Turns physical keys into virtual keys (`deposit` / `deposit all` deposits everything; `deposit <crate>` deposits all keys for that crate; requires `virtual.allow-key-deposit: true`). |
| `/xalicrates history [limit]` | `xalicrates.history` | Opens your opening history menu, or prints `1..50` recent opens in chat when `[limit]` is given. |
| `/xalicrates luckychest [on\|off]` | `xalicrates.luckychest.toggle` | Turns your personal mining lucky chests on or off. |
| `/xalicrates top [crate\|all] [period] [page]` | `xalicrates.top` | Shows top crate openers for any period (`day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, `all`). Shortcuts like `/xalicrates top week` or `/xalicrates top 2` work too. |

## Staff Commands: Keys, Crates, and Players

| Command | Permission | Description |
|---|---|---|
| `/xalicrates give <player\|all> <crate> [amount] [key\|crate] [physical\|virtual] [-s\|-silent]` | `xalicrates.admin.give` | Gives keys or crates (`key` and `physical` are the defaults; `keys` and `crates` also work). Refuses offline players unless you pass `virtual`. Also accepts `<player> <amount> <crate>`. Rejects over `2,304` (`36 slots x 64`) physical items per player per command. `-s` hides target notices. |
| `/xalicrates take <player\|all> <crate> [amount] [key\|crate] [physical\|virtual] [-s\|-silent]` | `xalicrates.admin.take` | Removes physical or virtual keys or crates and reports how many were removed. Refuses offline players unless you pass `virtual`, and caps physical takes at `2,304` per command. Notifies online players unless `-s` is set. |
| `/xalicrates open <crate> [player\|all] [force] [-s\|-silent]` | `xalicrates.admin` | Opens a crate for yourself or other players. `force` skips keys, costs, and cooldowns; `-s` hides broadcasts. |
| `/xalicrates keys <player>` | `xalicrates.admin` | Shows an online or offline player's virtual keys and crates. |
| `/xalicrates history view <player> [limit]` | `xalicrates.admin` | Prints a player's recent crate openings in chat (default `15`, max `50`). |
| `/xalicrates list` | `xalicrates.admin` | Lists all loaded crates (status, rewards, placed count) and any failed crates. |
| `/xalicrates info <crate>` | `xalicrates.admin` | Shows a crate's settings, key rules, ground protection, counts, and validation warnings. |
| `/xalicrates enable\|disable <crate>` | `xalicrates.admin` | Turns a crate on or off right away and updates its YAML file (backing up `.bak`). |
| `/xalicrates set <crate> [<world> <x> <y> <z>]` | `xalicrates.admin.edit` | Places a crate at the block or Nexo/ItemsAdder furniture you are looking at (within 6 blocks), or at coordinates. |
| `/xalicrates unset [all <crate>]` | `xalicrates.admin.edit` | Unbinds the placed crate you are looking at, or every placed copy of `<crate>` with `all`. Leaves the block in place (unlike sneak-breaking). |

## Staff Commands: Files, Odds, Testing, and Key Ledger

| Command | Permission | Description |
|---|---|---|
| `/xalicrates create <id>` | `xalicrates.admin.edit` | Creates a new `crates/<id>.yml` file. |
| `/xalicrates clone <crate> <id>` | `xalicrates.admin.edit` | Copies an existing crate file under a new `<id>`. |
| `/xalicrates delete <crate> [confirm]` | `xalicrates.admin.edit` | Without `confirm`, previews what will be deleted. With `confirm`, unbinds placed crate records (leaving blocks in place) and renames the file to `.bak`. |
| `/xalicrates add reward <crate> [weight]` | `xalicrates.admin.edit` | Adds the item in your main hand as a new reward in `<crate>` (default weight `10`). |
| `/xalicrates odds <crate>` | `xalicrates.admin` | Lists rewards sorted by weight with **base win chances** and rarities. For luck boosts and win-cap odds for a specific player, use `/xalicrates test <crate> <reward> <player> dry` or `%xcrates_reward_chance_...%`. |
| `/xalicrates simulate <crate> [rolls]` | `xalicrates.admin` | Simulates `1..1,000,000` rolls (default `10,000`) and compares results against base odds (top 12 shown). |
| `/xalicrates test <crate> <reward> [player] [dry] [-s\|-silent]` | `xalicrates.admin.give` | Tests reward delivery and effects without using keys, cooldowns, win limits, or history. `dry` (`--dry-run` / `-dry`) previews player-adjusted odds, fallback, items, and commands without giving anything. |
| `/xalicrates grant <player> <crate> <reward>` | `xalicrates.admin.give` | Gives one reward directly to an online player without keys, effects, or history. |
| `/xalicrates placed [crate [page]]` | `xalicrates.admin` | Lists placed crates (12 per page). Players with `xalicrates.admin.edit` can click entries to teleport. |
| `/xalicrates reset cooldown <player> [crate]` | `xalicrates.admin` | Clears active crate cooldowns for an online or offline player. |
| `/xalicrates reset wins <all\|player> [crate] [reward]` | `xalicrates.admin` | Clears per-player `max-wins`, or clears all player and `global-max-wins` counters with `all`. |
| `/xalicrates lookup [key <serial> \| player <player>]` | `xalicrates.admin` | With no args, inspects the physical key in your main hand. `key <serial>` searches by a serial prefix (the first few characters of a key's unique ID); `player <player>` shows the newest 12 keys issued. |
| `/xalicrates revoke <serial>` | `xalicrates.admin.take` | Cancels an unused physical key (needs at least 8 characters matching one key). |

## Staff Commands: Editors, Extensions, Migration, and Maintenance

| Command | Permission | Description |
|---|---|---|
| `/xalicrates editor [crate]` | `xalicrates.admin.edit` | Opens the in-game admin crate editor. |
| `/xalicrates web [crate] [auto-reload]` / `web stop` | `xalicrates.admin.edit` | Starts or stops a browser editor session. See [Web Editor and Migration](Web-Editor-and-Migration). |
| `/xalicrates share [readonly] [crate]` / `share stop` | `xalicrates.admin.edit` | Starts or stops a shared web editor link (saves wait in `/xalicrates edits`, or are disabled with `readonly`). |
| `/xalicrates edits [inspect\|apply\|drop <id>]` | `xalicrates.admin.edit` | Lists, inspects, applies, or discards pending web editor saves. |
| `/xalicrates errors` | `xalicrates.admin` | Lists config errors and warnings from the last load. |
| `/xalicrates menus reset [menu]` | `xalicrates.admin` | Restores one default menu (`crates`, `multi`, `preview`, `keys`, `history`) or all of them, keeping old copies as `.conf.bak`. |
| `/xalicrates animations reset [animation]` | `xalicrates.admin` | Restores one of the 11 default animation files or all of them, keeping old copies as `.yml.bak`. |
| `/xalicrates extensions [list\|info <id>\|reload]` | `xalicrates.admin` | Lists extensions (states: `registered`, `waiting for ...`, `skipped`, `failed: ...`), inspects one extension's hooks, or reloads jars in `plugins/XaliCrates/extensions/`. |
| `/xalicrates reload` | `xalicrates.admin` | Reloads `config.yml`, language files, crates, animations, holograms, leaderboards, item protection, and the web editor server, and calls `onReload()` on extensions. |
| `/xalicrates debug [on\|off]` | `xalicrates.admin` | Turns console debug logging on or off. |
| `/xalicrates particles [on\|off]` | `xalicrates.admin` | Turns ambient crate particles on or off. |
| `/xalicrates migrate <specializedcrates\|crazycrates\|excellentcrates> [path] [--dry-run] [--overwrite] [--skip-data]` | `xalicrates.admin.migrate` | Imports configs, placed crates, and player data from another crate plugin. |

## Permissions

### Registered Permission Nodes

All 16 permission nodes register automatically at startup:

| Node | Default | What It Grants |
|---|---|---|
| `xalicrates.use` | `true` | `/xalicrates` hub and `/xalicrates help`. |
| `xalicrates.keys` | `true` | `/xkeys`, `/xalicrates keys`, `/xalicrates keys list`, and `/xalicrates deposit`. |
| `xalicrates.keys.send` | `true` | `/xalicrates keys send`. |
| `xalicrates.claim` | `true` | `/xalicrates claim`. |
| `xalicrates.preview` | `true` | `/xalicrates preview` and `/xrewards`. |
| `xalicrates.history` | `true` | `/xalicrates history`. |
| `xalicrates.top` | `true` | `/xalicrates top`. |
| `xalicrates.luckychest` | `true` | Ability to spawn mining lucky chests. |
| `xalicrates.luckychest.toggle` | `true` | `/xalicrates luckychest [on\|off]`. |
| `xalicrates.place.bypass` | `op` | Placing a crate item creates a working crate instead of a normal block. |
| `xalicrates.alerts` | `op` | Receives anti-dupe alerts when someone tries a copied, forged, or revoked key. |
| `xalicrates.admin` | `op` | `list`, `info`, `enable`, `disable`, `open`, `keys <player>`, `history view`, `odds`, `simulate`, `placed`, `reset cooldown`, `reset wins`, `lookup`, `errors`, `menus reset`, `animations reset`, `extensions`, `reload`, `debug`, `particles`, Creative-mode key usage, and sneak-breaking placed crates. |
| `xalicrates.admin.give` | `op` | `give`, `test`, `grant`, and in-game editor buttons that give keys, crates, or rewards. |
| `xalicrates.admin.take` | `op` | `take` and `revoke`. |
| `xalicrates.admin.edit` | `op` | `create`, `clone`, `delete`, `add reward`, `set`, `unset`, `editor`, `web`, `share`, `edits`, and click-to-teleport in `placed`. |
| `xalicrates.admin.migrate` | `op` | `migrate`. |

### Dynamic Config Permission Nodes

These permissions work automatically whenever you set them in `config.yml` or `crates/<id>.yml` (see [Crates and Rewards](Crates-and-Rewards) and [Configuration](Configuration)):

- `permission` *(top-level key in `crates/<id>.yml`)* — required to open the crate.
- `cooldown.bypass-permission` — skips the crate's cooldown.
- `reroll.permission` / `reroll.free-permission` — allows rerolling or makes rerolls free.
- `rewards.<id>.fallback.permission` / `fallback.bypass-permission` — triggers or skips a fallback reward.
- `luck[].permission` — grants luck weight boosts from `config.yml`.
- `xalicrates.luckychest.<crateId>` — per-crate mining permission when `lucky-chest.require-permission: true`.

### Quick LuckPerms Setup

Player permissions default to `true`. Negate any player command you want to hide, and grant staff permissions directly:

```text
# Optional: disable player-to-player key sending
/lp group default permission set xalicrates.keys.send false

# Trusted senior staff: anti-dupe alerts, take/revoke, plus xalicrates.admin
# (Note: xalicrates.admin also grants force-open, enable/disable, reset wins, reload, and sneak-breaking crates)
/lp group moderator permission set xalicrates.alerts true
/lp group moderator permission set xalicrates.admin true
/lp group moderator permission set xalicrates.admin.take true

# Admins: full access including giving keys, editing crates, and migration
/lp group admin permission set xalicrates.alerts true
/lp group admin permission set xalicrates.place.bypass true
/lp group admin permission set xalicrates.admin true
/lp group admin permission set xalicrates.admin.give true
/lp group admin permission set xalicrates.admin.take true
/lp group admin permission set xalicrates.admin.edit true
/lp group admin permission set xalicrates.admin.migrate true
```
