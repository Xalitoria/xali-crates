# Crates and Rewards

Every crate lives in its own YAML file under `plugins/XaliCrates/crates/<id>.yml`. The filename (lowercased, without `.yml`) is the crate ID used in commands, menus, placeholders, and the API.

## Crate Types (`obtain` and `multi-crate`)

| Type | Config | Behavior |
|---|---|---|
| **Static crate** | `obtain: STATIC` (default) | Permanently placed in a world via `/xalicrates set <crate>` or opened virtually via `/xalicrates`. |
| **Dynamic crate** | `obtain: DYNAMIC` | Given as a physical crate item (`/xalicrates give <player> <crate> 1 crate physical`). Players place it in the world or right-click air (when `crates.open-in-hand: true`) to open and consume it. |
| **Lucky chest** | `obtain: LUCKY_CHEST` | Automatically spawns while mining blocks matching `lucky-chest:` rules. |
| **Multi-crate** | `multi-crate.enabled: true` | A placed crate or menu entry that opens a XaliMenu chooser (`menus.multi-crate` or `menus.multi`) listing the child crates in `multi-crate.crates`. Multi-crates should not define `rewards`. |

### Minimal Crate Example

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
  full-inventory: REDEEM # Optional per-crate override: DENY, DROP, or REDEEM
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

---

## Keys: Physical, Virtual, and Shared

### Serialized Physical Keys (Anti-Dupe)

Every issued physical key receives a unique UUID serial stored in the `<prefix>keys` database table **before** the item is handed to the player. When a player uses, deposits, or has a physical key taken:

1. The item is removed from the player's inventory on their owning region thread.
2. XaliCrates executes a single atomic conditional update (`UPDATE ... WHERE state = 'ACTIVE'`) in the database.
3. Only if that update succeeds does the crate open or deposit proceed.

As a result:
- **Duplicated keys**: Whichever copy is spent first succeeds; every other copy with the same serial is rejected and deleted.
- **Forged or creative-edited keys**: Items whose serial was never issued or belongs to another crate are removed.
- **Multi-server race conditions**: Two copies spent simultaneously across servers sharing a MariaDB/MySQL database count only once.
- **Rollbacks**: Restoring an already-spent key from a backup yields nothing.

Rejected keys are logged with who originally received the serial and who previously spent it, alert online staff with `xalicrates.alerts` (`keys.alert-staff: true`), and run `keys.on-invalid-commands` (`{player}`, `{uuid}`, `{crate}`, `{serial}`, `{type}` where `{type}` is `copied`, `forged`, or `revoked`).

Because every physical key has a unique serial, **physical keys never stack** (`max-stack-size = 1`). Overflow keys from `give` or `claim` convert to virtual keys when `keys.virtual-on-full-inventory: true` (default), or follow `crates.full-inventory` when `false`. Include `%serial%` in `key.item.name` or `key.item.lore` to display the first 8 characters of the serial (which works directly with `/xalicrates lookup key <serial>` and `/xalicrates revoke <serial>`).

### Key Source, Hand Location, and Shared Keys

| Crate Key | Default | Description |
|---|---|---|
| `key.required` | `true` | Whether opening requires a key. |
| `key.source` | `null` (inherits `keys.source`) | `PHYSICAL_FIRST`, `VIRTUAL_FIRST`, `PHYSICAL_ONLY`, or `VIRTUAL_ONLY`. |
| `key.physical-location` | `null` (inherits `keys.physical-location`) | Where a physical key must be: `INVENTORY`, `EITHER_HAND`, or `MAIN_HAND`. |
| `key.accepted-keys` | `[]` | Additional crate IDs whose physical or virtual keys can open this crate (for universal or tiered shared keys). |
| `key.left-click-preview` | `true` | Left-clicking a placed crate with this key opens the preview menu. |
| `key.commands` | empty lists | Commands run when clicking a key item: `left-click`, `right-click`, `shift-left-click`, `shift-right-click`. |

