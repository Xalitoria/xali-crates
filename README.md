# XaliCrates

**XaliCrates** is a Folia-safe crate plugin for Paper and Folia 26.x servers. It combines anti-dupe serialized physical keys, virtual keys, customizable animations, player-facing [XaliMenu](../menu/README.md) GUIs, and a live [web editor](editor/README.md).

Key features:

- **Crate and key types:** Physical, virtual, and shared/universal keys; placed block, entity, custom furniture, and mining lucky-chest crates.
- **Animations and rerolls:** 12 built-in animations (`instant`, `open-chest`, `roulette`, `csgo`, `slot-machine`, `match`, `choose`, `menu`, `enclose`, `discover`, `discover-eula`, `starburst`), editable stage-based YAML animations, and post-roll Claim/Reroll with scaling costs.
- **Balanced rewards:** Per-player and global win caps, permission luck multipliers, multi-reward bonus rolls, period leaderboards, and optional overflow storage via [XaliRedeem](../redeem/README.md).
- **Admin tools and migration:** A built-in in-game admin editor (its screens are fixed and cannot be restyled through XaliMenu), a browser-based [web editor](editor/README.md), and migrators for SpecializedCrates, CrazyCrates, and ExcellentCrates.

**AI assistance:** We use AI to help write code, tests, and docs. A human carefully reviews and tests everything before release.

> [!WARNING]
> **0.x.x versions can break things:** This project is still on a `0.x.x` version and in active development. Configs, commands, APIs, and saved data can change or break between updates, so always back up your server and check the release notes or recent commits before updating.

## Contents

