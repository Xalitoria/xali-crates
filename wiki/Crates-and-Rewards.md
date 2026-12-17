# Crates and Rewards

Every crate lives in its own YAML file at `plugins/XaliCrates/crates/<id>.yml`. The lowercase filename without `.yml` is the crate ID used in commands, menus, placeholders, and the API.

## Crate Types (`obtain` and `multi-crate`)

| Type | Config Setting | How It Works |
|---|---|---|
| **Static crate** | `obtain: STATIC` *(default)* | Placed permanently in your world with `/xalicrates set <crate>`, or opened virtually from `/xalicrates`. |
| **Dynamic crate** | `obtain: DYNAMIC` | Given as a physical item (`/xalicrates give <player> <crate> 1 crate physical`). Players place it in the world or sneak and right-click it in hand (`crates.open-in-hand: true`, `crates.sneak-for-open-in-hand: true` by default) to open and consume it. |
| **Lucky chest** | `obtain: LUCKY_CHEST` | Spawns randomly while players mine blocks that match `lucky-chest:` rules. |
| **Multi-crate** | `multi-crate.enabled: true` | Opens a XaliMenu chooser (per-crate `menus.multi-crate`, or global `menus.multi` in `config.yml`) listing child crates from `multi-crate.crates`. Do not add `rewards` to a multi-crate. |

### Static Crate Example

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
enabled: true
display-name: "&d&lMythic Crate"
# Optional permission required to open this crate
permission: "crates.mythic"
obtain: STATIC

display:
  # BLOCK or ENTITY
  kind: BLOCK
  # Hides other players standing within 4 blocks of the crate
  hide-radius: 4.0

crate-item:
  material: ender_chest
  name: "&d&lMythic Crate"
  glow: true

key:
  required: true
  # Optional per-crate overrides for config.yml keys.* settings
  source: PHYSICAL_FIRST
  physical-location: INVENTORY
  # Optional: extra crate IDs whose keys also open this crate (only add IDs that exist, e.g. universal.yml)
  # accepted-keys:
  #   - universal
  item:
    material: tripwire_hook
    # %serial% shows the first 8 characters of this key's unique ID
    name: "&dMythic Key &8(#%serial%)"
    lore:
      - "&7Right-click a Mythic Crate to open."
    glow: true

cost:
  amount: 0.0
  currency: ""
  key-or-economy: false

cooldown:
  duration: 0s
  per-location: false
  bypass-permission: "crates.mythic.bypass"

opening:
  animation: csgo
  inventory-title: "&8&l> &d%cratename%"
  allow-skip: true
  auto-close: true
  # -1 inherits crates.required-slots from config.yml
  required-slots: -1
  # DENY, DROP, or REDEEM
  full-inventory: REDEEM
  reward-count: 1
  # Extra roll chances after the base reward
  bonus-chances: [25.0, 10.0]
  # OVERALL, CHAINED, or INDEPENDENT
  bonus-mode: INDEPENDENT

# Define any custom rarity tiers referenced by your rewards so startup does not warn
tiers:
  common:
    display-name: "&7Common"
  mythic:
    display-name: "&d&lMYTHIC"

rewards:
  diamonds:
    weight: 50.0
    rarity: common
    display-item:
      material: diamond
      amount: 8
      name: "&b8x Diamonds"
      lore:
        - "&7Chance: &f{chance}%"
    give-item:
      enabled: true
      keep-name: false
      keep-lore: false
  mythic_sword:
    weight: 5.0
    rarity: mythic
    max-wins: 1
    global-max-wins: 10
    display-item:
      material: netherite_sword
      name: "&d&lMythic Blade"
      lore:
        - "&7Chance: &f{chance}% &8(Base: {base_chance}%)"
        - "&7Remaining wins: &f{remaining_wins}"
      enchantments:
        sharpness: 5
        unbreaking: 3
    give-item:
      enabled: true
    # If the player already has this permission, grant diamonds instead
    fallback:
      permission: "crates.already_owns_blade"
      reward: diamonds
      bypass-permission: "xalicrates.admin"
```

### Dynamic Crate Example

A `DYNAMIC` crate works like a lootbox item players carry, place, or right-click in their hand:

**File:** `plugins/XaliCrates/crates/starter_box.yml`
```yaml
enabled: true
display-name: "&e&lStarter Lootbox"
obtain: DYNAMIC