Players can convert freely between virtual and physical keys with `/xalicrates claim [crate [amount|all]]` and `/xalicrates deposit [crate [amount|all]]` (when `virtual.allow-key-deposit: true`), or transfer virtual keys with `/xalicrates keys send <player> <crate> [amount]`.

### Ground-Item Protection

Protect dropped physical keys and physical crate items (including items carried inside shulker boxes and bundles) globally in `config.yml` (`keys.protection`, `crates.protection`) or per crate (`key.protection`, `crate-protection`):

| Flag | Default | Effect |
|---|---|---|
| `invulnerable` | `false` | Protects dropped items from lava, fire, explosions, cactus, lightning, and mob pickup (`/kill` still removes them). |
| `no-despawn` | `false` | Gives dropped items unlimited lifetime and cancels despawn events. |
| `void-rescue` | `false` | Teleports items falling below world min-Y to the lowest safe floor in that column (avoiding lava and the Nether roof). If no floor exists (such as the End void), active serialized keys atomically convert to virtual keys for the dropper/owner, and owned crate items or untracked keys credit the player's virtual balance. |

> [!NOTE]
> Third-party entity-clearing plugins (such as ClearLag) remove ground items directly without firing damage or despawn events. Exclude crate keys and crate items in those plugins if installed.

---

## Items and Custom Plugin Prefixes

Every item field (`crate-item`, `key.item`, `rewards.<id>.display-item`, `rewards.<id>.items[]`) uses `CrateItem`:

- **Materials**: Vanilla Bukkit materials (`diamond`, `ender_chest`), plus optional plugin and head prefixes:
  - `nexo:<id>` (Nexo)
  - `itemsadder:<namespace>:<id>` or `ia:<namespace>:<id>` (ItemsAdder)
  - `hdb:<id>` or `headdatabase:<id>` (HeadDatabase)
  - `head:<playerName>` (player skull; supports `{player_name}`)
  - `texture:<base64>` (custom Base64 skull texture)
- **Rich metadata**: `amount` (`1..99`), `name`, `lore`, `glow`, `damage`, `custom-model-data`, `item-model`, `unbreakable`, `enchantments`, `flags`, `color` (`#RRGGBB` for leather armor and potions), `potion-effects` (`effect`, `duration`, `amplifier`), `base-color`, `patterns` (`pattern`, `color`), `firework`, `attributes` (`attribute`, `amount`, `operation`, `slot`), and `data` (Base64-encoded full `ItemStack` bytes up to 64 KiB, preserving arbitrary components/shulkers/skins while still applying `amount`, `name`, and `lore` on top).

---

## Rewards, Weights, Caps, Luck, and Bonus Rolls

### Reward Fields

