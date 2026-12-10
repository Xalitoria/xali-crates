# Placeholders

XaliCrates provides four placeholder layers:

1. **PlaceholderAPI (`%xcrates_...%`)** — scoreboards, TAB, holograms, chat, and XaliMenu menus.
2. **Built-in player placeholders (`{player_...}`)** — work without PlaceholderAPI.
3. **Crate, reward, action, title, and key placeholders** — inside `crates/<id>.yml` and `animations/<id>.yml`.
4. **Language file placeholders (`SafeFiller`)** — inside `plugins/XaliCrates/language/<lang>.yml`.

---

## PlaceholderAPI (`%xcrates_...%`)

Requires **PlaceholderAPI**. Registers under `xcrates` (`persist = true`) and publishes static and loaded-crate placeholders via `getPlaceholders()` for `/papi parse` tab-completion and `/papi info xcrates`.

> [!NOTE]
> `PlaceholderGuard` enforces cycle detection and recursion depth limits (`MAX_REQUEST_DEPTH = 4`, `MAX_PARSE_DEPTH = 2`), preventing `StackOverflowError` if a crate or reward display name references its own placeholder.

### Global and Player

| Placeholder | Value |
|---|---|
| `%xcrates_placed%` *(alias: `%xcrates_placedcrates%`)* | Total placed crates across all worlds. |
| `%xcrates_virtual_keys_total%` *(alias: `%xcrates_total_virtual_keys%`)* | Sum of all virtual keys held by the player. |
| `%xcrates_lucky_enabled%` | Personal lucky-chest toggle (`true` / `false`). |
| `%xcrates_last_crate_opened%` | Display name of the player's last opened crate (`None` if none). |
| `%xcrates_last_crate_opened_rewards%` | Reward summary from the player's last opening (`None` if none). |

### Per-Crate

Replace `<crate>` with the crate ID (e.g., `mythic`).

| Placeholder | Value |
|---|---|
| `%xcrates_keys_<crate>%` *(alias: `%xcrates_virtual_keys_<crate>%`)* | Virtual key balance for `<crate>`. |
| `%xcrates_physical_keys_<crate>%` | Valid physical keys for `<crate>` in inventory. |
| `%xcrates_total_keys_<crate>%` | Combined virtual + physical keys for `<crate>`. |
| `%xcrates_crates_<crate>%` *(alias: `%xcrates_virtual_crates_<crate>%`)* | Virtual crate balance for `<crate>`. |
| `%xcrates_cooldown_<crate>%` | Remaining cooldown for `<crate>`, or `-` when ready. |
| `%xcrates_crate_name_<crate>%` | Formatted display name of `<crate>`. |
| `%xcrates_last_player_<crate>%` | Last player who opened `<crate>` (`Nobody` if none). |
| `%xcrates_last_reward_<crate>%` | Reward ID last won from `<crate>` (`Nothing` if none). |
| `%xcrates_last_reward_name_<crate>%` | Formatted display name of the reward last won (`Nothing` if none). |

### Per-Reward

Replace `<crate>` with the crate ID and `<reward>` with the reward ID. Player-dependent fields reflect active luck multipliers and win caps.

| Placeholder | Value |
|---|---|
| `%xcrates_reward_name_<crate>_<reward>%` | Formatted reward display name. |
| `%xcrates_reward_chance_<crate>_<reward>%` | Player-adjusted win percentage (includes luck and win caps). |
| `%xcrates_reward_base_chance_<crate>_<reward>%` | Unmodified base win percentage. |
| `%xcrates_reward_weight_<crate>_<reward>%` | Configured base weight. |
| `%xcrates_reward_rarity_<crate>_<reward>%` | Rarity tier ID (e.g., `mythic`). |
| `%xcrates_reward_rarity_name_<crate>_<reward>%` | Formatted tier display name (`tiers.<rarity>.display-name`). |
| `%xcrates_reward_amount_<crate>_<reward>%` | Stack amount of `display-item`. |
| `%xcrates_reward_guaranteed_<crate>_<reward>%` | Whether `guaranteed` is set (`true` / `false`). |
| `%xcrates_reward_fallback_only_<crate>_<reward>%` | Whether `fallback-only` is set (`true` / `false`). |
| `%xcrates_reward_bonus_eligible_<crate>_<reward>%` | Whether `bonus-eligible` is set (`true` / `false`). |
| `%xcrates_reward_wins_<crate>_<reward>%` | Player's recorded win count. |
| `%xcrates_reward_max_wins_<crate>_<reward>%` | Configured `max-wins` (`0` = unlimited). |
| `%xcrates_reward_remaining_wins_<crate>_<reward>%` | Remaining wins before hitting `max-wins` / `global-max-wins`. |
| `%xcrates_reward_global_wins_<crate>_<reward>%` | Server-wide recorded win count. |
| `%xcrates_reward_global_max_wins_<crate>_<reward>%` | Configured `global-max-wins` (`0` = unlimited). |
| `%xcrates_reward_obtainable_<crate>_<reward>%` | Whether the player can still win this reward (`true` / `false`). |