crate-item:
  material: shulker_box
  name: "&e&lStarter Lootbox"
  lore:
    - "&7Sneak and right-click in hand, or place it down to open!"
  glow: true

key:
  # No separate key needed — the lootbox item itself is consumed
  required: false

opening:
  animation: open-chest
  full-inventory: REDEEM

tiers:
  common:
    display-name: "&7Common"
  rare:
    display-name: "&9Rare"

rewards:
  starter_coins:
    weight: 60.0
    rarity: common
    display-item:
      material: gold_ingot
      name: "&6100–500 Coins"
    commands:
      # %amountX-Y% picks a random whole number between X and Y
      - "eco give {player} %amount100-500%"
  golden_apples:
    weight: 40.0
    rarity: rare
    display-item:
      material: golden_apple
      amount: 4
    give-item:
      enabled: true
```

Give one to a player with:

```text
/xalicrates give Steve starter_box 1 crate physical
```

### Multi-Crate Example

**File:** `plugins/XaliCrates/crates/spawn_hub.yml`
```yaml
enabled: true
display-name: "&d&lSpawn Crates"
obtain: STATIC

crate-item:
  material: ender_chest
  name: "&d&lSpawn Crates"
  glow: true

key:
  required: false

multi-crate:
  enabled: true
  crates:
    - vote
    - rare
    - mythic
```

## Keys: Physical, Virtual, and Shared

### Tracked Physical Keys (Anti-Dupe)

Every physical key gets a unique serial ID saved in the database before the item enters a player's inventory. When a player opens a crate or deposits a physical key:

1. XaliCrates removes the item from the player's inventory first.
2. It marks that serial ID as used in the database in one atomic (all-or-nothing) check.
3. The crate only opens (or the deposit only completes) if that serial ID was still active.

This stops common exploits automatically:

- **Duplicated keys**: Only the first copy works. Every extra copy with the same ID is blocked and removed.
- **Forged or edited keys**: Keys with unknown or mismatched IDs are removed.
- **Multi-server races**: Using copies on two servers sharing MariaDB or MySQL only works once.
- **Rollbacks**: Restoring an already-used key from a backup will not make it work again.

When an invalid key is blocked, XaliCrates logs who originally received it and who tried to spend it. It also alerts online staff with `xalicrates.alerts` (`keys.alert-staff: true`) and runs `keys.on-invalid-commands` (`{player}`, `{uuid}`, `{crate}`, `{serial}`, and `{type}`: `copied`, `forged`, or `revoked`).

### Physical Key Stacking and Overflow Rules

Because every physical key has its own unique ID, **physical keys never stack**. Here is how each command handles full inventories and large amounts (`2,304` = `36 inventory slots x 64 items`):

| Action | Overflow and Limit Rules |
|---|---|
| **`/xalicrates claim`** | Stops at the player's empty inventory slots. Leftover keys stay virtual. |
| **`/xalicrates give ... key physical`** | Rejects amounts over `2,304` per player per command. Overflow keys become virtual when `keys.virtual-on-full-inventory: true` (the default), or follow `crates.full-inventory` when `false`. Even when `false`, anything past empty slots + `54` overflow items becomes virtual. |
| **`/xalicrates give ... crate physical`** | Rejects amounts over `2,304` per player per command. |
| **API (`givePhysicalKeys` / `givePhysicalCrates`)** | Does not reject at `2,304` — extra physical crate items beyond `2,304` (and overflowing keys) convert to virtual storage automatically. |
| **Inspecting and revoking keys** | Add `%serial%` to `key.item.name` or `key.item.lore` to show the first 8 characters of the ID. Staff can inspect keys with `/xalicrates lookup key <serial>` or cancel unused ones with `/xalicrates revoke <serial>`. |

### Key Options and Click Commands

| Crate Key | Default | Description |
|---|---|---|
| `key.required` | `true` | Requires a key to open this crate. |
| `key.source` | `null` *(inherits `keys.source`)* | `PHYSICAL_FIRST`, `VIRTUAL_FIRST`, `PHYSICAL_ONLY`, or `VIRTUAL_ONLY`. |
| `key.physical-location` | `null` *(inherits `keys.physical-location`)* | Where the key must be held: `INVENTORY`, `EITHER_HAND`, or `MAIN_HAND`. |
| `key.accepted-keys` | `[]` | Other crate IDs whose physical or virtual keys can also open this crate. |
| `key.left-click-preview` | `true` | Left-clicking **air or a non-crate block** while holding this key opens the reward preview (placed crates always preview on left-click). |
| `key.commands` | empty lists | Commands run when clicking with a valid, active physical key (`left-click`, `right-click`, `shift-left-click`, `shift-right-click`), with a 500ms cooldown per player. Runs as console by default; prefix with `player:` to run as the player. Expands `{player}`, `%player%`, `{player_...}`, and PlaceholderAPI (not `{crate}` or `{reward}`). |

Example `key.commands` block:

**File:** `plugins/XaliCrates/crates/vote.yml`
```yaml
key:
  commands:
    # Runs as console by default (vanilla /tell does not parse & color codes)
    right-click:
      - "tell {player} Head to /warp crates to use your Vote Key!"
    # Prefix with "player:" to run as the player
    shift-right-click:
      - "player:warp crates"