| Field | Default | Description |
|---|---|---|
| `weight` | `10.0` | Relative roll weight (`0.0..1000000.0`). Probability is `effectiveWeight / totalEligibleWeight * 100`. |
| `rarity` | `"default"` | Key matching a tier under `tiers:` for custom actions, sounds, particles, fireworks, and display name. |
| `guaranteed` | `false` | Always awarded alongside rolled rewards (still respects `max-wins` and `global-max-wins`). |
| `fallback-only` | `false` | Excluded from random rolling; only reachable as a `fallback.reward` or `linked-rewards` target. |
| `display-item` | `diamond` | Item shown in previews, animations, and (if `give-item.enabled: true`) granted to the player. |
| `give-item` | `enabled: false`, `keep-name: true`, `keep-lore: true` | When `enabled: true`, grants `display-item` directly to the player. |
| `items` | `[]` | Additional `CrateItem` stacks granted when this reward is won. |
| `commands` | `[]` | Console commands executed on win. Supports placeholders and `%amountX-Y%` random integer ranges (e.g. `eco give {player} %amount100-500%`). |
| `player-commands` | `[]` | Commands executed as the winning player. |
| `linked-rewards` | `[]` | Other reward IDs in the same crate automatically awarded together with this reward. |
| `shulker-contents` | `[]` | Reward IDs in the same crate whose items are packed inside `display-item` when it is a shulker box. |
| `fallback` | `null` | `permission`, `reward`, `bypass-permission` (`"xalicrates.admin"`). If the player has `fallback.permission` (and lacks `bypass-permission`), grants `fallback.reward` instead (with cycle protection). |
| `repeat` | `chance: 0.0`, `max: 1` | Chance (`0..100`) to re-roll this reward up to `max` extra times. |
| `redeem` | `mode: AUTO`, `voucher: null`, `voucher-amount: 1` | `AUTO` (overflow only when `full-inventory: REDEEM`), `ALWAYS` (always deliver to XaliRedeem), `NEVER` (never send to XaliRedeem). Setting `voucher` grants a configured XaliRedeem voucher. |
| `max-wins` | `0` | Per-player lifetime win cap (`0` = unlimited). Reset with `/xalicrates reset wins <player> [crate] [reward]`. |
| `global-max-wins` | `0` | Server-wide win cap across all players (`0` = unlimited). Reset with `/xalicrates reset wins all [crate] [reward]`. |
| `bonus-eligible` | `true` | Whether this reward can be drawn during extra `bonus-chances` rolls. |

### Permission Luck Multipliers

Configure global luck rules under `luck:` in `config.yml`:

```yaml
luck:
  - permission: "crates.luck.vip"
    multiplier: 1.5
    priority: 10
    rarities: ["rare", "epic", "mythic"]
  - permission: "crates.luck.mvp"
    multiplier: 2.0
    priority: 20
    rarities: [] # Empty applies to every rarity tier
```

For each reward's rarity, XaliCrates applies the **highest-priority** rule the player has permission for. Effective odds update automatically in previews, animations, and `{chance}` / `%xcrates_reward_chance_...%` placeholders.

### Multi-Reward `bonus-chances`

A crate always rolls `opening.reward-count` (`1..54`) base rewards, plus any `guaranteed` rewards, plus extra bonus rolls determined by `opening.bonus-chances` and `opening.bonus-mode`:

- **`INDEPENDENT`** (default): Each percentage in `bonus-chances` rolls independently (`[50.0, 25.0]` can win 0, 1, or 2 extra rewards).
- **`CHAINED`**: Rolls entries in order and stops at the first failure (`[50.0, 25.0]` only rolls 25% if 50% succeeded).
- **`OVERALL`**: Generates one random number `0..100` and grants one bonus reward for every entry strictly greater than that roll.

### Bulk Opening and Win Caps

Shift-right-clicking a static crate opens up to `keys.max-shift-click-opening` keys at once (with optional confirmation when `keys.shift-click-confirm: true`). If every reward in a crate has `max-wins` or `global-max-wins`, `RewardRoller.maxBatchOpens` automatically caps the batch size so excess keys are never wasted once all obtainable rewards are exhausted.

---

## Economy Costs, Cooldowns, and Rerolls

### Economy (`cost`)

- `cost.amount` (`0.0`): Price charged via Vault / VaultUnlocked.
- `cost.currency` (`""`): Optional VaultUnlocked currency name (empty uses the default economy).
- `cost.key-or-economy` (`false`): When `true` and `key.required: true`, players can open the crate with **either** a key or the economy cost instead of requiring both.

### Cooldowns (`cooldown`)

- `cooldown.duration` (`"0s"`): Cooldown duration (e.g. `"24h"`).
- `cooldown.per-location` (`false`): Track cooldown separately per placed crate location instead of per crate globally.
- `cooldown.bypass-permission` (`null`): Permission node that bypasses this crate's cooldown.

### Post-Roll Claim / Reroll (`reroll`)

When `reroll.enabled: true`, finishing a non-batch opening presents a Claim/Reroll GUI where the player can keep their rolled reward(s) or spend economy currency to reroll:

| Key | Default | Description |
|---|---|---|
| `reroll.enabled` | `false` | Enables post-roll Claim/Reroll. |
| `reroll.max-rerolls` | `1` (`1..50`) | Maximum rerolls per crate opening. |
| `reroll.cost` | `0.0` | Base reroll cost. |
| `reroll.currency` | `""` | Optional VaultUnlocked currency ID. |
| `reroll.cost-scale` | `1.0` | Exponential multiplier per attempt. |
| `reroll.cost-step` | `0.0` | Linear cost increment per attempt. |
| `reroll.permission` | `null` | Optional permission required to reroll. |
| `reroll.free-permission` | `null` | Optional permission that makes rerolls free. |
| `reroll.claim-on-close` | `true` | Automatically claims the current roll if the player closes the GUI. |

The cost of reroll attempt `n` (0-indexed: first reroll is `0`) is:

```text
cost(n) = cost * (cost-scale ^ n) + (cost-step * n)
```

---

## Preview Menus, XaliMenu, and XaliRedeem

### XaliMenu Integration

All player-facing menus are powered by XaliMenu using four registered catalogs, five actions, three conditions, and one item source:

- **Catalogs**:
  - `xalicrates:crates` (`multi-crate`, `enabled-only`, `owned-only`) — exposes `id`, `name`, `material`, `keys`, `physical_keys`, `total_keys`, `crates`, `cost`, `cooldown`, `can_open`, `reward_count`.
  - `xalicrates:rewards` (`crate`, `include-fallback`) — exposes `id`, `crate`, `name`, `material`, `chance`, `base_chance`, `weight`, `rarity`, `rarity_name`, `guaranteed`, `wins`, `max_wins`, `remaining_wins`, `global_wins`, `global_max_wins`, `obtainable`.
  - `xalicrates:keys` (`only-owned`) — exposes `id`, `name`, `material`, `keys`, `physical_keys`, `crates`.
  - `xalicrates:history` (`limit`) — exposes `crate`, `rewards`, `time`, `virtual`, `material`.
- **Actions**: `xalicrates:open` (`crate`, `skip-animation`, `virtual`), `xalicrates:preview` (`crate`), `xalicrates:claim-key` (`crate`, `amount`), `xalicrates:deposit-key` (`crate`, `amount`), `xalicrates:toggle-lucky`.
- **Conditions**: `xalicrates:has-key` (`crate`, `amount`, `virtual-only`, `physical-only`), `xalicrates:can-open` (`crate`), `xalicrates:on-cooldown` (`crate`).
- **ItemSource**: `xalicrates:crate/<id>`, `xalicrates:key/<id>`, `xalicrates:reward/<crate>/<reward>` (display-only; key/crate items carry no live serial or PDC tags).

Per-crate menu overrides live under `menus:`:
- `menus.preview`: Custom XaliMenu ID for this crate's reward preview.
- `menus.multi-crate`: Custom XaliMenu ID for this multi-crate.
- `menus.hide-unobtainable` (`false`): Hides rewards whose `max-wins` or `global-max-wins` cap has been reached from the preview catalog.

### XaliRedeem Overflow and Vouchers

When XaliRedeem is installed and `redeem.enabled: true`:
- Setting `full-inventory: REDEEM` (globally or per crate) routes any items that do not fit into the player's inventory into XaliRedeem as dynamic pending rewards via `XaliRedeemApi.giveReward` — no static voucher configs are needed.
- Setting `rewards.<id>.redeem.mode: ALWAYS` always delivers that reward into `/redeem`.
- Setting `rewards.<id>.redeem.voucher: <id>` (with optional `voucher-amount`) grants a configured XaliRedeem voucher.

---

## Placed Crates, Custom Furniture, Hide Radius, and Holograms

### Placing Crates and Nexo / ItemsAdder Furniture