### Period Leaderboards

Supported `<period>` values: `day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, `all`. `<n>` is a 1-based rank (`1`, `2`, `3`, ...).

| Placeholder | Value |
|---|---|
| `%xcrates_opens_<period>%` | Player's total opens across all crates during `<period>`. |
| `%xcrates_opens_<crate>_<period>%` | Player's opens of `<crate>` during `<period>`. |
| `%xcrates_top_<period>_<n>_player%` *(alias: `_name`)* | Name of rank `<n>` opener across all crates (`-` if empty). |
| `%xcrates_top_<period>_<n>_opens%` *(alias: `_count`)* | Open count of rank `<n>` across all crates (`0` if empty). |
| `%xcrates_top_<crate>_<period>_<n>_player%` *(alias: `_name`)* | Name of rank `<n>` for `<crate>` (`-` if empty). |
| `%xcrates_top_<crate>_<period>_<n>_opens%` *(alias: `_count`)* | Open count of rank `<n>` for `<crate>` (`0` if empty). |

---

## Usage Examples

### Scoreboard / TAB Sidebar

```yaml
lines:
  - "&d&lCRATES"
  - "&7Total Keys: &f%xcrates_virtual_keys_total%"
  - "&7Mythic Keys: &d%xcrates_total_keys_mythic%"
  - "&7Weekly Opens: &f%xcrates_opens_week%"
  - "&7Daily Cooldown: &f%xcrates_cooldown_daily%"
```

Rendered output:
```text
CRATES
Total Keys: 7
Mythic Keys: 2
Weekly Opens: 14
Daily Cooldown: 3h 12m
```

### Placed Crate Hologram

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
hologram:
  enabled: true
  lines:
    - "%xcrates_crate_name_mythic%"
    - "&7Your Keys: &d%xcrates_total_keys_mythic%"
    - "&7Last Win: &f%xcrates_last_player_mythic% &8- %xcrates_last_reward_name_mythic%"
```

Rendered output:
```text
Mythic Crate
Your Keys: 2
Last Win: Alex - Mythic Blade
```