```

Players can switch between virtual and physical keys with `/xalicrates claim [crate [amount|all]]` and `/xalicrates deposit [crate [amount|all]]` (`virtual.allow-key-deposit: true`). They can also trade virtual keys with `/xalicrates keys send <player> <crate> [amount]`.

### Ground-Item Protection

Protect dropped physical keys and crate items (including ones inside shulker boxes and bundles) globally in `config.yml` (`keys.protection`, `crates.protection`) or per crate (`key.protection`, `crate-protection`):

| Flag | Default | What It Protects Against |
|---|---|---|
| `invulnerable` | `false` | Lava, fire, explosions, cactus, lightning, and mob pickup (`/kill` still removes items). |
| `no-despawn` | `false` | Normal 5-minute ground despawn timer. |
| `void-rescue` | `false` | Falling into the void. Teleports the item up to safe ground (skipping lava and the Nether roof), or turns tracked keys into virtual keys if no safe floor exists (such as the End void). |

> [!NOTE]
> Ground-clearing plugins (such as ClearLag) delete dropped items directly without firing damage or despawn events. Exclude crate keys and crate items in those plugins' configs.

## Items and Custom Plugin Prefixes

`crate-item`, `key.item`, `rewards.<id>.display-item`, and `rewards.<id>.items[]` all share the same item format:

- **Materials**: Any vanilla Bukkit material (`diamond`, `ender_chest`) plus:
  - `nexo:<id>` (Nexo)
  - `itemsadder:<namespace>:<id>` or `ia:<namespace>:<id>` (ItemsAdder)
  - `hdb:<id>` or `headdatabase:<id>` (HeadDatabase)
  - `head:<playerName>` (player skull; supports `{player_name}`)
  - `texture:<base64>` (custom Base64 head texture)
- **Extra item fields**:
  - **Basics and style**: `amount` (`1..99`), `name`, `lore`, `glow`, `damage`, `custom-model-data`, `item-model`, `unbreakable`, `enchantments`, and `flags`.
  - **Special items**: `color` (`#RRGGBB` for leather armor and potions), `potion-effects` (`effect`, `duration`, `amplifier`), `base-color`, `patterns` (`pattern`, `color`), `firework`, and `attributes` (`attribute`, `amount`, `operation`, `slot`).
  - **Saved full-item data (`data`)**: Created by the in-game editor (up to 64 KB of data). It keeps custom components, shulkers, and skins while still applying `amount`, `name`, and `lore`. YAML `lore` stays empty on import so the original lore stays inside `data` unless you set `lore:` yourself.

### Custom Item, Command, Shulker, and Linked Reward Examples

