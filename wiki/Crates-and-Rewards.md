# Crates and Rewards

Each crate is defined in `plugins/XaliCrates/crates/<id>.yml`. The lowercased filename (without `.yml`) is the crate ID used in commands, menus, placeholders, and the API.

## Crate Types (`obtain` and `multi-crate`)

| Type | Config | Behavior |
|---|---|---|
| **Static crate** | `obtain: STATIC` *(default)* | Placed permanently via `/xalicrates set <crate>` or opened virtually via `/xalicrates`. |
| **Dynamic crate** | `obtain: DYNAMIC` | Given as a physical crate item (`/xalicrates give <player> <crate> 1 crate physical`). Placed in-world or right-clicked in air (`crates.open-in-hand: true`) to open and consume. |
| **Lucky chest** | `obtain: LUCKY_CHEST` | Spawns while mining blocks matching `lucky-chest:` rules. |
| **Multi-crate** | `multi-crate.enabled: true` | Opens a XaliMenu chooser (`menus.multi-crate` or `menus.multi`) listing child crates from `multi-crate.crates`. Do not define `rewards` on a multi-crate. |

### Crate Example

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
enabled: true
display-name: "&d&lMythic Crate"
permission: "crates.mythic"
obtain: STATIC

display:
  kind: BLOCK # BLOCK or ENTITY
  hide-radius: 4.0 # Hides nearby players within 4 blocks of the crate

crate-item:
  material: ender_chest
  name: "&d&lMythic Crate"
  glow: true

key:
  required: true
  source: PHYSICAL_FIRST # Optional per-crate override
  physical-location: INVENTORY # Optional per-crate override
  accepted-keys:
    - universal
  item:
    material: tripwire_hook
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
  inventory-title: "&8&l> &d%crate%"
  allow-skip: true
  auto-close: true
  required-slots: -1 # -1 inherits crates.required-slots
  full-inventory: REDEEM # DENY, DROP, or REDEEM
  reward-count: 1
  bonus-chances: [25.0, 10.0]
  bonus-mode: INDEPENDENT # OVERALL, CHAINED, or INDEPENDENT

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
    fallback:
      permission: "crates.already_owns_blade"
      reward: diamonds
      bypass-permission: "xalicrates.admin"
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

---

## Keys: Physical, Virtual, and Shared

### Serialized Physical Keys (Anti-Dupe)

Every issued physical key receives a unique UUID serial recorded in the `<prefix>keys` table before the item is given. When a physical key is used, deposited, or taken:

1. The item is removed on the player's owning region thread.
2. XaliCrates executes an atomic conditional update (`UPDATE ... WHERE state = 'ACTIVE'`).
3. Opening or depositing proceeds only if the update matches an active row.

Protections enforced:
- **Duplicated keys**: Only the first spent copy succeeds; all copies sharing the serial are rejected and removed.
- **Forged or edited keys**: Items with unknown or mismatched serials are removed.
- **Multi-server races**: Simultaneous spends on two servers sharing MariaDB/MySQL count once.
- **Rollbacks**: Restoring a spent key from backup has no effect.

Rejected keys log the original recipient and prior spender, alert staff with `xalicrates.alerts` (`keys.alert-staff: true`), and execute `keys.on-invalid-commands` (`{player}`, `{uuid}`, `{crate}`, `{serial}`, `{type}` where `{type}` is `copied`, `forged`, or `revoked`).

Because each key holds a unique serial, **physical keys never stack** (`max-stack-size = 1`). Overflow keys from `give` or `claim` convert to virtual keys when `keys.virtual-on-full-inventory: true` (default), or follow `crates.full-inventory` when `false`. Place `%serial%` in `key.item.name` or `key.item.lore` to show the first 8 characters of the serial (usable in `/xalicrates lookup key <serial>` and `/xalicrates revoke <serial>`).

### Key Source, Hand Location, and Shared Keys