- [Installation](#installation): [Dependencies](#dependencies)
- [Architecture](#architecture)
- [Commands](#commands)
- [Permissions](#permissions)
- [Configuration](#configuration): [Example crate file](#example-crate-file), [Configuration problems](#configuration-problems), [Messages](#messages)
- [In-game editor](#in-game-editor)
- [Physical keys](#physical-keys)
- [Ground-item protection](#ground-item-protection)
- [XaliMenu integration](#xalimenu-integration)
- [XaliRedeem integration](#xaliredeem-integration)
- [Holograms](#holograms)
- [Hiding players near a crate](#hiding-players-near-a-crate)
- [Custom furniture and blocks (Nexo and ItemsAdder)](#custom-furniture-and-blocks-nexo-and-itemsadder)
- [Migration from other crate plugins](#migration-from-other-crate-plugins)
- [Placeholders](#placeholders)
- [Extensions and API events](#extensions-and-api-events): [Code extensions](#code-extensions), [Bukkit events](#bukkit-events)
- [Tests](#tests)
- [See also](#see-also)
- [License](#license)

## Installation

Build the plugin jar from the workspace root:

```console
user $ ./gradlew :crates:paper:shadowJar
```

Copy `build/libs/crates/xali-crates-<version>-paper.jar` into your Paper or Folia `26.x` server's `plugins/` folder alongside **XaliMenu**, then start the server. On first start, XaliCrates generates default configs, shipped menus, a `starter` crate plus an `all-crates` multi-crate, and editable animation files.

### Dependencies

- **Required:** **XaliMenu** (`0.15.x` tested; `0.8.0+` minimum for `registerMenuFolder`). Renders all player-facing menus (virtual crates hub, multi-crates, reward previews, virtual keys, and opening history) from customizable `.conf` files. The built-in in-game admin editor (`gui/editor/`) uses fixed Bukkit inventories owned by XaliCrates.
- **Optional:**
  - **XaliRedeem** — stores full-inventory overflow items and `redeem.mode: ALWAYS` rewards as pending rewards without static voucher configs.
  - **Vault / VaultUnlocked** — economy costs and reroll fees.
  - **PlaceholderAPI** — `%xcrates_...%` placeholders and third-party placeholders in crate text.
  - **Nexo / ItemsAdder** — custom items, title glyphs, custom blocks, and single/multi-block furniture crates.
  - **HeadDatabase** — `hdb:<id>` item textures.
  - **Hologram backends** — DecentHolograms, CMI, HolographicDisplays, PacketEvents, or ProtocolLib (see [Holograms](#holograms)).

## Architecture

| Module | Group / Package | Role |
|---|---|---|
| `crates/api` | `net.xalitoria.crates` | Java/Bukkit-only public API (`XaliCratesApi`, `CrateInfo`, `RewardInfo`, `PlacedCrateInfo`, `CrateExtension`, and Bukkit events), enforced by `AddonSurface`. |
| `crates/paper` | `mc.xalitoria.crates.paper` | Folia/Paper plugin: SQL repositories, weighted reward roller, animations and reroll GUI, holograms (plugin, packet, or native `TextDisplay`), built-in in-game admin editor, web editor endpoint/relay, and migrators. |
| [`crates/editor`](editor/README.md) | `com.xalitoria.crates.editor` | Schema generator (`:crates:editor:schema` → `web/schema.json`) and zero-build static web editor sharing `editor-core`. |

## Commands

| Command | Aliases |
|---|---|
| `/xalicrates` | `/crates`, `/xcrates`, `/crate`, `/xcrate` |
| `/xkeys` | `/keys`, `/cratekeys`, `/xcratekeys`, `/cratekey`, `/xcratekey` |
| `/xrewards` | `/rewards` |

Every command puts its verb first and reads left to right (`give <player> <crate> 5 virtual -s`, `open <crate> force -s`). Commands and `help` sections only appear if the sender holds the required permission. Arguments in `<>` are required and `[]` are optional; `<player|all>` accepts `all` for every online player. Flags and modifiers after `<crate>` on `give`, `take`, and `open` can appear in any order, and `-s` / `-silent` suppresses target notifications or server broadcasts (silencing feedback completely when targeting yourself on `give`/`take`).

**Player**

| Command | Permission | What it does |
|---|---|---|
| `/xalicrates` | `xalicrates.use` | Opens the virtual crates XaliMenu hub. |
| `/xalicrates help` | `xalicrates.use` | Lists the commands you have permission to run. |
| `/xalicrates preview <crate>` / `/xrewards [crate]` | `xalicrates.preview` | Opens the crate's reward preview (or the hub when omitted on `/xrewards`). |
| `/xalicrates keys [list\|send <player> <crate> [amount]]` / `/xkeys` | `xalicrates.keys` | Opens the virtual keys menu, lists balances, or sends virtual keys (`xalicrates.keys.send`, controlled by `keys.allow-key-sending` in `config.yml`; amount defaults to `1`). |
| `/xalicrates claim [crate [amount\|all]]` | `xalicrates.claim` | Withdraws virtual keys as physical items (`claim` or `claim all` withdraws all; `claim <crate>` withdraws `1`). |
| `/xalicrates deposit [crate [amount\|all]]` | `xalicrates.keys` | Deposits physical keys into virtual storage (`deposit` or `deposit all` deposits every key in your inventory; `deposit <crate>` deposits all for that crate). |
| `/xalicrates history [limit]` | `xalicrates.history` | Opens the opening history menu, or prints your recent openings in chat. |
| `/xalicrates luckychest [on\|off]` | `xalicrates.luckychest.toggle` | Toggles or sets personal mining-spawned lucky chests. |
| `/xalicrates top [crate\|all] [period] [page]` | `xalicrates.top` | Shows top crate openers across all crates or one crate for any `Period` (`day`, `week`, `month`, `year`, `rolling_*`, `all`). |

**Staff: keys, crates, and players**

| Command | Permission | What it does |
|---|---|---|
| `/xalicrates give <player\|all> <crate> [amount] [key\|crate] [physical\|virtual] [-s\|-silent]` | `xalicrates.admin.give` | Gives physical or virtual keys or crates (defaults to `1 physical key`). Modifiers come in any order (`give Notch starter 5 virtual -s`). Offline targets require `virtual`. |
| `/xalicrates take <player\|all> <crate> [amount] [key\|crate] [physical\|virtual] [-s\|-silent]` | `xalicrates.admin.take` | Removes physical or virtual keys or crates (defaults to `1 physical key`) and reports the amount removed. |
| `/xalicrates open <crate> [player\|all] [force] [-s\|-silent]` | `xalicrates.admin` | Opens a crate for yourself or other players; `force` skips keys, cost, and cooldown; `-s`/`-silent` skips server broadcasts. |
| `/xalicrates keys <player>` | `xalicrates.admin` | Lists an online or offline player's virtual keys and crates. |
| `/xalicrates history view <player> [limit]` | `xalicrates.admin` | Prints a player's recent crate openings in chat (default `15`). |
| `/xalicrates list` | `xalicrates.admin` | Lists loaded crates, enabled status, reward count, placed count, and failed files. |
| `/xalicrates info <crate>` | `xalicrates.admin` | Shows one crate's details and any configuration problems. |
| `/xalicrates enable\|disable <crate>` | `xalicrates.admin` | Emergency switch: turns a crate on or off immediately without reloading and saves `enabled` to its file. Disabled crates cannot be opened and hide from menus. |
| `/xalicrates set <crate> [<world> <x> <y> <z>]` | `xalicrates.admin.edit` | Anchors a placed crate to the block or Nexo/ItemsAdder furniture you are looking at (or at coordinates). |
| `/xalicrates unset [all <crate>]` | `xalicrates.admin.edit` | Removes the placed crate you are looking at, or every placed instance of `<crate>` with `all`. |

**Staff: crate files, odds, and keys**

| Command | Permission | What it does |
|---|---|---|
| `/xalicrates create <id>` | `xalicrates.admin.edit` | Creates a new crate file. |
| `/xalicrates clone <crate> <id>` | `xalicrates.admin.edit` | Copies an existing crate to a new ID. |
| `/xalicrates delete <crate> [confirm]` | `xalicrates.admin.edit` | Deletes a crate and its placed instances (without `confirm`, previews what will be removed; keeps a `.bak` backup). |
| `/xalicrates add reward <crate> [weight]` | `xalicrates.admin.edit` | Adds the item in your main hand as a reward (default weight `10`). |
| `/xalicrates odds <crate>` | `xalicrates.admin` | Lists every reward with its calculated percentage, weight, and rarity. |
| `/xalicrates simulate <crate> [rolls]` | `xalicrates.admin` | Simulates rolls (`10,000` default, up to `1,000,000`) without giving items and compares actual vs expected odds. |
| `/xalicrates test <crate> <reward> [player] [dry] [-s\|-silent]` | `xalicrates.admin.give` | Tests a reward without spending keys, cooldowns, win caps, or history. Pass `dry` (`--dry-run`) to inspect resolved items/commands without running them. |
| `/xalicrates grant <player> <crate> <reward>` | `xalicrates.admin.give` | Gives one reward directly to an online player without keys, effects, or history. |
| `/xalicrates placed [crate] [page]` | `xalicrates.admin` | Lists placed crates; staff with `xalicrates.admin.edit` can click entries to teleport. |
| `/xalicrates reset cooldown <player> [crate]` | `xalicrates.admin` | Clears a player's cooldowns (online or offline). |
| `/xalicrates reset wins <player\|all> [crate] [reward]` | `xalicrates.admin` | Clears per-player (or all + global) `max-wins` and `global-max-wins` counters. |
| `/xalicrates lookup` / `lookup key <serial>` / `lookup player <player>` | `xalicrates.admin` | Shows who a [physical key](#physical-keys) (held in hand or by serial prefix) was issued to and who redeemed it, or lists a player's latest issued keys. |
| `/xalicrates revoke <serial>` | `xalicrates.admin.take` | Invalidates an unused physical key (requires at least 8 serial characters matching one key). |

**Staff: editors and plugin maintenance**

| Command | Permission | What it does |
|---|---|---|
| `/xalicrates editor [crate]` | `xalicrates.admin.edit` | Opens the built-in in-game admin crate editor (fixed screens, not editable via XaliMenu). |
| `/xalicrates web [crate] [auto-reload]` / `web stop` | `xalicrates.admin.edit` | Opens an encrypted live web editor link (`auto-reload` and `<crate>` work in either order). |
| `/xalicrates share [readonly] [crate]` / `share stop` | `xalicrates.admin.edit` | Shares a web editor link whose saves wait in `/xalicrates edits` for admin approval (`readonly` and `<crate>` work in either order). |
| `/xalicrates edits [inspect\|apply\|drop <id>]` | `xalicrates.admin.edit` | Lists, inspects, applies, or discards held web edits. |
| `/xalicrates errors` | `xalicrates.admin` | Shows all configuration errors and warnings from the last load. |
| `/xalicrates menus reset [menu]` | `xalicrates.admin` | Restores one or all shipped XaliMenu files, saving your previous copy as `<name>.conf.bak`. |
| `/xalicrates animations reset [animation]` | `xalicrates.admin` | Restores one or all built-in animation files (`csgo`, `roulette`, `slot-machine`, `match`, `choose`, `menu`, `enclose`, `discover`, `discover-eula`, `open-chest`, `starburst`), keeping `<id>.yml.bak`. |
| `/xalicrates extensions [list\|info <id>\|reload]` | `xalicrates.admin` | Lists, inspects, or reloads code extension jars in `plugins/XaliCrates/extensions/`. |
| `/xalicrates reload` / `debug [on\|off]` / `particles [on\|off]` | `xalicrates.admin` | Reloads configs, toggles debug logging, or toggles idle crate particles. |
| `/xalicrates migrate specializedcrates\|crazycrates\|excellentcrates [path] [--dry-run] [--overwrite] [--skip-data]` | `xalicrates.admin.migrate` | Migrates crates, placed locations, and player data from SpecializedCrates, CrazyCrates, or ExcellentCrates (path and flags in any order). |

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
| `xalicrates.alerts` | `op` | Receive alerts when someone uses a copied, forged, or revoked key. |
| `xalicrates.admin` | `op` | Inspect and toggle: `list`, `info`, `enable`, `disable`, `open`, `keys <player>`, `history view <player>`, `odds`, `simulate`, `placed`, `reset cooldown`, `reset wins`, `lookup`, `errors`, `menus reset`, `animations reset`, `extensions`, `reload`, `debug`, `particles`, and sneak-breaking placed crates. |
| `xalicrates.admin.give` | `op` | `give`, `test`, and `grant`. |
| `xalicrates.admin.take` | `op` | `take` and `revoke`. |
| `xalicrates.admin.edit` | `op` | Modify worlds and files: `create`, `clone`, `delete`, `add reward`, `set`, `unset`, in-game `editor`, `web`, `share`, and `edits`. |
| `xalicrates.admin.migrate` | `op` | Run migration commands. |

## Configuration

- **`plugins/XaliCrates/config.yml`** — Global settings written on first start: `debug`, `language`, `database`, `keys`, `crates`, `lucky-chest`, `virtual`, `menus`, `redeem`, `holograms`, `particles`, `history`, `luck`, `animations`, and `editor`.
- **`plugins/XaliCrates/language/<lang>.yml`** — All player messages.
- **`plugins/XaliCrates/crates/<id>.yml`** — One typed YAML file per crate or multi-crate.
- **`plugins/XaliCrates/animations/<id>.yml`** — Editable animation files supporting:
  - Custom 9-column stage grids (`type: STAGES`).
  - All 10 built-in procedural animation types (`type: CSGO`, `ROULETTE`, `SLOT_MACHINE`, `MATCH`, `CHOOSE`, `MENU`, `ENCLOSE`, `DISCOVER`, `DISCOVER_EULA`, `OPEN_CHEST`), plus `starburst.yml` (built on `type: STAGES`) and fileless `instant`.
  - Reusable extension presets (`type: EXTENSION`, `extension: "<namespace>:<name>"`, `settings: {}`).
  - Missing defaults are created on startup when `animations.write-defaults: true` (never overwriting edited files). Duplicate any file for custom variants (like `vip-csgo.yml`) or restore defaults with `/xalicrates animations reset`.
  - Animation-level and per-stage `inventory-title` updates in place without resetting the player's cursor, supporting colors, MiniMessage, Nexo/ItemsAdder glyphs, PlaceholderAPI, `{player_...}`, and `%crate%`, `%player%`, `%stage%`, `%stages%`.
- **`plugins/XaliCrates/extensions/*.jar`** — Optional code extensions (no `plugin.yml` needed) registering custom animations, effects, ambient effects, behaviors, and Bukkit listeners.

### Example crate file

A minimal working crate file (`plugins/XaliCrates/crates/starter.yml`) with a key, weighted rewards, and a rare tier:

```yaml
enabled: true
display-name: "&dStarter Crate"
obtain: STATIC
key:
  required: true
  item:
    material: tripwire_hook
    name: "&dStarter Crate Key"
    lore:
      - "&7Right-click a Starter Crate to open."
    glow: true
opening:
  animation: csgo
  inventory-title: "&8> &dStarter Crate"
tiers:
  rare:
    display-name: "&bRare"
    override-defaults: true
    actions:
      - type: BROADCAST
        value: "&dCrates &7> &f%player% &7won a &bRare &7reward: %reward%&7!"
rewards:
  diamonds:
    weight: 30.0
    rarity: default
    display-item:
      material: diamond
      amount: 3
      name: "&b3x Diamonds"
      lore:
        - "&7Chance: &f{chance}%"
    give-item:
      enabled: true
      keep-name: false
      keep-lore: false
  hero_blade:
    weight: 10.0
    rarity: rare
    display-item:
      material: diamond_sword
      name: "&bHero Blade"
      lore:
        - "&7Chance: &b{chance}%"
      enchantments:
        sharpness: 5
        unbreaking: 3
    give-item:
      enabled: true
      keep-name: true
      keep-lore: true
```

### Configuration problems

Run `/xalicrates errors` to see every problem found on the last load. **Errors** block a file from loading (during reload, the previous working version stays active). **Warnings** still load and point out issues:

- Unknown keys or typos (such as `wieght`; reported one per file at a time).
- Unknown materials, enchantments, item flags, sounds, particles, entities, or items from plugins that are not installed.
- Rewards referencing an unknown `rarity`, leftover `item.nbt` from migrations, rewards inside a multi-crate, or hologram animations missing prefixes.
- Static crates with no key, economy cost, cooldown, or permission.
- Invalid durations or numbers in `config.yml`, or unsafe settings (`keys.accept-untracked: true` or `keys.require-pdc-tag: false`) that weaken anti-dupe protection.

Saving from the in-game editor, web editor, or `enable`/`disable` rewrites the crate YAML cleanly (**comments are stripped**), keeping the previous file next to it as `.bak`.

### Messages

Messages use named placeholders like `There is no crate called {crate}.` Comments above each key list available placeholders, which translations can reorder, repeat, or omit. `{amount|number}` formats numbers, `{time|duration}` formats durations, and `{amount|plural:key,keys}` handles plurals—see "Filling a message" in the [util README](../util/README.md). Player-typed text cannot inject formatting or click actions, while crate, key, and reward names keep their colors.

> [!IMPORTANT]
> Up to 0.7, messages used numbered placeholders (`{0}`, `{1}`), and keys/crates shared messages like `gave-all`. Numbered placeholders now show literally, and shared keys split into `-keys` and `-crates` (`gave-all-keys`, `nothing-to-take-self-crates`). Update your language file, or rename it and reload to regenerate it.

## In-game editor

`/xalicrates editor [crate]` opens a built-in, fixed-layout admin inventory (not managed by XaliMenu). Every edit validates and saves right away, updating placed blocks and holograms immediately. Invalid edits are rejected with the reason, and broken files are never overwritten. Values are entered in chat (type `cancel` to abort; click the current value to copy it into chat). Saving rewrites the file without comments and keeps a `.bak` backup.

| Screen | What you can edit |
|---|---|
| Crate list | Open or create crates. Files with errors show as barriers listing their problems. |
| Crate | Toggles, obtain method, key and cost rules, cooldown, animation, held items, name, permission, full-inventory policy, hologram lines, ground-item protection, self-give key/crate, preview, test open, clone, delete (confirms first, keeps `.bak`). |
| Ground-item protection | Per-crate `invulnerable`, `no-despawn`, and `void-rescue` overrides (cycles inherit / ON / OFF). |
| Rewards | Edit a reward, shift-click to reorder, or drop an item from your cursor to create a reward. |
| Reward | Weight/chance, rarity, amount, name, lore, display item, extra items, console/player commands, linked rewards, fallback, XaliRedeem mode, clone, delete, or test-give to yourself. |
| Placed crates | Teleport to or remove placed instances. |

Items added from your hand keep all their data—anything YAML fields cannot express directly (custom player heads, filled shulker boxes, custom plugin tags) is stored in `data` (Base64 item bytes) with `amount`, `name`, and `lore` applied on top. Edit rarity tiers, sounds, particles, and fireworks in the [web editor](editor/README.md) or directly in YAML.

Buttons that give items require `xalicrates.admin.give`; test opens require `xalicrates.admin`.

## Physical keys

Every physical key gets a unique serial number stored in the database (`<prefix>keys`) **before** the item is created. When a player uses a key, XaliCrates removes the item from their inventory first, then marks its serial used with a single atomic (all-or-nothing) database update:

- **Copied keys fail:** If a key is duplicated, whichever copy is used first works and every other copy is deleted.
- **Forged or mismatched keys fail:** Keys spawned in creative mode with an unknown or wrong-crate serial are deleted.
- **Cross-server safe:** Two copies redeemed at the exact same millisecond—even on two servers sharing MySQL/MariaDB—only count once.
- **Rollback safe:** Restoring a player backup with an already-used key gives nothing.

The same checks run on `deposit`, shift-click bulk opening, and `take`. Invalid attempts are logged (including who originally received the key and who redeemed it), reported to staff with `xalicrates.alerts` (`keys.alert-staff`), and trigger `keys.on-invalid-commands` with `{player}`, `{uuid}`, `{crate}`, `{serial}`, and `{type}` (`copied`, `forged`, `revoked`). If something fails after the item is removed (like a canceled open or database hiccup), the key returns to the player—or converts to a virtual key if they disconnected. If the database is unreachable, no keys are consumed.

Because each key has a unique serial, **physical keys never stack**. Giving or claiming keys fills free inventory slots; leftovers become virtual keys when `keys.virtual-on-full-inventory: true` (default), or follow `crates.full-inventory`. One command can create up to 2,304 physical keys per player. Use `%serial%` in key name/lore to show the first 8 serial characters (accepted by `lookup`).

| Setting | Default | Meaning |
|---|---|---|
| `keys.source` | `PHYSICAL_FIRST` | Allowed key types and priority: `PHYSICAL_FIRST`, `VIRTUAL_FIRST`, `PHYSICAL_ONLY`, or `VIRTUAL_ONLY`. Overridable per crate (`key.source`). Legacy `keys.prioritize-physical: false` maps to `VIRTUAL_FIRST`. |
| `keys.physical-location` | `INVENTORY` | Where a physical key must be held: `INVENTORY` (anywhere), `EITHER_HAND`, or `MAIN_HAND`. Overridable per crate (`key.physical-location`). |
| `keys.shift-click-open-all` | `true` | Allow shift-right-clicking a static crate to bulk-open up to `keys.max-shift-click-opening` keys. |
| `keys.shift-click-confirm` | `true` | Require a second shift-right-click within `crates.confirm-timeout` to confirm bulk opening. |
| `keys.accept-untracked` | `false` | Accept legacy key items without a serial (pre-0.9). Copies cannot be blocked while enabled—turn off once old keys are gone. |
| `keys.use-in-creative` | `false` | Allow creative-mode players to use physical keys (`xalicrates.admin` always can). |
| `keys.alert-staff` | `true` | Notify online staff with `xalicrates.alerts` when an invalid key is used. |
| `keys.on-invalid-commands` | `[]` | Console commands run on invalid key use. |

Setting `keys.require-pdc-tag: false` lets XaliCrates match keys from other plugins by appearance instead of hidden **PDC** (`PersistentDataContainer`) item tags, which disables copy protection.

Crate items (`give ... crate`) have no serial. `XaliCratesApi.createKeyItem` and the `xalicrates:key/<id>` item source create display-only key icons without serials.

## Ground-item protection

Dropped physical keys and crate items (thrown, dropped on death, spilled from chests, or dropped from full inventories—even inside shulker boxes and bundles) can be protected globally in `config.yml` (`keys.protection` / `crates.protection`) and overridden per crate (`key.protection` / `crate-protection`), in-game, or in the web editor:

| Key | Default | Meaning |
|---|---|---|
| `invulnerable` | `false` | Protects dropped items from fire, lava, explosions, cactus, lightning, damage, and mob pickup (`/kill` still removes them). |
| `no-despawn` | `false` | Prevents dropped items from despawning on the ground. |
| `void-rescue` | `false` | Teleports items falling below world minimum height onto the lowest safe solid floor in that column (avoiding the Nether roof and lava). If no floor exists (such as the End void), active serialized keys atomically convert to virtual keys for the dropper/owner, and owned crate items or untracked keys credit the player's virtual balance. |

Changes apply immediately to items in loaded chunks on reload/edit and as new chunks load. Third-party ground-item cleaners (such as ClearLag) remove entities directly without firing Bukkit damage/despawn events—exclude protected keys and crates there if used.

## XaliMenu integration

XaliCrates keeps its shipped menus in `plugins/XaliCrates/menus/` and registers them with XaliMenu (`0.15.x` tested; `0.8.0+` minimum) under the [`xalicrates` namespace](../menu/README.md#namespaces): `xalicrates:crates`, `xalicrates:multi`, `xalicrates:preview`, `xalicrates:keys`, and `xalicrates:history`.

- **Safe edits:** Missing menu files are written on startup (`menus.write-defaults: true`), and **existing files are never overwritten**. Edit them directly (or through XaliMenu's web editor) and run `/xmenu reload`. Run `/xalicrates menus reset [menu]` to restore defaults (backing up your file as `<name>.conf.bak`).
- **Custom menus:** Point `menus.crates`, `menus.multi`, `menus.preview`, `menus.keys`, or `menus.history` in `config.yml` to any menu ID or custom file in `plugins/XaliMenu/menus/`.
- **Arguments:** `/crates` opens `menus.crates` with no arguments (do not declare `args` on it). Placed multi-crates open that crate's `menus.multi-crate` setting (falling back to `menus.multi` in `config.yml`), passing the multi-crate ID as argument 0.
- **Upgrading from older versions:** Earlier releases wrote `crates*.conf` into `plugins/XaliMenu/menus/`. Those copies are no longer used; XaliCrates logs any leftovers (while still accepting old `crates-*` config names like `crates-history` for backward compatibility).

Registered XaliMenu extensions:

- **Catalogs:** `xalicrates:crates`, `xalicrates:rewards`, `xalicrates:keys`, `xalicrates:history`
- **Actions:** `xalicrates:open`, `xalicrates:preview`, `xalicrates:claim-key`, `xalicrates:deposit-key`, `xalicrates:toggle-lucky`
- **Conditions:** `xalicrates:has-key`, `xalicrates:can-open`, `xalicrates:on-cooldown`
- **Item sources:** `xalicrates:crate/<id>`, `xalicrates:key/<id>`, `xalicrates:reward/<crate>/<reward>`

## XaliRedeem integration

When `XaliRedeem` is installed and `redeem.enabled: true`:

- Overflow items (with `full-inventory: REDEEM`) save via `XaliRedeemApi.giveReward` as dynamic pending rewards with no static voucher config needed.
- Individual rewards can set `redeem.mode: ALWAYS` to always route to `/redeem`, or `redeem.voucher: <id>` to grant a static XaliRedeem voucher.

## Holograms

Placed crates can show floating holograms (`hologram.lines`, cycling color `animation`, and a temporary `reward-line` for `reward-duration` after a win). Set `holograms.provider` in `config.yml`:

| Provider | How it renders | Notes |
|---|---|---|
| `AUTO` | First installed provider below, falling back to `NATIVE` | Default. |
| `DECENTHOLOGRAMS` | DecentHolograms | One armor-stand line per hologram line (not saved to DecentHolograms' files). |
| `CMI` | CMI | Removed on shutdown; leftover `xalicrates_*` holograms clean up on startup. |
| `HOLOGRAPHICDISPLAYS` | HolographicDisplays (API 3) | For servers using older hologram hosts. |
| `PACKETEVENTS` | PacketEvents | Preferred packet library—virtual `TextDisplay` sent only via packets. |
| `PROTOCOLLIB` | ProtocolLib | Virtual `TextDisplay` via ProtocolLib packets. |
| `NATIVE` | Paper `TextDisplay` entity | Needs no extra plugin; exists while the chunk is loaded. |

Missing or failing providers fall back to `AUTO` with a warning. `holograms.view-range` and `holograms.refresh-ticks` apply to `PACKETEVENTS`, `PROTOCOLLIB`, and `NATIVE` (hologram plugins manage their own view range). Packet holograms show within `view-range`, hide 4 blocks past it to prevent flickering, resend on world change/respawn, and leave no entities behind after crashes.

**Colors:** XaliCrates parses `&` codes, `&#rrggbb`, and MiniMessage per line (converting to legacy `§` + hex for hologram plugins). Exotic third-party color formats are left to XaliChat's `protocolor` parser rather than bundled here.

## Hiding players near a crate

Keep crowds from blocking each other's view around a placed crate:

```yaml
display:
  hide-radius: 4.0
```

Players within `hide-radius` blocks (straight line from the crate center in the same world) cannot see each other until one steps away (`0` disables it). Checked every 5 ticks on each player's Folia region thread. Players reappear automatically when leaving, when the crate is removed/disabled/reloaded, or on shutdown, without interfering with vanish plugins.

## Custom furniture and blocks (Nexo and ItemsAdder)

When `Nexo` and/or `ItemsAdder` are installed (both can run together), placed crates support custom blocks as well as single- and multi-block custom furniture (multi-barrier hitboxes, Nexo interaction/shulker/ghast hitboxes, and ItemsAdder solid or entity-based furniture):

- **Setting and unsetting:** Look at any barrier, custom block, or furniture hitbox and run `/xalicrates set <crate>` or `/xalicrates unset`. Crates anchor to the furniture's base entity so holograms center properly and every hitbox opens (right-click) or previews (left-click) the crate—even for legacy single-barrier records.
- **Physical crate items:** Set `crate-item.material` to `nexo:<id>`, `itemsadder:<ns>:<id>`, or `ia:<ns>:<id>` to place custom furniture/block crates directly (including as coordinate placements or lucky chests).
- **Protection and removal:**
  - Non-admin clicks cancel custom block placement, furniture actions, and breaking, and furniture entities are protected from damage and explosions.
  - `crates.keep-block-consistent` waits for chunk entities (`EntitiesLoadEvent`), never respawns entity-backed furniture on restart, and never overwrites custom furniture, custom blocks, or custom heads (`hdb:`/`head:`/`texture:`) with vanilla chests.
  - Staff with `xalicrates.admin` can sneak-break any hitbox to remove both the crate and custom furniture/block cleanly without duplicate drops. Dynamic and lucky chests remove cleanly when used or expired.

## Migration from other crate plugins

Run in-game or in the console (without the leading `/` in console):

```text
/xalicrates migrate specializedcrates --dry-run
/xalicrates migrate specializedcrates --overwrite
/xalicrates migrate crazycrates --dry-run
/xalicrates migrate excellentcrates --dry-run
```

Existing physical keys from other plugins have no serials or XaliCrates tags. To temporarily accept SpecializedCrates keys, set `keys.require-pdc-tag: false` (note that copies cannot be blocked in that mode), or have staff swap them with `/xalicrates give`.

- **SpecializedCrates:** Converts `Crates/*.crate`, `Crates/*.multicrate`, legacy `Rewards.yml`, `animations/*.yml`, `ActiveCrates.db`, `PlayerData.db`, `PlayerData/*.db`, and MySQL `scPlayerStats` (`SQL.yml`), plus generates XaliMenu `.conf` menus for custom previews and multi-crates.
- **CrazyCrates:** Converts `crates/*.yml` (prizes, inline `Items:`, `Alternative-Prize`, `Max-Pulls`, holograms, animations), `locations.yml`, and `data.yml` virtual keys.
- **ExcellentCrates:** Converts `crates/*.yml`, `keys/*.yml` (mapping extra keys to `key.accepted-keys`), `rarities.yml`, `Limits`, and `Block.Locations`.

## Placeholders

**Built-in player placeholders (no PlaceholderAPI needed):** Standard `util` placeholders (`{player_name}`, `{player_uuid}`, `{player_level}`, `{player_health_rounded}`, `{player_world}`, `{player_ping}`, `{player_colored_ping}`, `{player_has_permission_<node>}`, and more) work in actions, commands, inventory/animation titles, item names/lore/materials, reward holograms, XaliMenu catalogs, and per-viewer packet holograms.

**Reward placeholders (in reward configs, display items, commands, and open/tier actions):** Support `LocalizedPlaceholders` formatters like `{rarity|upper}` and `{wins|plural:win,wins}` (plus `reward_`-prefixed forms like `{reward_chance}` in open actions):

| Placeholder | Meaning |
|---|---|
| `{chance}`, `%chance%`, `{base_chance}`, `{weight}` | Player-adjusted odds (with luck and win caps), raw base odds, and configured weight. |
| `{rarity}`, `{rarity_id}`, `{reward}`, `{displayname}`, `{crate}`, `{cratename}`, `{amount}` | Rarity label/ID, reward ID/display name, crate ID/display name, and reward item amount. |
| `{guaranteed}`, `{obtainable}` | Whether the reward is guaranteed or still winnable by this player. |
| `{wins}`, `{max_wins}`, `{remaining_wins}`, `{global_wins}`, `{global_max_wins}` | Per-player and server-wide win counts and caps. |

**PlaceholderAPI (`%xcrates_<key>%`):** Requires PlaceholderAPI. All placeholders (including loaded crate IDs) are published via `getPlaceholders()` for `/papi parse` tab completion and `/papi info xcrates`, with built-in protection that stops infinite placeholder loops.

| Group | Placeholders (`%xcrates_...%`) |
|---|---|
| Keys and crates | `keys_<crate>` (`virtual_keys_<crate>`), `physical_keys_<crate>`, `total_keys_<crate>`, `total_virtual_keys` (`virtual_keys_total`), `crates_<crate>` (`virtual_crates_<crate>`), `placed`, `cooldown_<crate>`, `crate_name_<crate>` |
| Reward details | `reward_name_<crate>_<reward>`, `reward_chance_<crate>_<reward>`, `reward_base_chance_<crate>_<reward>`, `reward_weight_<crate>_<reward>`, `reward_rarity_<crate>_<reward>`, `reward_rarity_name_<crate>_<reward>`, `reward_amount_<crate>_<reward>`, `reward_guaranteed_<crate>_<reward>`, `reward_fallback_only_<crate>_<reward>`, `reward_bonus_eligible_<crate>_<reward>`, `reward_obtainable_<crate>_<reward>` |
| Reward win caps | `reward_wins_<crate>_<reward>`, `reward_max_wins_<crate>_<reward>`, `reward_remaining_wins_<crate>_<reward>`, `reward_global_wins_<crate>_<reward>`, `reward_global_max_wins_<crate>_<reward>` |
| Last win & lucky chests | `last_player_<crate>`, `last_reward_<crate>`, `last_reward_name_<crate>`, `last_crate_opened`, `last_crate_opened_rewards`, `lucky_enabled` |
| Stats & leaderboards | `opens_<period>`, `opens_<crate>_<period>`, `top_<period>_<n>_player`, `top_<period>_<n>_opens`, `top_<crate>_<period>_<n>_player`, `top_<crate>_<period>_<n>_opens` |

## Extensions and API events

XaliCrates exposes a pure Java/Bukkit public API (`net.xalitoria.crates`) and loads standalone extension jars from `plugins/XaliCrates/extensions/*.jar` (the same model as XaliMenu extensions). External plugins can also register hooks directly via `XaliCratesApi` (unregistered automatically when the plugin disables).

### Code extensions

Extend `net.xalitoria.crates.CrateExtension` (or write a Kotlin `object`) with a public no-arg constructor, compile against `xali-crates-api` and Folia/Paper as `compileOnly` (never shading either or the Kotlin runtime), and place the jar in `plugins/XaliCrates/extensions/`. Every registration is automatically namespaced as `<identifier>:<name>`:

- **Custom animations (`CrateAnimationFactory` / `CrateAnimationSession`):**
  - Build 3D world Display animations, beams, boss bars, mini-games, or guarded inventories (`AnimationContext.createGuardedInventory`).
  - Helpers cover orphan entity cleanup (`tagTemporaryEntity`), keeping placed blocks until finished (`keepsPlacedBlockUntilComplete`), luck/cap-aware rolling (`rollReward`, `rollOpening`), and automatic disconnect/death/reload cleanup.
  - Reference in a crate via `opening.animation: "<ns>:<name>"` (with `opening.animation-settings`) or as a reusable `animations/<id>.yml` preset (`type: EXTENSION`).
- **Custom effects (`CrateEffect` & `AmbientCrateEffect`):** Run custom `OPEN` / `PRE_OPEN` effects from `effects.custom` and `tiers.<rarity>.custom`, or continuous Folia-safe world effects from `ambient.custom`.
- **Custom crate behaviors (`CrateBehavior`):** Attach via `behaviors:` to hook open checks (`checkOpen`), clicks (`onInteract`), dynamic weights/pity (`modifyWeight`), pre-open (`onPreOpen`), delivery (`onRewardDeliver`), completion (`onOpenComplete`), and placement/removal (`onPlace`, `onRemove`).

### Bukkit events

| Event | Cancelable | Purpose |
|---|---|---|
| `CratePreOpenEvent` | Yes | Before payment/open; override `animation`, `skipAnimation`, `silent`, or set `cancelMessage`. |
| `KeyUseEvent` | Yes | Before spending keys (exposes `keyCrateId` for shared keys and `amount` for bulk opens). |
| `CrateAnimationStartEvent` | No | After payment, right before animation starts; override `animationId` or `skipAnimation`. |
| `CrateRewardRollEvent` | No | After rewards roll (normal, batch, or reroll); inspect `initialRewards` or mutate `rewardIds`. |
| `CrateRerollEvent` | Yes | When clicking Reroll in Claim/Reroll GUI; inspect/adjust `cost` or cancel. |
| `CrateRewardDeliverEvent` | Yes | Before each reward delivers; cancel to handle delivery yourself or suppress items/commands. |
| `CrateEffectsPlayEvent` | Yes | Before open or pre-open effects play; cancel or toggle `silent`. |
| `CrateOpenEvent` | No | After rewards are granted or queued; includes location, `placedCrate`, `silent`, and `deferred`. |
| `KeyGiveEvent` / `KeyTakeEvent` | No | When physical or virtual keys are given or taken. |
| `CratePlaceEvent` | Yes | Before placing a crate; adjust `expiresAt` or cancel. |
| `CrateRemoveEvent` | No | After removing a placed crate (`CrateRemoveReason`). |
| `CratePreviewOpenEvent` | Yes | Before opening a reward preview menu. |
| `LuckyChestSpawnEvent` | Yes | Before spawning a mining lucky chest. |
| `CrateReloadEvent` | No | After `/xalicrates reload` finishes reloading crates, animations, and extensions. |

## Tests

Run all unit and web editor tests with `scripts/xali test crates`.

| Test | What it checks |
|---|---|
| `crates/api/test/AddonSurface.kt` | Public API stays free of Kotlin types and `$DefaultImpls`. |
| `RewardRollerTest.kt` | Weighted odds, repeat limits, fallback cycle guard, `%amountX-Y%`. |
| `ValidationAndRegistryTest.kt` | Starter defaults, validation errors/warnings, unknown game names/keys, saving with `.bak`, `config.yml` warnings. |
| `CommandMapTest.kt` | Full Brigadier command tree, per-permission visibility, option parsing, removed legacy commands, and checking that this README lists every permission node. |
| `ConfigFilesTest.kt`, `Messages.kt`, `CrateToggleTest.kt`, `CrateEditingTest.kt` | Default YAML creation, named/plural/safe messages, `enable`/`disable` persistence, and safe in-game editing. |
| `DefaultMenusTest.kt`, `ShippedMenusTest.kt` | Default menu args, writing missing shipped menus into `XaliCrates/menus/` without overwriting edits, `.conf.bak` resets, leftover detection, and legacy menu-name mapping. |
| `CratesDatabaseTest.kt`, `KeyLedgerTest.kt`, `KeyRulesTest.kt` | Guarded virtual balances, physical key serials under concurrency, copy/forge/revoke rejection, key source/location modes, and batch opens. |
| `OptimizationsTest.kt`, `Phase2FeaturesTest.kt`, `Phase3FeaturesTest.kt` | Compiled pools, >500-serial chunking, win caps, luck multipliers, bonus chances, period leaderboards, scaling rerolls, and CrazyCrates/ExcellentCrates migrations. |
| `SpecializedCratesMigratorTest.kt` | Full migration of SpecializedCrates configs, animations, menus, and databases. |
| `ItemProtectionTest.kt`, `ProximityRulesTest.kt`, `HologramTest.kt`, `CustomFurnitureTest.kt` | Ground-item protection & void rescue, hide-radius rules, hologram providers/viewers, and multi-barrier Nexo/ItemsAdder furniture crates. |
| `AnimationTitleTest.kt`, `PlayerPlaceholdersTest.kt`, `RewardPlaceholdersTest.kt` | In-place animation titles, `{player_...}` and reward placeholders, loop protection, and `%xcrates_reward_*%` fields. |
| `EditorSecurityTest.kt`, `GuiGuardTest.kt`, `RelayCryptoTest.kt` | Web editor IP/privilege checks, GUI click allowlist, ViaVersion pre-hashed bands and canceled-click resyncs, and AES-256-GCM relay crypto. |
| `ExtensionsAndEventsTest.kt` | Extension jar lifecycle, namespacing, custom animations/effects/behaviors, and Bukkit events. |
| `crates/editor/test/SchemaTest.kt` & `crates/editor/web/test/` | Keeps `schema.json` in sync and tests YAML parsing, validation, store undo/redo, suggestions, playback, and relay crypto. |

*(Paper tests live under `crates/paper/test/`.)*

## See also

- [Public API Wiki](wiki/Public-API.md)
- [XaliCrates web editor](editor/README.md)
- [Shared editor-core](../editor-core/README.md)
- [XaliMenu](../menu/README.md)
- [XaliRedeem](../redeem/README.md)

## License

Copyright (C) 2026 Xalitoria. Licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`), see [`LICENSE`](LICENSE). The `api` module is licensed under the **Mozilla Public License Version 2.0** (`MPL-2.0`), see [`api/LICENSE`](api/LICENSE).