**File:** `plugins/XaliCrates/crates/mythic.yml` *(reward examples)*
```yaml
rewards:
  # Command reward using random integer ranges (%amountX-Y%)
  coin_pouch:
    weight: 45.0
    rarity: common
    display-item:
      material: "hdb:41283" # HeadDatabase custom head
      name: "&6Coin Pouch &7(100–500)"
    commands:
      - "eco give {player} %amount100-500%"

  diamonds:
    weight: 30.0
    rarity: common
    display-item:
      material: diamond
      amount: 8
    give-item:
      enabled: true

  golden_apples:
    weight: 20.0
    rarity: rare
    display-item:
      material: golden_apple
      amount: 4
    give-item:
      enabled: true

  # Nexo custom weapon + linked bonus reward
  dragon_katana:
    weight: 5.0
    rarity: mythic
    display-item:
      material: "nexo:dragon_katana"
      name: "&d&lDragon Katana"
    give-item:
      enabled: true
    # Automatically grants bonus_title whenever dragon_katana is won
    linked-rewards:
      - bonus_title

  bonus_title:
    fallback-only: true
    display-item:
      material: name_tag
      name: "&dDragon Slayer Tag"
    commands:
      - "lp user {player} permission set xalitags.tag.dragon true"

  # Shulker box pre-filled with other item rewards defined in this same crate
  raid_bundle:
    weight: 10.0
    rarity: rare
    display-item:
      material: purple_shulker_box
      name: "&5Raid Supply Box"
    give-item:
      enabled: true
    shulker-contents:
      - diamonds
      - golden_apples
```

## Rewards, Weights, Caps, Luck, and Bonus Rolls

### Reward Fields

| Field | Default | Description |
|---|---|---|
| `weight` | `10.0` | Roll weight (`0.0..1000000.0`). Win chance is `this reward's weight / total eligible weight * 100`. |
| `rarity` | `"default"` | Tier ID under `tiers:` for win effects, sounds, particles, fireworks, and display name. |
| `guaranteed` | `false` | Always given alongside rolled rewards (still respects `max-wins` and `global-max-wins`). |
| `fallback-only` | `false` | Cannot be rolled directly; only granted through `fallback.reward` or `linked-rewards`. |
| `display-item` | `diamond` | Item shown in previews and animations, and given when `give-item.enabled: true`. |
| `give-item` | `enabled: false`, `keep-name: true`, `keep-lore: true` | Gives `display-item` to the player when `enabled: true`. |
| `items` | `[]` | Extra item stacks given on win. |
| `commands` | `[]` | Console commands run on win. Supports placeholders and `%amountX-Y%` random whole-number ranges. |
| `player-commands` | `[]` | Commands run as the winning player. |
| `linked-rewards` | `[]` | Other reward IDs in the same crate awarded together with this reward. |
| `shulker-contents` | `[]` | Other reward IDs in the same crate packed inside `display-item` when it is a shulker box. |
| `fallback` | `null` | `permission`, `reward`, `bypass-permission` (`"xalicrates.admin"`). Gives `fallback.reward` if the player already has `fallback.permission` and lacks `bypass-permission`. |
| `repeat` | `chance: 0.0`, `max: 1` | Chance (`0..100`) to win this reward again in one multi-reward opening, up to `max` **total** wins (not extra wins). `max: 1` never repeats; set `max: 2` or higher to allow repeats. If `repeat` blocks every reward, XaliCrates falls back to the full eligible pool. |
| `redeem` | `mode: AUTO`, `voucher: null`, `voucher-amount: 1` | `AUTO` (overflow only when `full-inventory: REDEEM`), `ALWAYS` (always deliver to `/redeem`), or `NEVER`. `voucher` grants a XaliRedeem voucher ID. |
| `max-wins` | `0` | Per-player lifetime win limit (`0` = unlimited). Reset with `/xalicrates reset wins <player> [crate] [reward]`. |
| `global-max-wins` | `0` | Server-wide win limit (`0` = unlimited). Reset with `/xalicrates reset wins all [crate] [reward]`. |
| `bonus-eligible` | `true` | Whether this reward can be picked during `bonus-chances` rolls. |

### Permission Luck Multipliers

Give specific ranks higher weights on rarer rewards in `config.yml`:

**File:** `plugins/XaliCrates/config.yml`
```yaml
luck:
  # VIPs get 1.5x weight on rare, epic, and mythic rewards
  - permission: "crates.luck.vip"
    multiplier: 1.5
    priority: 10
    rarities: ["rare", "epic", "mythic"]
  # MVPs override VIPs (higher priority) with 2x weight on rare, epic, and mythic rewards
  - permission: "crates.luck.mvp"
    multiplier: 2.0
    priority: 20
    rarities: ["rare", "epic", "mythic"]
```