| Crate Key | Default | Description |
|---|---|---|
| `key.required` | `true` | Require a key to open this crate. |
| `key.source` | `null` *(inherits `keys.source`)* | `PHYSICAL_FIRST`, `VIRTUAL_FIRST`, `PHYSICAL_ONLY`, or `VIRTUAL_ONLY`. |
| `key.physical-location` | `null` *(inherits `keys.physical-location`)* | Required slot: `INVENTORY`, `EITHER_HAND`, or `MAIN_HAND`. |
| `key.accepted-keys` | `[]` | Additional crate IDs whose physical or virtual keys can open this crate. |
| `key.left-click-preview` | `true` | Left-clicking a placed crate with this key opens its preview. |
| `key.commands` | empty lists | Commands run on key click: `left-click`, `right-click`, `shift-left-click`, `shift-right-click`. |

Players convert between virtual and physical keys with `/xalicrates claim [crate [amount|all]]` and `/xalicrates deposit [crate [amount|all]]` (`virtual.allow-key-deposit: true`), and send virtual keys with `/xalicrates keys send <player> <crate> [amount]`.

### Ground-Item Protection

Configure dropped-item protection for physical keys and crate items (including inside shulker boxes and bundles) globally (`keys.protection`, `crates.protection`) or per crate (`key.protection`, `crate-protection`):

| Flag | Default | Effect |
|---|---|---|
| `invulnerable` | `false` | Protects dropped items from lava, fire, explosions, cactus, lightning, and mob pickup (`/kill` still removes them). |
| `no-despawn` | `false` | Prevents dropped items from despawning. |
| `void-rescue` | `false` | Teleports items below world min-Y to the lowest safe floor (avoiding lava and Nether roof). When no floor exists (such as the End void), active serialized keys atomically convert to virtual keys for the owner/dropper, and owned crate items or untracked keys credit the virtual balance. |

> [!NOTE]
> Entity-clearing plugins (such as ClearLag) remove ground items directly without firing damage or despawn events. Exclude crate keys and crate items in those plugins.

---

## Items and Custom Plugin Prefixes

`crate-item`, `key.item`, `rewards.<id>.display-item`, and `rewards.<id>.items[]` all use `CrateItem`:

- **Materials**: Vanilla Bukkit materials (`diamond`, `ender_chest`) plus:
  - `nexo:<id>` (Nexo)
  - `itemsadder:<namespace>:<id>` or `ia:<namespace>:<id>` (ItemsAdder)
  - `hdb:<id>` or `headdatabase:<id>` (HeadDatabase)
  - `head:<playerName>` (player skull; supports `{player_name}`)
  - `texture:<base64>` (Base64 skull texture)
- **Metadata**: `amount` (`1..99`), `name`, `lore`, `glow`, `damage`, `custom-model-data`, `item-model`, `unbreakable`, `enchantments`, `flags`, `color` (`#RRGGBB` for leather armor and potions), `potion-effects` (`effect`, `duration`, `amplifier`), `base-color`, `patterns` (`pattern`, `color`), `firework`, `attributes` (`attribute`, `amount`, `operation`, `slot`), and `data` (Base64 full `ItemStack` bytes up to 64 KiB, preserving arbitrary components/shulkers/skins while still applying `amount`, `name`, and `lore`).

---

## Rewards, Weights, Caps, Luck, and Bonus Rolls

### Reward Fields