Look at any block, entity, or Nexo/ItemsAdder custom block or furniture hitbox and run `/xalicrates set <crate>` (or pass explicit coordinates `<world> <x> <y> <z>`). Remove a placed crate with `/xalicrates unset` (or sneak-break it with `xalicrates.admin`), or remove all instances with `/xalicrates unset all <crate>`.

When **Nexo** or **ItemsAdder** is installed:
- Single-block and multi-block custom furniture (multi-barrier hitboxes, Nexo interaction/shulker/ghast hitboxes, ItemsAdder solid barrier or `ArmorStand`/`ItemFrame`/`ItemDisplay` furniture) are automatically anchored to their base entity so holograms stay centered and every hitbox triggers right-click open and left-click preview.
- Setting `crate-item.material` to `nexo:<id>`, `itemsadder:<namespace>:<id>`, or `ia:<namespace>:<id>` lets physical crate items spawn custom furniture or custom blocks directly when placed or spawned as lucky chests.
- `crates.keep-block-consistent` waits for chunk entities to load (`EntitiesLoadEvent`) and never overwrites custom furniture, custom blocks, or custom player heads with vanilla chests.

### Hiding Crowds Near a Crate (`display.hide-radius`)

Set `display.hide-radius` (default `0.0`, disabled) to prevent players crowding a placed crate from blocking each other's view:

```yaml
display:
  hide-radius: 4.0
```

Players standing within `hide-radius` blocks of the same placed crate in the same world cannot see each other until one steps away. Checks run every 5 ticks on each player's region thread (Folia-safe), and vanish plugins' own visibility rules are never altered.

### Holograms

Configure per-crate holograms under `hologram:`:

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

Global hologram provider selection (`holograms.provider: AUTO`) checks providers in order: `DECENTHOLOGRAMS` -> `CMI` -> `HOLOGRAPHICDISPLAYS` -> `PACKETEVENTS` -> `PROTOCOLLIB` -> `NATIVE` (Paper `TextDisplay`). Packet-based providers (`PACKETEVENTS`, `PROTOCOLLIB`) render per-viewer placeholders (`{player_...}` and PlaceholderAPI) individually for each player within `holograms.view-range` (with a 4-block hysteresis margin so edges do not flicker).

---

## Lucky Chests

Any crate with `obtain: LUCKY_CHEST` and a `lucky-chest:` block can spawn while players mine:

```yaml
obtain: LUCKY_CHEST
lucky-chest:
  chance: 1.5 # Percentage per mined block (0.0..100.0)
  block-filter: WHITELIST # WHITELIST or BLACKLIST
  blocks:
    - stone
    - deepslate
    - diamond_ore
  worlds:
    - world
  require-permission: true # Checks xalicrates.luckychest (and xalicrates.luckychest.<id>)
  despawn-after: 5m # Optional override of config.yml lucky-chest.despawn-after
  give-item-instead: false # Optional override of config.yml lucky-chest.give-item-instead
```

Players with `xalicrates.luckychest.toggle` can toggle personal spawns via `/xalicrates luckychest [on|off]`.

---

## Custom Behaviors (Pity, Milestones, and Custom Rules)

XaliCrates does not hardcode a single pity or milestone formula — instead, crates attach pluggable `CrateBehavior` hooks via `behaviors:` in `crates/<id>.yml`:

```yaml
behaviors:
  - type: "myext:pity"
    settings:
      threshold: "50"
      target-rarity: "mythic"
      boost: "5.0"
```

A `CrateBehavior` (provided by a standalone [extension jar](Extensions) or another plugin via the [Public API](Public-API)) can:
- Gate opening eligibility (`checkOpen`)
- Intercept placed-crate clicks (`onInteract`)
- Adjust individual reward weights dynamically per player/roll for pity or streaks (`modifyWeight`)
- Run pre-open logic (`onPreOpen`), replace reward delivery (`onRewardDeliver`), track milestones after opening (`onOpenComplete`), or react to world placement/removal (`onPlace`, `onRemove`).