For each reward's rarity, XaliCrates picks the highest-priority rule the player has. Updated win odds automatically appear in previews, animations, `{chance}`, and `%xcrates_reward_chance_...%`.

> [!NOTE]
> **Why you should list specific `rarities`:** Leaving `rarities: []` multiplies **every** reward by the same number, which keeps every reward's relative percentage the same! Boost only rarer tiers (like `["rare", "epic", "mythic"]`) so their weight grows compared to common rewards. For example, in `mythic.yml` (`50` common + `5` mythic = `9.09%` base), VIP (`1.5x` mythic) raises Mythic Blade to `13.04%`, and MVP (`2.0x` mythic) raises it to `16.67%`.

### Multi-Reward Bonus Chances (`bonus-chances`)

Each open rolls `opening.reward-count` (`1..54`) base rewards, adds any `guaranteed` rewards, and then rolls extra rewards from `opening.bonus-chances` using `opening.bonus-mode`:

- **`INDEPENDENT`** *(default)*: Each percentage rolls on its own (`[50.0, 25.0]` can grant 0, 1, or 2 extra rewards).
- **`CHAINED`**: Rolls entries in order and stops on the first miss (`[50.0, 25.0]` only rolls 25% if 50% wins).
- **`OVERALL`**: Rolls one random number from `0` to `100` and grants one bonus reward for each entry higher than that roll.

### Bulk Opening and Win Caps

Shift-right-clicking a static crate opens up to `keys.max-shift-click-opening` keys at once (with a confirmation click when `keys.shift-click-confirm: true`). Bulk opening requires a key-based crate with no active cooldown. If every reward in a crate has a `max-wins` or `global-max-wins` limit, XaliCrates automatically caps the batch size so players never waste extra keys after all limited rewards run out.

## Economy Costs, Cooldowns, and Rerolls

### Economy Costs (`cost`)

- `cost.amount` (`0.0`): Money charged through Vault or VaultUnlocked.
- `cost.currency` (`""`): Optional VaultUnlocked currency name (leave empty for the default currency).
- `cost.key-or-economy` (`false`): When `true` with `key.required: true`, players can pay with **either** a key or money.

### Cooldowns (`cooldown`)

- `cooldown.duration` (`"0s"`): Wait time between opens (for example, `"24h"`).
- `cooldown.per-location` (`false`): Tracks cooldown separately for each placed crate block instead of per crate type.
- `cooldown.bypass-permission` (`null`): Permission that skips this cooldown.

### Post-Roll Claim / Reroll (`reroll`)

When `reroll.enabled: true`, single openings end with a Claim/Reroll menu. Players can either keep their reward or pay money to roll again.

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
reroll:
  enabled: true
  max-rerolls: 3
  cost: 500.0
  currency: ""
  # Doubles cost each attempt: 500, 1000, 2000
  cost-scale: 2.0
  cost-step: 0.0
  permission: "crates.mythic.reroll"
  free-permission: "crates.mythic.reroll.free"
  # Keep the current reward if the player closes the menu
  claim-on-close: true