| Field | Default | Description |
|---|---|---|
| `weight` | `10.0` | Roll weight (`0.0..1000000.0`). Probability is `effectiveWeight / totalEligibleWeight * 100`. |
| `rarity` | `"default"` | Tier ID under `tiers:` for actions, sounds, particles, fireworks, and display name. |
| `guaranteed` | `false` | Always awarded alongside rolled rewards (still respects `max-wins` and `global-max-wins`). |
| `fallback-only` | `false` | Excluded from rolling; only granted via `fallback.reward` or `linked-rewards`. |
| `display-item` | `diamond` | Item shown in previews/animations and granted when `give-item.enabled: true`. |
| `give-item` | `enabled: false`, `keep-name: true`, `keep-lore: true` | Grants `display-item` directly when `enabled: true`. |
| `items` | `[]` | Extra `CrateItem` stacks awarded on win. |
| `commands` | `[]` | Console commands run on win. Supports placeholders and `%amountX-Y%` random integer ranges (e.g., `eco give {player} %amount100-500%`). |
| `player-commands` | `[]` | Commands executed as the winning player. |
| `linked-rewards` | `[]` | Other reward IDs in the same crate awarded together with this reward. |
| `shulker-contents` | `[]` | Reward IDs in the same crate packed inside `display-item` when it is a shulker box. |
| `fallback` | `null` | `permission`, `reward`, `bypass-permission` (`"xalicrates.admin"`). Grants `fallback.reward` if the player has `fallback.permission` and lacks `bypass-permission` (cycle-safe). |
| `repeat` | `chance: 0.0`, `max: 1` | Chance (`0..100`) to re-roll this reward up to `max` extra times. |
| `redeem` | `mode: AUTO`, `voucher: null`, `voucher-amount: 1` | `AUTO` (overflow only when `full-inventory: REDEEM`), `ALWAYS` (always deliver to `/redeem`), `NEVER` (never send to XaliRedeem). `voucher` grants a configured XaliRedeem voucher. |
| `max-wins` | `0` | Per-player lifetime win cap (`0` = unlimited). Reset with `/xalicrates reset wins <player> [crate] [reward]`. |
| `global-max-wins` | `0` | Server-wide win cap (`0` = unlimited). Reset with `/xalicrates reset wins all [crate] [reward]`. |
| `bonus-eligible` | `true` | Whether this reward can be rolled during `bonus-chances`. |

### Permission Luck Multipliers

**File:** `plugins/XaliCrates/config.yml`
```yaml
luck:
  - permission: "crates.luck.vip"
    multiplier: 1.5
    priority: 10
    rarities: ["rare", "epic", "mythic"]
  - permission: "crates.luck.mvp"
    multiplier: 2.0
    priority: 20
    rarities: [] # Applies to all rarities
```

For each reward's rarity, XaliCrates applies the highest-priority rule the player holds. Effective probabilities update in previews, animations, `{chance}`, and `%xcrates_reward_chance_...%`.

### Multi-Reward `bonus-chances`

Each opening rolls `opening.reward-count` (`1..54`) base rewards, adds `guaranteed` rewards, then rolls extra rewards from `opening.bonus-chances` according to `opening.bonus-mode`:

- **`INDEPENDENT`** *(default)*: Each percentage rolls separately (`[50.0, 25.0]` can grant 0, 1, or 2 extra rewards).
- **`CHAINED`**: Rolls entries in order and stops at the first miss (`[50.0, 25.0]` rolls 25% only if 50% succeeds).
- **`OVERALL`**: Rolls one random number `0..100` and awards one bonus reward per entry strictly greater than the roll.

### Bulk Opening and Win Caps

Shift-right-clicking a static crate opens up to `keys.max-shift-click-opening` keys at once (with confirmation when `keys.shift-click-confirm: true`). If every reward in a crate defines `max-wins` or `global-max-wins`, `RewardRoller.maxBatchOpens` caps the batch size so keys are never wasted once obtainable rewards are exhausted.

---

## Economy Costs, Cooldowns, and Rerolls

### Economy (`cost`)

- `cost.amount` (`0.0`): Price charged via Vault / VaultUnlocked.
- `cost.currency` (`""`): Optional VaultUnlocked currency name (empty uses the default economy).
- `cost.key-or-economy` (`false`): When `true` with `key.required: true`, players may pay with **either** a key or currency.

### Cooldowns (`cooldown`)

- `cooldown.duration` (`"0s"`): Cooldown length (e.g., `"24h"`).
- `cooldown.per-location` (`false`): Track cooldown per placed crate location instead of per crate globally.
- `cooldown.bypass-permission` (`null`): Permission bypassing this cooldown.

