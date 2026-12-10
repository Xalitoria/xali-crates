# XaliCrates

**XaliCrates** is a Folia-safe Paper crate plugin with physical, virtual, shared/universal keys, placed, entity, and mining lucky-chest crates, provided opening animations (`instant`, `open-chest`, `roulette`, `csgo`, `slot-machine`, `match`, `choose`, `menu`, `enclose`, `discover`, `discover-eula`, `starburst`) plus custom stage-based YAML animations, post-roll Claim/Reroll with scaling costs, per-player/global win caps, luck multipliers, multi-reward bonus chances, period leaderboards, customizable player-facing menus via [XaliMenu](../menu/README.md), optional full-inventory overflow and ad-hoc reward storage via [XaliRedeem](../redeem/README.md), a non-editable in-game admin editor, a live [web editor](editor/README.md), and migrators from SpecializedCrates, CrazyCrates, and ExcellentCrates.

## Contents

- [Architecture](#architecture)
- [Dependencies](#dependencies)
- [Commands](#commands)
- [Permissions](#permissions)
- [Configuration](#configuration)
- [In-game editor](#in-game-editor)
- [Physical keys](#physical-keys)
- [Ground-item protection](#ground-item-protection)
- [XaliMenu integration](#xalimenu-integration)
- [XaliRedeem integration](#xaliredeem-integration)
- [Holograms](#holograms)
- [Hiding players near a crate](#hiding-players-near-a-crate)
- [Migration from other crate plugins](#migration-from-other-crate-plugins)
- [Placeholders](#placeholders)
- [Tests](#tests)
- [See also](#see-also)

## Architecture

| Part | Group / Package | Role |
|---|---|---|
| `crates/api` | `net.xalitoria.crates` | Java/Bukkit-only public API (`XaliCratesApi`, `CrateInfo`, `RewardInfo`, `PlacedCrateInfo`, and Bukkit events). Enforced by `AddonSurface`. |
| `crates/paper` | `mc.xalitoria.crates.paper` | Paper/Folia plugin: database repositories, weighted roller, animations & reroll GUI, holograms (through a hologram plugin, packets, or native `TextDisplay`), non-editable admin GUI, web editor server/relay, and SpecializedCrates/CrazyCrates/ExcellentCrates migrators. |
| `crates/editor` | `com.xalitoria.crates.editor` | Schema generator (`:crates:editor:schema` -> `web/schema.json`) and zero-build static web editor sharing `editor-core`. |

## Dependencies

- **Required**: `XaliMenu` 0.8.0 or newer — renders all player-facing menus (virtual crates hub, multi-crates, reward previews, virtual keys, and opening history) from customizable `.conf` files. Admin in-game crate editor screens (`gui/editor/`) are hardcoded non-editable Bukkit inventories owned by XaliCrates.
- **Optional**: `XaliRedeem` (stores overflow items and `redeem.mode: ALWAYS` dynamic rewards as pending rewards without static voucher configs), `Vault` / `VaultUnlocked`, `PlaceholderAPI`, `Nexo` and `ItemsAdder` (custom items, title glyphs, custom blocks, and single/multi-block furniture crates), `HeadDatabase`. For [holograms](#holograms): `DecentHolograms`, `CMI`, `HolographicDisplays`, `packetevents`, `ProtocolLib`.

## Commands

Main command: `/xalicrates` (also `/crates`, `/xcrates`, `/crate`, `/xcrate`).
Standalone commands: `/xkeys` (also `/keys`, `/cratekeys`, `/xcratekeys`, `/cratekey`, `/xcratekey`), `/xrewards` (also `/rewards`).

Every command puts its verb first and reads from left to right (`give <player> <crate> 5 virtual -s`, `open <crate> force -s`). A node is hidden from tab completion and `help` for a sender who may not run it, and `help` lists only the sections a sender holds a permission for. Arguments in `<>` are required, in `[]` optional; `<player|all>` accepts `all` for everyone online. Flags and modifiers after `<crate>` on `give`, `take`, and `open` can be written in any order, and `-s` / `-silent` suppresses target notifications (or server-wide broadcasts on `open`; when targeting yourself with `give`/`take`, it silences feedback completely).

**Player**

| Command | Permission | What it does |
|---|---|---|
| `/xalicrates` | `xalicrates.use` | Opens the virtual crates XaliMenu hub. |
| `/xalicrates help` | `xalicrates.use` | Lists the commands the sender may run. |
| `/xalicrates preview <crate>` / `/xrewards [crate]` | `xalicrates.preview` | Opens the crate's XaliMenu reward preview (or the hub when omitted on `/xrewards`). |
| `/xalicrates keys [list\|send <player> <crate> [amount]]` / `/xkeys` | `xalicrates.keys` | Opens the virtual keys menu, lists balances, or sends virtual keys (`xalicrates.keys.send`; amount defaults to `1`). |
| `/xalicrates claim [crate [amount\|all]]` | `xalicrates.claim` | Withdraws virtual keys into physical key items (`claim` / `claim all` withdraws everything; `claim <crate>` withdraws 1). |
| `/xalicrates deposit [crate [amount\|all]]` | `xalicrates.keys` | Deposits physical keys into virtual storage (`deposit` / `deposit all` deposits every key in your inventory; `deposit <crate>` deposits all keys of that crate). |
| `/xalicrates history [limit]` | `xalicrates.history` | Opens the opening history menu, or prints your recent crate openings in chat. |
| `/xalicrates luckychest [on\|off]` | `xalicrates.luckychest.toggle` | Toggles or sets personal mining-spawned lucky chests. |
| `/xalicrates top [crate\|all] [period] [page]` | `xalicrates.top` | Shows top crate openers across all crates or one crate for any `Period` (`day`, `week`, `month`, `year`, `rolling_*`, `all`). |

**Staff: keys, crates, and players**

| Command | Permission | What it does |
|---|---|---|
| `/xalicrates give <player\|all> <crate> [amount] [key\|crate] [physical\|virtual] [-s\|-silent]` | `xalicrates.admin.give` | Gives physical or virtual keys (default) or crates. Modifiers after `<crate>` come in any order (`give Notch starter 5 virtual -s`, `give Notch starter crate virtual`). Offline players require `virtual`. `-s`/`-silent` skips notifying recipients (and silences self-targeted commands). |
| `/xalicrates take <player\|all> <crate> [amount] [key\|crate] [physical\|virtual] [-s\|-silent]` | `xalicrates.admin.take` | Takes physical or virtual keys (default) or crates, reporting the actual amount removed. Notifies online targets unless `-s`/`-silent` is passed. |
| `/xalicrates open <crate> [player\|all] [force] [-s\|-silent]` | `xalicrates.admin` | Opens a crate for yourself (when `<player>` is omitted) or for players; `force` skips keys, cost, and cooldown; `-s`/`-silent` suppresses server-wide crate broadcasts. |
| `/xalicrates keys <player>` | `xalicrates.admin` | Lists a player's virtual keys and crates, online or offline. |
| `/xalicrates history view <player> [limit]` | `xalicrates.admin` | Prints a player's recent crate openings in chat (default 15). |
| `/xalicrates list` | `xalicrates.admin` | Lists the crates, whether each is on, its rewards and how many stand in worlds, and the ones that did not load. |
| `/xalicrates info <crate>` | `xalicrates.admin` | Shows one crate and its configuration problems. |
| `/xalicrates enable\|disable <crate>` | `xalicrates.admin` | Emergency switch: turns a crate off (or on) at once, with no reload, and saves `enabled` to its file so it stays that way after a restart. A disabled crate cannot be opened (by command, key click or menu), and is left out of the menus that list only enabled crates. |
| `/xalicrates set <crate> [<world> <x> <y> <z>]` | `xalicrates.admin.edit` | Places a crate on the block or Nexo/ItemsAdder furniture you look at (anchored at the furniture's base so every barrier and entity hitbox works), or at a position. |
| `/xalicrates unset [all <crate>]` | `xalicrates.admin.edit` | Removes the placed crate (block or Nexo/ItemsAdder furniture) you look at, or with `all` every placed instance of a crate. |

**Staff: crates as files, odds and keys**

| Command | Permission | What it does |
|---|---|---|
| `/xalicrates create <id>` | `xalicrates.admin.edit` | Makes a new crate file. |
| `/xalicrates clone <crate> <id>` | `xalicrates.admin.edit` | Copies a crate. |
| `/xalicrates delete <crate> [confirm]` | `xalicrates.admin.edit` | Deletes a crate and its placed instances; without `confirm` it only says what would go. The file is kept as `.bak`. |
| `/xalicrates add reward <crate> [weight]` | `xalicrates.admin.edit` | Makes a reward that gives the item in your main hand (weight `10` by default). |
| `/xalicrates odds <crate>` | `xalicrates.admin` | Lists the rewards with their chance, weight and rarity. |
| `/xalicrates simulate <crate> [rolls]` | `xalicrates.admin` | Rolls the crate (10000 times by default, at most a million) without giving anything, and compares what came out with the chances. |
| `/xalicrates test <crate> <reward> [player] [dry] [-s\|-silent]` | `xalicrates.admin.give` | Tests a reward on yourself (or `[player]`): delivers the reward and plays its opening/rarity effects without consuming keys, cooldowns, win caps, or recording history. Pass `dry` (`--dry-run`) to inspect resolved chances, fallback, items, and expanded commands without running them, or `-s`/`-silent` to suppress broadcasts/public effects. |
| `/xalicrates grant <player> <crate> <reward>` | `xalicrates.admin.give` | Gives one reward to an online player, without a key, effects or a history entry. |
| `/xalicrates placed [crate] [page]` | `xalicrates.admin` | Lists the placed crates; with `xalicrates.admin.edit`, click one to teleport. |
| `/xalicrates reset cooldown <player> [crate]` | `xalicrates.admin` | Clears a player's cooldowns, online or offline. |
| `/xalicrates reset wins <player\|all> [crate] [reward]` | `xalicrates.admin` | Clears per-player (or all + global) reward `max-wins` / `global-max-wins` counters. |
| `/xalicrates lookup` / `lookup key <serial>` / `lookup player <player>` | `xalicrates.admin` | Shows who a [physical key](#physical-keys) (the one in your hand, or by the start of its serial) was made for and who used it, or the newest keys made for a player. |
| `/xalicrates revoke <serial>` | `xalicrates.admin.take` | Cancels an unused physical key (at least eight characters of its serial, matching one key). |

**Staff: editors and the plugin**

| Command | Permission | What it does |
|---|---|---|
| `/xalicrates editor [crate]` | `xalicrates.admin.edit` | Opens the hardcoded, non-editable in-game admin crate editor. |
| `/xalicrates web [crate] [auto-reload]` / `web stop` | `xalicrates.admin.edit` | Opens an encrypted live web editor session (`auto-reload` and `<crate>` work in either order). |
| `/xalicrates share [readonly] [crate]` / `share stop` | `xalicrates.admin.edit` | Shares a web editor link whose saves are held for admin approval (`readonly` and `<crate>` work in either order). |
| `/xalicrates edits [inspect\|apply\|drop <id>]` | `xalicrates.admin.edit` | Lists, inspects, approves or discards the held edits. |
| `/xalicrates errors` | `xalicrates.admin` | Shows the configuration problems found at the last load. |
| `/xalicrates menus reset [menu]` | `xalicrates.admin` | Puts the shipped menu, or every one, back, keeping your file as `<name>.conf.bak`. |
| `/xalicrates animations reset [animation]` | `xalicrates.admin` | Restores a provided animation file (`csgo`, `roulette`, `slot-machine`, `match`, `choose`, `menu`, `enclose`, `discover`, `discover-eula`, `open-chest`, `starburst`), or all of them, keeping any previous file as `<id>.yml.bak`. |
| `/xalicrates extensions [list\|info <id>\|reload]` | `xalicrates.admin` | Lists installed code extensions in `plugins/XaliCrates/extensions/`, inspects what an extension registers, or reloads all extension jars. |
| `/xalicrates reload` / `debug [on\|off]` / `particles [on\|off]` | `xalicrates.admin` | Reloads the configuration, toggles or sets debug logging, toggles or sets ambient crate particles. |
| `/xalicrates migrate specializedcrates\|crazycrates\|excellentcrates [path] [--dry-run] [--overwrite] [--skip-data]` | `xalicrates.admin.migrate` | Migrates crate configs, placed crates, and player data from SpecializedCrates, CrazyCrates, or ExcellentCrates. The path and flags can come in any order. |

## Permissions

| Node | Default | Meaning |
|---|---|---|
| `xalicrates.use` | `true` | Base `/xalicrates` command. |
| `xalicrates.keys` | `true` | View and deposit virtual keys. |
| `xalicrates.keys.send` | `true` | Send virtual keys to other players. |
| `xalicrates.claim` | `true` | Withdraw virtual keys as physical items. |
| `xalicrates.preview` | `true` | Preview crate rewards. |
| `xalicrates.history` | `true` | View personal opening history. |
| `xalicrates.top` | `true` | View crate opening leaderboards (`/xalicrates top`). |
| `xalicrates.luckychest` | `true` | Eligible to spawn lucky chests while mining. |
| `xalicrates.luckychest.toggle` | `true` | Toggle personal lucky chest spawns. |
| `xalicrates.place.bypass` | `op` | Bypass block-placement restrictions for static crates. |
| `xalicrates.alerts` | `op` | Told when a copied, forged or revoked key is used. |
| `xalicrates.admin` | `op` | Looking and switching: `list`, `info`, `enable`, `disable`, `open`, `keys <player>`, `history view <player>`, `odds`, `simulate`, `placed`, `reset cooldown`, `reset wins`, `lookup`, `errors`, `menus reset`, `animations reset`, `extensions`, `reload`, `debug`, `particles`, and sneak-breaking placed crates to remove them. |
| `xalicrates.admin.give` | `op` | `give` (physical or virtual keys and crates), `test`, and `grant`. |
| `xalicrates.admin.take` | `op` | `take` (physical or virtual keys and crates) and `revoke`. |
| `xalicrates.admin.edit` | `op` | Changing what is in the world and the files: `create`, `clone`, `delete`, `add reward`, `set`, `unset`, the in-game editor, the web editor, `share` and `edits`. |
| `xalicrates.admin.migrate` | `op` | Run migration commands. |

## Configuration

- `plugins/XaliCrates/config.yml` — global settings, written with its defaults on the first start (`database`, `keys`, `crates`, `lucky-chest`, `virtual`, `menus`, `redeem`, `holograms`, `particles`, `history`, `animations`, `editor`).
- `plugins/XaliCrates/language/<lang>.yml` — all player messages.
- `plugins/XaliCrates/crates/<id>.yml` — one typed YAML file per crate or multi-crate.
- `plugins/XaliCrates/animations/<id>.yml` — editable animation definitions supporting custom stage-based inventory grids (`type: STAGES`, 9-column grids per stage), all provided procedural engines (`type: CSGO`, `ROULETTE`, `SLOT_MACHINE`, `MATCH`, `CHOOSE`, `MENU`, `ENCLOSE`, `DISCOVER`, `DISCOVER_EULA`, `OPEN_CHEST`), and reusable code extension presets (`type: EXTENSION`, `extension: "<namespace>:<name>"`, `settings: {}`). Missing provided animation files are seeded on startup from `config.yml` `animations.*` when `animations.write-defaults: true` (never overwriting existing files) and can be duplicated into custom variants (e.g. `vip-csgo.yml`) or restored via `/xalicrates animations reset [animation]`. Supports optional animation-level and per-stage `inventory-title` updated in place without resetting the player's cursor, with colors, MiniMessage, Nexo/ItemsAdder glyphs, PlaceholderAPI, built-in `util` player placeholders `{player_...}`, and `%crate%`, `%player%`, `%stage%`, `%stages%`.
- `plugins/XaliCrates/extensions/*.jar` — optional code extension jars (same model as XaliMenu extensions) that register custom animations (`CrateAnimationFactory`), opening/pre-open effects (`CrateEffect`), continuous world ambient effects (`AmbientCrateEffect`), crate behaviors (`CrateBehavior`), and Bukkit event listeners without needing a `plugin.yml`.

### Configuration problems

`/xalicrates errors` lists what the last load found, and the console says how many. An **error** keeps a crate or
animation file from loading; on a reload the version loaded before stays in use, so a typo does not take a working crate
away. A **warning** loads, and says what will not work as written:

- a setting nothing reads (a typo such as `wieght`; one is found per file at a time);
- a material, enchantment, item flag, sound, particle or entity the server does not have, or a plugin item whose plugin
  is off;
- a reward whose `rarity` is not under `tiers`, an `item.nbt` left by a migration, rewards in a multi-crate, a hologram
  animation without prefixes;
- a static crate with no key, cost, cooldown or permission;
- in `config.yml`, a duration or number that cannot mean what it says, and `keys.accept-untracked: true` or
  `keys.require-pdc-tag: false`, under which copied keys work.

Saving from the in-game editor, the web editor or `enable`/`disable` writes the crate's file anew: **comments in it are
lost**, and the file as it was is kept beside it as `.bak`.

### Messages

A message names its values: `There is no crate called {crate}.` The comment above a message in the language file lists the names it takes,
and a translation can use them in any order, more than once, or not at all. `{amount|number}` writes a number in the language's digits,
`{time|duration}` a length of time in the words of `words`, and `{amount|plural:key,keys}` picks a form, see "Filling a message" in the
[util README](../util/README.md). Names and text that players typed cannot add formatting or click actions of their own; the names of
crates, keys and rewards keep their colors.

> [!IMPORTANT]
> Up to 0.7 messages were filled by position (`{0}`, `{1}`), and `gave-all`, `took-all` and the `nothing-to-take` texts covered keys and
> crates alike; each now has a `-keys` and a `-crates` text (`gave-all-keys`, `nothing-to-take-self-crates`). A `{0}` now shows as written
> and the old keys are ignored. Edit the language file, or rename it and reload to get a fresh one.

## In-game editor

`/xalicrates editor [crate]` edits crates in a fixed inventory (it is not a XaliMenu menu). Every click changes the crate's
file as it is at that moment and takes effect at once, holograms and blocks of placed crates included. A change that
would leave a crate that does not load is refused with the reason, and a file that cannot be read is never written over.
Values are typed in chat (`cancel` cancels; the current value can be clicked into the chat box). A saved file is written
anew: comments in it are lost, and the file as it was is kept as `.bak`.

| Screen | What it does |
|---|---|
| Crate list | Opens or creates a crate. Crates that did not load show as barriers with their problems. |
| Crate | Switches, obtain method, key and money rules, cooldown, animation, items from your hand, name, permission, full-inventory policy and free slots, hologram and its lines, ground-item protection, a key or crate item for yourself, preview, test open, duplicate, delete (asks first, keeps `.bak`). |
| Ground-item protection | Per-crate `invulnerable`, `no-despawn`, and `void-rescue` overrides for physical keys and crate items (cycles inherit / ON / OFF). |
| Rewards | Opens a reward, moves it (shift-click), or makes one from the item on your cursor. |
| Reward | Weight and chance, rarity, amount, name, lore, display item, extra items, console and player commands, linked rewards, fallback, XaliRedeem mode, duplicate, delete, or get the reward yourself. |
| Placed crates | Teleport to or remove each placed instance. |

An item taken from your hand keeps everything. What the item fields cannot write (a head's skin, a filled shulker box,
attributes, another plugin's data) is stored whole in `data` (the server's own item bytes in Base64), with `amount`,
`name` and `lore` still applied on top. Tiers, sounds, particles and fireworks are edited in the [web editor](editor/README.md)
or the file.

Buttons that give something need that permission too: keys, crate items and rewards `xalicrates.admin.give`, test
openings `xalicrates.admin`.

## Physical keys

Every physical key has its own serial, recorded in the database (`<prefix>keys`) before the item exists. Using one takes
the item out of the inventory first and then marks the serial used with a single conditional update, so:

- a duplicated key has the same serial as the original: **whichever is used first works, every other copy is removed**;
- an item made or edited in creative has a serial that was never made, or of another crate, and is removed;
- two copies used at the same moment, even on two servers sharing a MySQL database, count once;
- a rollback that brings a used key back gives nothing.

The same holds for `deposit`, shift-click opening and `take`. Whoever is refused is told, the attempt is logged with who
used the serial before and who it was made for, staff with `xalicrates.alerts` are told (`keys.alert-staff`), and
`keys.on-invalid-commands` are run with `{player}`, `{uuid}`, `{crate}`, `{serial}` and `{type}` (`copied`, `forged`,
`revoked`). When something fails after the item was taken (the database, a canceled opening), the key goes back; for a
player who left it becomes a virtual key. If the database cannot be reached, nothing is used.

Because of the serial **physical keys do not stack**. A give or a claim fills the free slots; with
`keys.virtual-on-full-inventory: true` (the default) the rest stays or becomes virtual, otherwise it follows
`crates.full-inventory`. One command makes at most 2304 physical keys per player. `%serial%` in a key's name or lore shows the first eight characters of the serial, which `lookup` takes.

| Key | Default | Meaning |
|---|---|---|
| `keys.source` | `PHYSICAL_FIRST` | Which key types may open a crate and in what order: `PHYSICAL_FIRST`, `VIRTUAL_FIRST`, `PHYSICAL_ONLY`, or `VIRTUAL_ONLY`. Overridable per crate via `key.source`. Existing configs with `keys.prioritize-physical: false` map to `VIRTUAL_FIRST`. |
| `keys.physical-location` | `INVENTORY` | Where a physical key must be to open a crate: `INVENTORY` (anywhere), `EITHER_HAND` (main hand or off-hand), or `MAIN_HAND`. Overridable per crate via `key.physical-location`. |
| `keys.shift-click-open-all` | `true` | Allow shift-right-clicking a static crate to open multiple keys at once (up to `keys.max-shift-click-opening`). |
| `keys.shift-click-confirm` | `true` | Warn with the count of keys to open and require a second shift-right-click within `crates.confirm-timeout` before bulk-opening. |
| `keys.accept-untracked` | `false` | Accept key items without a serial (made by 0.8 or earlier). Every copy of such an item works, so turn it off once they are gone. |
| `keys.use-in-creative` | `false` | Let players in creative use physical keys (`xalicrates.admin` always may). |
| `keys.alert-staff` | `true` | Tell staff about refused keys. |
| `keys.on-invalid-commands` | `[]` | Console commands run for a refused key. |

With `keys.require-pdc-tag: false` (keys of another plugin, recognized by their looks) those items have no serial and are
accepted as they are: that mode cannot protect against copies.

Crate items (`give ... crate`) have no serial. `createKeyItem` of the API and the `xalicrates:key/<id>` item source make
an item that only looks like a key.

## Ground-item protection

Physical keys and physical crate items lying on the ground — thrown, dropped on death, spilled from a broken chest, or
dropped from a full inventory — can be protected against loss, including when carried inside shulker boxes and bundles.
Each safeguard can be set globally in `config.yml` (`keys.protection` for physical keys, `crates.protection` for physical
crate items) and overridden per crate in `crates/<id>.yml` (`key.protection` and `crate-protection`), in the in-game
editor, or in the web editor.

| Key | Default | Meaning |
|---|---|---|
| `keys.protection.invulnerable` / `crates.protection.invulnerable` | `false` | Protects dropped items from lava, fire, explosions, cactus, lightning, and other damage, and prevents mobs from picking them up. `/kill` still removes them. Overridable per crate via `key.protection.invulnerable` / `crate-protection.invulnerable`. |
| `keys.protection.no-despawn` / `crates.protection.no-despawn` | `false` | Gives dropped items unlimited lifetime and cancels despawning. Overridable per crate via `key.protection.no-despawn` / `crate-protection.no-despawn`. |
| `keys.protection.void-rescue` / `crates.protection.void-rescue` | `false` | Rescues items dropped or falling below the world's minimum height onto the lowest safe floor in that column (avoiding the Nether roof and lava). When there is no floor at all (such as the End's void), active serialized keys are atomically converted into virtual keys for whoever threw or died with them (falling back to who the key was issued to), and owned physical crate items / untracked keys are credited to the player's virtual balance. Overridable per crate via `key.protection.void-rescue` / `crate-protection.void-rescue`. |

Changes take effect on items already lying in loaded chunks on reload or crate edit, and when chunks load. Third-party
item-clearing plugins (such as ClearLag) remove entities directly without firing damage or despawn events, so exclude
protected keys and crates there if used.

## XaliMenu integration

XaliCrates keeps its menus in its own folder, `plugins/XaliCrates/menus/`, and has XaliMenu read it as the [namespace](../menu/README.md#namespaces) `xalicrates`: `crates.conf`, `multi.conf`, `preview.conf`, `keys.conf` and `history.conf` are the menus `xalicrates:crates`, `xalicrates:multi`, `xalicrates:preview`, `xalicrates:keys` and `xalicrates:history` (the namespace says whose they are, so no name repeats it). A menu is written only when its file is missing (`menus.write-defaults`): **a file that is there is yours and is never changed**, so edit it and run `/xmenu reload`. An update of the plugin therefore does not change a menu you already have; `/xalicrates menus reset [menu]` puts the shipped version back, keeping your file beside it as `<name>.conf.bak` (one backup per menu, replaced by the next reset or by a save in the web editor), and has XaliMenu read it. XaliMenu's web editor (0.10.0 or newer) edits and saves them too, keeping the comment at the head of each file. This needs XaliMenu 0.8.0 or newer.

To change one, make a menu of your own in `plugins/XaliMenu/menus/` (copy the file from `plugins/XaliCrates/menus/` under a name of your own, then `/xmenu reload`) and name it in the config. `menus.crates`, `menus.multi`, `menus.preview`, `menus.keys` and `menus.history` say which menu each place opens; they default to the ids above, and take any menu's id or name (`menus.history: my-history`). Nothing that happens to be called `history` in the server's folder takes the place of the shipped one, since the default is the id.

`/crates` opens `menus.crates` with no arguments, so that menu must not declare `args` (XaliMenu refuses to open a menu without every argument it declares, and prints its usage line). A placed multi-crate opens its own `menus.multi-crate` (default `menus.multi`) with the multi-crate's id as the argument.

An earlier XaliCrates wrote its menus into `plugins/XaliMenu/menus/` as `crates.conf`, `crates-multi.conf`, `crates-preview.conf`, `crates-keys.conf` and `crates-history.conf`. Those files are not used any more. The log names each one, and says when it is an old default that XaliMenu can no longer draw (it uses `layout` and `legend`, which became `matrix`); delete them, or keep one as a menu of your own and point the config at it. The files an earlier naming left in `plugins/XaliCrates/menus/` (`crates-history.conf` and so on) are deleted at the start.

Registered XaliMenu extensions:
- **Catalogs**: `xalicrates:crates`, `xalicrates:rewards`, `xalicrates:keys`, `xalicrates:history`.
- **Actions**: `xalicrates:open`, `xalicrates:preview`, `xalicrates:claim-key`, `xalicrates:deposit-key`, `xalicrates:toggle-lucky`.
- **Conditions**: `xalicrates:has-key`, `xalicrates:can-open`, `xalicrates:on-cooldown`.
- **ItemSource**: `xalicrates:crate/<id>`, `xalicrates:key/<id>`, `xalicrates:reward/<crate>/<reward>`.

## XaliRedeem integration

When `XaliRedeem` is installed and `redeem.enabled: true`:
- Overflow items (when `full-inventory: REDEEM`) are stored via `XaliRedeemApi.giveReward` as dynamic pending rewards that do not need static voucher configs in `XaliRedeem`.
- Individual rewards can set `redeem.mode: ALWAYS` to always deliver into `/redeem`, or `redeem.voucher: <id>` to grant a configured XaliRedeem voucher.

## Holograms

A crate placed in a world can show a hologram (`hologram.lines`, an `animation` that cycles color prefixes, and a `reward-line` shown for `reward-duration` after a win). Where it is drawn is `holograms.provider` in `config.yml`:

| Value | Draws the hologram with | Notes |
|---|---|---|
| `AUTO` | The first installed of the rows below, in this order, and `NATIVE` when none is | The default. |
| `DECENTHOLOGRAMS` | DecentHolograms | One armor-stand line per hologram line. Not saved to DecentHolograms' files. |
| `CMI` | CMI | CMI saves the holograms it holds, so each one is removed when XaliCrates stops, and leftovers (`xalicrates_*`) are removed at start. |
| `HOLOGRAPHICDISPLAYS` | HolographicDisplays (API 3) | For servers that are on a version the newer hosts do not support. |
| `PACKETEVENTS` | PacketEvents | Preferred of the two packet libraries. A fake `TextDisplay` that exists only in packets, sent to the players near it. |
| `PROTOCOLLIB` | ProtocolLib | The same packets, through ProtocolLib. |
| `NATIVE` | Paper's `TextDisplay` entity | Needs no plugin. Exists only while its chunk is loaded, and is made again when the chunk loads. |

A named provider that is not installed (or fails to start) falls back to `AUTO` with a warning. `holograms.view-range` (blocks) and `holograms.refresh-ticks` are for `PACKETEVENTS`, `PROTOCOLLIB` and `NATIVE`; a hologram plugin uses its own range. `holograms.offset` and `hologram.offset` lift a hologram in every provider; a hologram plugin stacks its lines a little differently from a text display, so raise or lower it there if it sits too high or low.

**Colors** are only the ones XaliCrates reads itself: `&` codes, `&#rrggbb` and MiniMessage tags, each line on its own (a color never runs into the next line). A hologram plugin is given the line in the legacy `§` form with `§x§r§r§g§g§b§b` hex, which they all pass through untouched. Parsing every color format a server might have is XaliChat's job (`protocolor`), not this plugin's.

A packet hologram is shown to a player within `view-range` and hidden four blocks past it (so the edge does not blink). It is sent again after a world change and a respawn, and a restart or a crash leaves nothing in a world to clean up.

## Hiding players near a crate

A crate file can hide the players who crowd a placed crate, so nobody stands in front of another player's view of it:

```yaml
display:
  hide-radius: 4.0
```

Players who stand within `hide-radius` blocks (straight line from the middle of the crate block, same world) of the same placed crate cannot see each other until one of them steps out. The default is `0`, and a radius of `0` or less turns it off. It is checked every 5 ticks on each player's own thread, so it works on Folia. Only players this plugin hid are shown again: the radius being lowered or set to `0`, the crate being removed, disabled or reloaded away, a player leaving, and the plugin stopping all show them. A vanish plugin's own hiding is not touched.

## Custom furniture and blocks (Nexo and ItemsAdder)

When `Nexo` and/or `ItemsAdder` is installed, placed crates work seamlessly with custom blocks as well as single-block and multi-block custom furniture (including multi-barrier hitboxes such as `-1..1,0..1,-1..1`, Nexo interaction/shulker/ghast hitboxes, and ItemsAdder solid barrier or non-solid `ArmorStand`/`ItemFrame`/`ItemDisplay` furniture):

- **Setting and unsetting**: Look at any barrier, custom block, or entity/interaction hitbox of a placed Nexo or ItemsAdder furniture and run `/xalicrates set <crate>` or `/xalicrates unset`. The crate is anchored to the furniture's base entity so its hologram is centered and every hitbox opens the crate (right-click) or preview (left-click). Crates previously saved on a single barrier also resolve from every other hitbox of that furniture.
- **Physical crate items**: Setting `crate-item.material` to `nexo:<id>`, `itemsadder:<namespace>:<id>`, or `ia:<namespace>:<id>` allows placing custom furniture and custom block crate items directly (even when the underlying Bukkit material is not a block) to register a placed crate, and spawns the custom furniture or block when placed by coordinates or as a lucky chest.
- **Protection and removal**: Clicking any hitbox cancels custom block placement, furniture actions, and breaking for non-admins (and protects furniture entities from damage/explosions); `crates.keep-block-consistent` waits until chunk entities are loaded (`EntitiesLoadEvent`), never respawns entity-backed Nexo/ItemsAdder furniture on restart or chunk load, and never overwrites an existing custom furniture, custom block, or custom player head (`hdb:`/`head:`/`texture:`) with a vanilla chest. Admins with `xalicrates.admin` can sneak-break any hitbox to remove both the crate and the custom furniture/block cleanly without dropping duplicate loot (dynamic/lucky crates are also removed cleanly when consumed or expired). Both `Nexo` and `ItemsAdder` can be active together on the same server.

## Migration from other crate plugins

```console
/xalicrates migrate specializedcrates --dry-run
/xalicrates migrate specializedcrates --overwrite
/xalicrates migrate crazycrates --dry-run
/xalicrates migrate excellentcrates --dry-run
```

Physical keys players still hold from other plugins have no serial and none of XaliCrates' marks. To honor SpecializedCrates keys for
a while set `keys.require-pdc-tag: false` (see [Physical keys](#physical-keys): copies of those cannot be told apart), or
have staff exchange them with `give`.

- **SpecializedCrates**: Converts `Crates/*.crate`, `Crates/*.multicrate`, legacy `Rewards.yml`, `animations/*.yml`, `ActiveCrates.db`, `PlayerData.db`, `PlayerData/*.db`, and MySQL `scPlayerStats` (`SQL.yml`), and generates XaliMenu `.conf` menus for custom preview inventories and multi-crates.
- **CrazyCrates**: Converts `crates/*.yml` (prizes, inline `Items:` specs, `Alternative-Prize` fallbacks, `Max-Pulls`, holograms, animations), `locations.yml`, and `data.yml` virtual keys.
- **ExcellentCrates**: Converts `crates/*.yml`, `keys/*.yml` (mapping extra key IDs into `key.accepted-keys` and generating shared key-holder files when needed), `rarities.yml`, `Limits`, and `Block.Locations`.

## Placeholders

Built-in player placeholders from `util` (`{player_name}`, `{player_uuid}`, `{player_level}`, `{player_health_rounded}`, `{player_world}`, `{player_ping}`, `{player_colored_ping}`, `{player_has_permission_<node>}`, etc.) work without PlaceholderAPI across all player-scoped crate text entries: open/tier actions, reward commands, key commands, invalid-key commands, inventory/animation titles, reward/key/crate/animation item materials, names & lore, reward holograms, XaliMenu catalogs, and per-viewer packet holograms (`packetevents` / `ProtocolLib`).

Reward configs (`display-item`, `items`, `commands`, `player-commands`, and `effects`/`tiers` actions) also expand calculated reward placeholders through `Placeholderable` (including `LocalizedPlaceholders` formatters like `{rarity|upper}` and `{wins|plural:win,wins}`): `{chance}` (player-adjusted calculated percentage including luck multipliers and win caps; legacy `%chance%` also works), `{base_chance}`, `{weight}`, `{rarity}`, `{rarity_id}`, `{reward}`, `{displayname}`, `{crate}`, `{cratename}`, `{amount}`, `{guaranteed}`, `{wins}`, `{max_wins}`, `{remaining_wins}`, `{global_wins}`, `{global_max_wins}`, and `{obtainable}` (plus `reward_`-prefixed forms such as `{reward_chance}` in open actions).

Requires PlaceholderAPI (`%xcrates_<key>%`; reported via `getPlaceholders()` for `/papi parse` tab-completion and `/papi info xcrates`, including loaded crate IDs, with thread-local cycle and recursion-depth guards against self-referential placeholders):
`keys_<crate>`, `physical_keys_<crate>`, `total_keys_<crate>`, `total_virtual_keys`, `crates_<crate>`, `cooldown_<crate>`, `crate_name_<crate>`, `reward_name_<crate>_<reward>`, `reward_chance_<crate>_<reward>`, `reward_base_chance_<crate>_<reward>`, `reward_weight_<crate>_<reward>`, `reward_rarity_<crate>_<reward>`, `reward_rarity_name_<crate>_<reward>`, `reward_amount_<crate>_<reward>`, `reward_guaranteed_<crate>_<reward>`, `reward_fallback_only_<crate>_<reward>`, `reward_bonus_eligible_<crate>_<reward>`, `reward_wins_<crate>_<reward>`, `reward_max_wins_<crate>_<reward>`, `reward_remaining_wins_<crate>_<reward>`, `reward_global_wins_<crate>_<reward>`, `reward_global_max_wins_<crate>_<reward>`, `reward_obtainable_<crate>_<reward>`, `last_player_<crate>`, `last_reward_<crate>`, `last_reward_name_<crate>`, `lucky_enabled`, `opens_<period>`, `opens_<crate>_<period>`, `top_<period>_<n>_player`, `top_<period>_<n>_opens`, `top_<crate>_<period>_<n>_player`, `top_<crate>_<period>_<n>_opens`.

## Extensions and API events

XaliCrates exposes a pure Java/Bukkit public API (`net.xalitoria.crates`) and loads code extensions from `plugins/XaliCrates/extensions/*.jar` (the same architecture as XaliMenu extensions). External plugins can also register the same hooks directly through `XaliCratesApi` (automatically unregistered when the owning plugin disables).

### Code extensions

Subclass `net.xalitoria.crates.CrateExtension` (or declare a Kotlin `object`) with a public no-arg constructor, compile against `xali-crates-api` and Paper/Folia as `compileOnly` (never shading either or the Kotlin runtime), and drop the jar in `plugins/XaliCrates/extensions/`. Every registration is automatically namespaced as `<identifier>:<name>`:

- **Custom animations (`CrateAnimationFactory` / `CrateAnimationSession`)**: go beyond chest GUIs with world-space 3D Display entities, beams, bossbars, custom mini-games, or optional guarded inventories (`AnimationContext.createGuardedInventory`), with orphan entity tagging (`tagTemporaryEntity`), optional placed-block retention (`keepsPlacedBlockUntilComplete`), win-cap/luck-aware rolling (`rollReward`, `rollOpening`), and safe disconnect/death/reload recovery. Reference directly via `opening.animation: "<namespace>:<name>"` (with `opening.animation-settings`) or as a reusable preset in `animations/<id>.yml` (`type: EXTENSION`, `extension: "<namespace>:<name>"`, `settings: {}`).
- **Custom effects (`CrateEffect` & `AmbientCrateEffect`)**: trigger custom opening/pre-open effects from `effects.custom` and `tiers.<rarity>.custom` (`phase: OPEN` or `PRE_OPEN`), or tick continuous Folia region-safe world effects around placed crates from `ambient.custom`.
- **Custom crate behaviors (`CrateBehavior`)**: attach to any crate via `behaviors:` to hook open eligibility (`checkOpen`), placed-crate clicks (`onInteract`), dynamic reward weights/pity (`modifyWeight`), pre-open (`onPreOpen`), custom reward delivery (`onRewardDeliver`), post-open (`onOpenComplete`), and world placement/removal (`onPlace`, `onRemove`).

### Bukkit events

| Event | Cancellable | Purpose |
|---|---|---|
| `CratePreOpenEvent` | Yes | Before payment/opening; override `animation`, `skipAnimation`, `silent`, or set `cancelMessage`. |
| `KeyUseEvent` | Yes | Before spending keys (exposes `keyCrateId` for accepted/shared keys and `amount` for batch opens). |
| `CrateAnimationStartEvent` | No | After payment, right before animation starts; override `animationId` or set `skipAnimation`. |
| `CrateRewardRollEvent` | No | After rewards roll (normal, batch, or reroll); inspect `initialRewards` or mutate `getRewardIds()` / `setRewardIds()`. |
| `CrateRerollEvent` | Yes | When clicking Reroll in the Claim/Reroll GUI; inspect/adjust `cost` or cancel. |
| `CrateRewardDeliverEvent` | Yes | Before each reward is delivered; cancel to handle delivery yourself or set `suppressItems` / `suppressCommands`. |
| `CrateEffectsPlayEvent` | Yes | Before open or pre-open effects play; cancel or toggle `silent`. |
| `CrateOpenEvent` | No | After rewards are granted (or queued pending); includes location, `placedCrate`, `silent`, and `deferred`. |
| `KeyGiveEvent` / `KeyTakeEvent` | No | When physical or virtual keys are given or taken. |
| `CratePlaceEvent` | Yes | Before a crate is placed; adjust `expiresAt` or cancel placement. |
| `CrateRemoveEvent` | No | After a placed crate is removed (`CrateRemoveReason`). |
| `CratePreviewOpenEvent` | Yes | Before opening a crate reward preview menu. |
| `LuckyChestSpawnEvent` | Yes | Before spawning a mining lucky chest. |
| `CrateReloadEvent` | No | After `/xalicrates reload` finishes reloading crates, animations, and extensions. |

## Tests

| Test | What it checks |
|---|---|
| `crates/api/test/AddonSurface.kt` | Public API has no Kotlin types or interface `$DefaultImpls`. |
| `crates/paper/test/RewardRollerTest.kt` | Probabilities, weighted roll, repeat limits, fallback cycle guard, `%amountX-Y%`. |
| `crates/paper/test/ValidationAndRegistryTest.kt` | Starter crate/animation round-trip, validation rules, unknown game names and settings, saving to a crate's own file, deleting with a backup, `config.yml` warnings. |
| `crates/paper/test/ProximityRulesTest.kt` | Hide radius: `0`, negative and non-finite radii are off, the distance is straight-line and inclusive, other worlds are not near, and two players hide only when they share a crate. |
| `crates/paper/test/CommandMapTest.kt` | The command map, walked with Brigadier's dispatcher and a sender that is a set of permissions: the whole staff map, what a player and each staff permission may see, the commands that run, the old names that do not exist, `give`/`take`/`open`/`migrate` option parsing and tab-completion, message pluralization, and the permissions (every registered node is asked for by a command, and the README lists each). |
| `crates/paper/test/CrateToggleTest.kt` | A crate saved with `enabled: false` (what `admin disable` writes) loads back disabled and is switched on again by saving it enabled. |
| `crates/paper/test/DefaultMenusTest.kt` | The `/crates` menu declares no `args` and uses no `{multi}`, the multi-crate menu declares `args = ["multi"]`, and the preview menu takes the crate. |
| `crates/paper/test/ConfigFilesTest.kt` | `config.yml` and `language/en-us.yml` are written on the first start and an edited language file is read back. |
| `crates/paper/test/Messages.kt` | The language file: values filled by name, plurals and durations, player text made harmless. |
| `crates/paper/test/CratesDatabaseTest.kt` | Guarded virtual key/crate updates, concurrent consumption, transfers, cooldowns, history pruning, atomic pending reward queuing/claiming, and startup last-winner queries. |
| `crates/paper/test/OptimizationsTest.kt` | Compiled reward pool binary-search odds, same-millisecond batch key spend safety, >500-serial chunking, history/cooldown pruning, packet hologram `updateAll`, and byte-range parsing. |
| `crates/paper/test/Phase2FeaturesTest.kt` | Per-player `max-wins` & server-wide `global-max-wins` caps, bulk-open cap stopping, permission luck multipliers, multi-reward `bonus-chances` (`OVERALL`/`CHAINED`/`INDEPENDENT`), `RewardWinsRepository` resets, and `Period`-backed crate leaderboards. |
| `crates/paper/test/Phase3FeaturesTest.kt` | Reroll exponential & linear cost scaling, validation of `slot-machine`/`match`/`choose` animations, `reroll`, and `key.accepted-keys`, plus CrazyCrates and ExcellentCrates fixture migrations. |
| `crates/paper/test/CrateEditingTest.kt` | In-game changes: made to the file as it is now, refused when the crate would not load, never over a broken file, copy and delete, reward order and ids. |
| `crates/paper/test/KeyLedgerTest.kt` | Physical key serials: one use under concurrency, copies in one batch, forged, edited and revoked keys, giving back, deposit and claim in one transaction, conversion to virtual keys at most once, lookup. |
| `crates/paper/test/KeyRulesTest.kt` | Key source modes (`PHYSICAL_FIRST`, `VIRTUAL_FIRST`, `PHYSICAL_ONLY`, `VIRTUAL_ONLY`), physical key slot restrictions (`INVENTORY`, `EITHER_HAND`, `MAIN_HAND`), batch key planning, actionable missing-key diagnostics, legacy `prioritize-physical` migration, and shift-click confirmation messages. |
| `crates/paper/test/ItemProtectionTest.kt` | Global and per-crate ground-item protection inheritance (`invulnerable`, `no-despawn`, `void-rescue`), multi-item container flag union, damage filtering, lowest-safe-floor void landing search, Folia-safe death-drop attribution, YAML round-trip, void-rescue messages, and atomic `PhysicalKeyRepository.rescueToVirtual` conversion. |
| `crates/paper/test/SpecializedCratesMigratorTest.kt` | Full migration of crates, multi-crates, animations, menus, and flatfile data. |
| `crates/paper/test/HologramTest.kt` | Provider choice (`AUTO` order, PacketEvents over ProtocolLib, fallback), tick period, host-safe names, the plugin's own colors per line, text-display metadata, and the packet hologram's viewers (range, edge margin, offline and forgotten players, text updates, removal). |
| `crates/paper/test/EditorSecurityTest.kt` | Web editor IP checks, save authorization, privileged-command scan, byte ranges, skin addresses, and session limits. |
| `crates/paper/test/GuiGuardTest.kt` | Animation/editor click filtering, bottom-inventory action allowlist, ViaVersion/ViaBackwards (1.13–26.3) pre-hashed client protocol bands, and cancelled-click resync rules. |
| `crates/paper/test/AnimationTitleTest.kt` | Animation and stage `inventory-title` precedence, placeholder formatting, hex legacy serialization, in-place title updates without closing/reopening, and YAML round-trip. |
| `crates/paper/test/CustomFurnitureTest.kt` | Multi-barrier Nexo/ItemsAdder furniture crate lookup across every hitbox barrier (including legacy single-barrier records and nearby-chunk fallback), base-first fast-path lookup, cross-world isolation, `nexo:`/`itemsadder:`/`ia:`/head spec parsing, block-display reconciliation rules (no vanilla `CHEST` fallback or furniture respawning on restart), and `CompositeWorldObjectBridge` delegation. |
| `crates/paper/test/PlayerPlaceholdersTest.kt` | Built-in `util` `{player_...}` `Placeholderable` expansion, `%`-shielding when combined with PlaceholderAPI, dynamic item preview cache bypass, per-viewer packet hologram rendering/deduplication, and PlaceholderAPI `getPlaceholders()` tab-completion suggestions. |
| `crates/paper/test/RewardPlaceholdersTest.kt` | Reward `Placeholderable` (`{chance}`, `{base_chance}`, `{weight}`, `{rarity}`, `{wins}`, `{remaining_wins}`, etc. + legacy `%chance%`), luck/win-cap probability adjustment, self-referential name safety, `PlaceholderGuard` cycle/depth protection against `StackOverflowError`, all 16 `%xcrates_reward_*%` PlaceholderAPI fields, and preview cache bypass classification. |
| `crates/paper/test/ExtensionsAndEventsTest.kt` | Extension registry namespacing/ownership, real jar loading/waiting/reload/unload lifecycle (`CrateExtensions`), `AnimationType.EXTENSION` round-trip & validation, crate custom effects/behaviors validation, and enhanced/new Bukkit API events. |
| `crates/paper/test/RelayCryptoTest.kt` | PBKDF2 derivation and AES-256-GCM relay frame sealing/opening. |
| `crates/editor/test/SchemaTest.kt` | Ensures `crates/editor/web/schema.json` matches the Kotlin model. |
| `crates/editor/web/test/` | Node.js tests for web editor module boot/item normalization, contextual tab-completion suggestions, in-place animation preview playback, YAML round-trip, validation, store dirty/undo/redo, relay crypto/link parsing, and schema. |

## See also

- [Public API Wiki](wiki/Public-API.md)
- [XaliCrates web editor](editor/README.md)
- [Shared editor-core](../editor-core/README.md)
- [XaliMenu](../menu/README.md)
- [XaliRedeem](../redeem/README.md)

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`LICENSE`](LICENSE). The `api` module is licensed under the **GNU Lesser General Public License v3.0 or later** (`LGPL-3.0-or-later`), see [`api/LICENSE`](api/LICENSE).