```

| Key | Default | Description |
|---|---|---|
| `reroll.enabled` | `false` | Turns on the Claim/Reroll menu. |
| `reroll.max-rerolls` | `1` (`1..50`) | Maximum rerolls per crate open. |
| `reroll.cost` | `0.0` | Starting price for the first reroll. |
| `reroll.currency` | `""` | Optional VaultUnlocked currency name. |
| `reroll.cost-scale` | `1.0` | Multiplies the cost after each reroll. |
| `reroll.cost-step` | `0.0` | Adds a flat amount after each reroll. |
| `reroll.permission` | `null` | Optional permission required to reroll. |
| `reroll.free-permission` | `null` | Optional permission that makes rerolls free. |
| `reroll.claim-on-close` | `true` | Automatically claims the current reward if the player closes the menu. |

Price formula for reroll attempt `n` (`0` = first reroll):

```text
cost(n) = cost * (cost-scale ^ n) + (cost-step * n)
```

## XaliMenu and XaliRedeem Integration

### XaliMenu

XaliCrates registers catalogs, actions, conditions, and a display-only item source so you can design custom XaliMenu menus:

| Extension Kind | IDs and Parameters |
|---|---|
| **Catalogs** | `xalicrates:crates` (`multi-crate`, `enabled-only`, `owned-only`), `xalicrates:rewards` (`crate`, `include-fallback`), `xalicrates:keys` (`only-owned`), `xalicrates:history` (`limit`) |
| **Actions** | `xalicrates:open` (`crate`, `skip-animation`, `virtual`), `xalicrates:preview` (`crate`), `xalicrates:claim-key` (`crate`, `amount`), `xalicrates:deposit-key` (`crate`, `amount`), `xalicrates:toggle-lucky` |
| **Conditions** | `xalicrates:has-key` (`crate`, `amount`, `virtual-only`, `physical-only`), `xalicrates:can-open` (`crate`), `xalicrates:on-cooldown` (`crate`) |
| **Item source** | `xalicrates:crate/<id>`, `xalicrates:key/<id>`, `xalicrates:reward/<crate>/<reward>` (display-only; no real key ID or hidden tags) |

> [!NOTE]
> Watch the slight spelling difference in catalog filters: `xalicrates:crates` uses `owned-only`, while `xalicrates:keys` uses `only-owned`.

**Catalog fields**:

- `xalicrates:crates`: `id`, `name`, `material`, `keys`, `physical_keys`, `total_keys`, `crates`, `cost`, `cooldown`, `can_open`, `reward_count`
- `xalicrates:rewards`: `id`, `crate`, `name`, `material`, `chance`, `base_chance`, `weight`, `rarity`, `rarity_name`, `guaranteed`, `wins`, `max_wins`, `remaining_wins`, `global_wins`, `global_max_wins`, `obtainable`
- `xalicrates:keys`: `id`, `name`, `material`, `keys`, `physical_keys`, `crates`
- `xalicrates:history`: `crate`, `rewards`, `time`, `virtual`, `material`

> [!WARNING]
> XaliMenu always shows catalog fields (like `{name}`) as plain text without color codes. To keep colored crate names, leave `name` out when using `material = "{material}"` (`xalicrates:crate/<id>` keeps its own colored name), or use `%xcrates_crate_name_{id}%`.

Per-crate `menus:` overrides:

- `menus.preview`: Custom preview menu ID.
- `menus.multi-crate`: Custom multi-crate menu ID (overrides global `menus.multi` in `config.yml`).
- `menus.hide-unobtainable` (`false`): Hides rewards that reached `max-wins` or `global-max-wins` from preview menus.

Here is an example custom XaliMenu hub showing crates and key counts:

**File:** `plugins/XaliMenu/menus/custom-crates.conf`
```hocon
title = "&8Server Crates &7({page}/{pages})"
size = 45
refresh = 5s

matrix {
  cells = ["#########", "#xxxxxxx#", "#xxxxxxx#", "#xxxxxxx#", "#########"]
  map { "#" = border }
}

pages {
  catalog { type = "xalicrates:crates", enabled-only = true }
  layout = ["#########", "#xxxxxxx#", "#xxxxxxx#", "#xxxxxxx#", "#########"]
  cell = "x"
  item {
    material = "{material}"
    # Leave out "name" so xalicrates:crate/{id} keeps its colored name (or use "%xcrates_crate_name_{id}%")
    lore = [
      "&7Virtual Keys: &d{keys} &8(Physical: {physical_keys})",
      "&7Rewards: &f{reward_count}",
      "",
      "&aLeft-click &7to preview rewards",
      "&eRight-click &7to open crate"
    ]
    update = true
    click.left.actions = [{ type = "xalicrates:preview", crate = "{id}" }]
    click.right.actions = [{ type = "xalicrates:open", crate = "{id}", virtual = true }]
  }
}