### Post-Roll Claim / Reroll (`reroll`)

When `reroll.enabled: true`, non-batch openings end with a Claim/Reroll GUI allowing the player to keep the reward or pay currency to roll again.

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
reroll:
  enabled: true
  max-rerolls: 3
  cost: 500.0
  currency: ""
  cost-scale: 2.0 # Attempt costs: 500, 1000, 2000
  cost-step: 0.0
  permission: "crates.mythic.reroll"
  free-permission: "crates.mythic.reroll.free"
  claim-on-close: true
```

| Key | Default | Description |
|---|---|---|
| `reroll.enabled` | `false` | Enable post-roll Claim/Reroll. |
| `reroll.max-rerolls` | `1` (`1..50`) | Max rerolls per opening. |
| `reroll.cost` | `0.0` | Base reroll cost. |
| `reroll.currency` | `""` | Optional VaultUnlocked currency ID. |
| `reroll.cost-scale` | `1.0` | Exponential multiplier per attempt. |
| `reroll.cost-step` | `0.0` | Linear cost increment per attempt. |
| `reroll.permission` | `null` | Optional permission required to reroll. |
| `reroll.free-permission` | `null` | Optional permission making rerolls free. |
| `reroll.claim-on-close` | `true` | Automatically claim the current roll on GUI close. |

Cost of attempt `n` (`0` = first reroll):

```text
cost(n) = cost * (cost-scale ^ n) + (cost-step * n)
```

---

## XaliMenu and XaliRedeem Integration

### XaliMenu

XaliCrates registers catalogs, actions, conditions, and an item source for custom XaliMenu layouts:

| Extension Kind | IDs and Parameters |
|---|---|
| **Catalogs** | `xalicrates:crates` (`multi-crate`, `enabled-only`, `owned-only`), `xalicrates:rewards` (`crate`, `include-fallback`), `xalicrates:keys` (`only-owned`), `xalicrates:history` (`limit`) |
| **Actions** | `xalicrates:open` (`crate`, `skip-animation`, `virtual`), `xalicrates:preview` (`crate`), `xalicrates:claim-key` (`crate`, `amount`), `xalicrates:deposit-key` (`crate`, `amount`), `xalicrates:toggle-lucky` |
| **Conditions** | `xalicrates:has-key` (`crate`, `amount`, `virtual-only`, `physical-only`), `xalicrates:can-open` (`crate`), `xalicrates:on-cooldown` (`crate`) |
| **Item source** | `xalicrates:crate/<id>`, `xalicrates:key/<id>`, `xalicrates:reward/<crate>/<reward>` (display-only; no live serial or PDC tags) |

**Catalog fields**:
- `xalicrates:crates`: `id`, `name`, `material`, `keys`, `physical_keys`, `total_keys`, `crates`, `cost`, `cooldown`, `can_open`, `reward_count`
- `xalicrates:rewards`: `id`, `crate`, `name`, `material`, `chance`, `base_chance`, `weight`, `rarity`, `rarity_name`, `guaranteed`, `wins`, `max_wins`, `remaining_wins`, `global_wins`, `global_max_wins`, `obtainable`
- `xalicrates:keys`: `id`, `name`, `material`, `keys`, `physical_keys`, `crates`
- `xalicrates:history`: `crate`, `rewards`, `time`, `virtual`, `material`

Per-crate `menus:` overrides:
- `menus.preview`: Custom preview menu ID.
- `menus.multi-crate`: Custom multi-crate menu ID.
- `menus.hide-unobtainable` (`false`): Hide rewards that reached `max-wins` or `global-max-wins` from preview catalogs.

### XaliRedeem

When XaliRedeem is installed and `redeem.enabled: true`:
- `full-inventory: REDEEM` routes overflow items to `/redeem` via `XaliRedeemApi.giveReward` without needing static vouchers.
- `rewards.<id>.redeem.mode: ALWAYS` always delivers that reward to `/redeem`.
- `rewards.<id>.redeem.voucher: <id>` (with optional `voucher-amount`) grants a configured XaliRedeem voucher.

---

## Placed Crates, Furniture, Hide Radius, and Holograms

### Placing Crates and Nexo / ItemsAdder Furniture

Look at any block, entity, or Nexo/ItemsAdder custom block or furniture hitbox and run `/xalicrates set <crate>` (or specify `<world> <x> <y> <z>`). Remove a placed crate with `/xalicrates unset` (or sneak-break with `xalicrates.admin`), or remove all instances with `/xalicrates unset all <crate>`.

With **Nexo** or **ItemsAdder**:
- Single- and multi-block furniture (barrier hitboxes, Nexo interaction/shulker/ghast hitboxes, ItemsAdder barrier or `ArmorStand`/`ItemFrame`/`ItemDisplay` furniture) anchors to the base entity so holograms stay centered and every hitbox triggers open/preview.
- Setting `crate-item.material` to `nexo:<id>`, `itemsadder:<namespace>:<id>`, or `ia:<namespace>:<id>` spawns custom furniture or custom blocks when physical crate items are placed or spawned as lucky chests.
- `crates.keep-block-consistent` waits for `EntitiesLoadEvent` and never replaces custom furniture, custom blocks, or custom player heads with vanilla chests.

### Hide Radius (`display.hide-radius`)

Hide nearby players standing around the same placed crate (default `0.0`, disabled):

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
display:
  hide-radius: 4.0
```