> [!TIP]
> Per-viewer placeholders on holograms require `holograms.provider: PACKETEVENTS` or `PROTOCOLLIB` in `config.yml`. See [Holograms](Crates-and-Rewards#holograms).

### XaliMenu Custom Item Lore

```hocon
lore = [
  "&7Your Keys: &f%xcrates_total_keys_mythic%"
  "&7Mythic Blade Chance: &d%xcrates_reward_chance_mythic_mythic_sword%% &8(Base: %xcrates_reward_base_chance_mythic_mythic_sword%%)"
  "&7Remaining Wins: &f%xcrates_reward_remaining_wins_mythic_mythic_sword%"
]
```

Rendered output (with a 2x VIP luck multiplier):
```text
Your Keys: 2
Mythic Blade Chance: 16.67% (Base: 9.09%)
Remaining Wins: 1
```

### Chat or Leaderboard Hologram

```yaml
lines:
  - "&d&lTop Weekly Openers"
  - "&e#1 &f%xcrates_top_week_1_player% &7- &d%xcrates_top_week_1_opens%"
  - "&7#2 &f%xcrates_top_week_2_player% &7- &d%xcrates_top_week_2_opens%"
  - "&6#3 &f%xcrates_top_week_3_player% &7- &d%xcrates_top_week_3_opens%"
```

Rendered output:
```text
Top Weekly Openers
#1 Alex - 42
#2 Sam - 31
#3 Jordan - 19
```

---

## Built-In Player Placeholders (`{player_...}`)

Provided by `com.xalitoria.util` without PlaceholderAPI. Supported in open/tier actions, reward commands, key click commands, invalid-key commands, animation/inventory titles, item materials/names/lore (e.g., `material: "head:{player_name}"`), reward holograms, XaliMenu catalogs, and per-viewer packet holograms (`PACKETEVENTS`, `PROTOCOLLIB`).

Common tokens: `{player_name}`, `{player_uuid}`, `{player_level}`, `{player_health_rounded}`, `{player_world}`, `{player_ping}`, `{player_colored_ping}`, `{player_has_permission_<node>}`.

---

## Reward, Action, Title, and Key Placeholders

### Reward Configs (`display-item`, `items`, `commands`, `player-commands`)

Expanded from `RewardPlaceholderValues` via `LocalizedPlaceholders` (supports modifiers such as `{rarity|upper}` and `{wins|plural:win,wins}`):

- `{chance}` *(legacy: `%chance%`)* — player-adjusted probability percentage (with luck and win caps)
- `{base_chance}` *(legacy: `%base_chance%`)* — unmodified base percentage
- `{weight}` *(legacy: `%weight%`, `%writtenchance%`)* — reward weight
- `{rarity}` *(legacy: `%rarity%`)* — tier display name; `{rarity_id}` — tier ID
- `{reward}` *(legacy: `%rewardname%`)* — reward display name; `{reward_id}` — reward ID
- `{displayname}` *(legacy: `%displayname%`)* — reward display name (excluded inside its own `display-item.name`)
- `{crate}` *(legacy: `%crate%`)* — crate ID; `{cratename}` *(legacy: `%cratename%`)* — crate display name
- `{amount}`, `{guaranteed}`, `{fallback_only}`, `{bonus_eligible}`, `{wins}`, `{max_wins}`, `{remaining_wins}`, `{global_wins}`, `{global_max_wins}`, `{obtainable}`
- **Random integer ranges** (in `commands` and `player-commands`): `%amountX-Y%` expands to a random integer between `X` and `Y` inclusive (e.g., `give {player} diamond %amount2-5%`).

### Open / Tier Actions (`effects.actions`, `tiers.<rarity>.actions`)

Supports `{player}` / `%player%`, `{name}` / `%name%`, `%displayname%`, `{crate}` / `%crate%`, `{cratename}` / `%cratename%`, `{key}` / `%key%` / `%keyname%`, `{reward}` / `%reward%`, `{rewards}` / `%rewards%`, `{reward_id}`, `{rarity}` / `%rarity%` / `%tier%`, `{rarity_id}`, `{chance}` / `%chance%`, `{base_chance}` / `%base_chance%`, plus all reward tokens bare or `reward_`-prefixed (`{reward_chance}`, `{reward_wins}`, `{reward_remaining_wins}`).

### Animation Inventory Titles

Supports `%crate%`, `%cratename%`, `%crate_id%`, `%player%`, `%name%`, `%stage%`, `%stages%`, `{player_...}`, PlaceholderAPI, and Nexo/ItemsAdder glyphs.

### Physical Keys and Invalid-Key Commands

- Key `name` / `lore`: `%serial%` outputs the first 8 characters of the key's UUID serial (or `--------` for display-only items).
- `keys.on-invalid-commands`: `{player}`, `{uuid}`, `{crate}`, `{serial}`, `{type}` (`copied`, `forged`, or `revoked`).

---

## Language File Placeholders (SafeFiller)

Messages in `plugins/XaliCrates/language/<lang>.yml` use named `SafeFiller` tokens. The `@YamlComment` above each key lists its exact placeholder names.

Formatters inside `{name|formatter}`:
- `{amount|number}` — locale-formatted integer.
- `{time|duration}` — duration formatted via the `words` section (`day`/`days`, `hour`/`hours`, `minute`/`minutes`, `second`/`seconds`, `separator`).
- `{amount|plural:key,keys}` — singular or plural word based on the numeric value.

> [!NOTE]
> `SafeFiller` automatically passes player-supplied text through `verbatim()`, blocking chat/MiniMessage injection while keeping formatting on admin-configured crate, key, and reward names.