items {
  border { material = "gray_stained_glass_pane", name = " " }
  close { material = "barrier", slot = 40, priority = -1, name = "&cClose", click.any.actions = [{ type = "close" }] }
}
```

### XaliRedeem

When [XaliRedeem](https://wiki.xalitoria.com/xali-redeem/) is installed and `redeem.enabled: true`:

- `full-inventory: REDEEM` sends overflow items straight to `/redeem` automatically without needing pre-made vouchers.
- `rewards.<id>.redeem.mode: ALWAYS` always sends that reward to `/redeem`.
- `rewards.<id>.redeem.voucher: <id>` (with optional `voucher-amount`) grants a configured XaliRedeem voucher.

## Placed Crates, Furniture, Hide Radius, and Holograms

### Placing Crates and Nexo / ItemsAdder Furniture

Look at a block or supported Nexo/ItemsAdder furniture within 6 blocks and run `/xalicrates set <crate>` (or pass `<world> <x> <y> <z>`). Remove a placed crate with `/xalicrates unset` (or sneak-break it with `xalicrates.admin`), or remove every copy with `/xalicrates unset all <crate>`.

With **Nexo** or **ItemsAdder**:

- Single- and multi-block furniture anchors to the main furniture piece. Holograms stay centered and clicking any hitbox opens or previews the crate.
- Setting `crate-item.material` to `nexo:<id>`, `itemsadder:<namespace>:<id>`, or `ia:<namespace>:<id>` places custom furniture or blocks when physical crate items or lucky chests spawn.
- `crates.keep-block-consistent: true` restores vanilla crate blocks after chunk loads without replacing custom furniture, custom blocks, or custom player heads.

### Hide Radius (`display.hide-radius`)

Hide nearby players standing around the same placed crate so crowds do not block the view (default `0.0`, disabled):

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
display:
  hide-radius: 4.0
```

Players within `hide-radius` blocks of the same placed crate are hidden from each other until they step away. Vanish plugins are not affected.

### Holograms

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
hologram:
  enabled: true
  lines:
    - "&d&lMythic Crate"
    - "&7Right-click to open"
    - "&7Keys: &f%xcrates_total_keys_mythic%"
  offset: 0.0
  animation:
    # NONE, TEXT_CHANGE, or MULTI_LINE_CHANGE
    type: NONE
    interval: 20
    prefixes: ["&d", "&5", "&f"]
  # Floating reward line shown briefly when someone wins
  reward-line: "&a+ &f%reward% &a+"
  reward-duration: 3s
  reward-offset: 0.3
```

`holograms.provider: AUTO` picks the first installed provider in order: `DECENTHOLOGRAMS`, `CMI`, `HOLOGRAPHICDISPLAYS`, `PACKETEVENTS`, `PROTOCOLLIB`, and finally `NATIVE` (Paper text displays). Packet providers (`PACKETEVENTS` and `PROTOCOLLIB`) show personal `{player_...}` and PlaceholderAPI values for each viewer within `holograms.view-range`, with a 4-block buffer so holograms do not flicker at the edge.

## Lucky Chests

Set `obtain: LUCKY_CHEST`, disable keys (`key.required: false`), and add a `lucky-chest:` block plus rewards so surprise chests spawn while mining:

**File:** `plugins/XaliCrates/crates/lucky.yml`
```yaml
enabled: true
display-name: "&e&lLucky Chest"
obtain: LUCKY_CHEST

key:
  required: false

lucky-chest:
  # Percent chance per mined block (0.0..100.0)
  chance: 1.5
  # WHITELIST or BLACKLIST
  block-filter: WHITELIST
  blocks:
    - stone
    - deepslate
    - diamond_ore
  worlds:
    - world
  # Checks either xalicrates.luckychest or xalicrates.luckychest.<id>
  require-permission: true
  # Overrides config.yml lucky-chest.despawn-after
  despawn-after: 5m
  # Overrides config.yml lucky-chest.give-item-instead
  give-item-instead: false

rewards:
  lucky_diamonds:
    weight: 60.0
    display-item:
      material: diamond
      amount: 2
      name: "&b2x Diamonds"
    give-item:
      enabled: true
  lucky_xp:
    weight: 40.0
    display-item:
      material: experience_bottle
      amount: 8
      name: "&a8x XP Bottles"
    give-item:
      enabled: true
```

Players with `xalicrates.luckychest.toggle` can turn personal lucky chests on or off with `/xalicrates luckychest [on|off]`.

## Custom Behaviors

Attach custom rules (like pity counters, milestones, or level requirements) with `behaviors:`:

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
behaviors:
  - type: "cinematic:pity"
    settings:
      min-level: "10"
      target-rarity: "mythic"
      threshold: "50"
```

Behaviors come from an [extension jar](Extensions) or a plugin using the [Public API](Public-API). They can block openings, react to clicks, adjust reward weights, replace reward delivery, track completed opens, or react when crates are placed and removed.