Players within `hide-radius` blocks of the same placed crate cannot see each other until stepping away. Checks run every 5 ticks on each player's region thread (Folia-safe) without altering vanish plugin states.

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
    type: NONE # NONE, TEXT_CHANGE, or MULTI_LINE_CHANGE
    interval: 20
    prefixes: ["&d", "&5", "&f"]
  reward-line: "&a+ &f%reward% &a+"
  reward-duration: 3s
  reward-offset: 0.3
```

`holograms.provider: AUTO` selects the first installed provider in order: `DECENTHOLOGRAMS` -> `CMI` -> `HOLOGRAPHICDISPLAYS` -> `PACKETEVENTS` -> `PROTOCOLLIB` -> `NATIVE` (Paper `TextDisplay`). Packet providers (`PACKETEVENTS`, `PROTOCOLLIB`) render `{player_...}` and PlaceholderAPI values per viewer within `holograms.view-range` (with a 4-block hysteresis margin).

---

## Lucky Chests

Set `obtain: LUCKY_CHEST` and configure `lucky-chest:` to spawn chests while mining:

**File:** `plugins/XaliCrates/crates/lucky.yml`
```yaml
obtain: LUCKY_CHEST
lucky-chest:
  chance: 1.5 # Percent per mined block (0.0..100.0)
  block-filter: WHITELIST # WHITELIST or BLACKLIST
  blocks:
    - stone
    - deepslate
    - diamond_ore
  worlds:
    - world
  require-permission: true # Checks xalicrates.luckychest and xalicrates.luckychest.<id>
  despawn-after: 5m # Overrides config.yml lucky-chest.despawn-after
  give-item-instead: false # Overrides config.yml lucky-chest.give-item-instead
```

Players with `xalicrates.luckychest.toggle` toggle personal spawns via `/xalicrates luckychest [on|off]`.

---

## Custom Behaviors

Attach pluggable `CrateBehavior` hooks (pity counters, milestones, custom rules) via `behaviors:`:

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
behaviors:
  - type: "myext:pity"
    settings:
      threshold: "50"
      target-rarity: "mythic"
      boost: "5.0"
```

A `CrateBehavior` (from an [extension jar](Extensions) or the [Public API](Public-API)) can gate openings (`checkOpen`), intercept clicks (`onInteract`), adjust weights per player/roll (`modifyWeight`), run pre-open logic (`onPreOpen`), replace delivery (`onRewardDeliver`), track completions (`onOpenComplete`), or react to world placement/removal (`onPlace`, `onRemove`).
