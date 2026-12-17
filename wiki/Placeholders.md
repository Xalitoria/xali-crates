# Placeholders

XaliCrates supports placeholders in scoreboards, holograms, menus, crate configs, animations, and language files.

Each of the four layers works in a different spot:

1. **PlaceholderAPI (`%xcrates_...%`)** — for scoreboards, TAB, holograms, chat, and XaliMenu menus.
2. **Built-in player placeholders (`{player_...}`)** — work even without PlaceholderAPI installed.
3. **Crate, reward, action, title, and key placeholders** — used inside `crates/<id>.yml` and `animations/<id>.yml`.
4. **Language file placeholders** — used inside `plugins/XaliCrates/language/<lang>.yml`.

## PlaceholderAPI (`%xcrates_...%`)

Requires **PlaceholderAPI**. XaliCrates registers under `xcrates` and shows up in `/papi parse` tab-completion and `/papi info xcrates`.

> [!NOTE]
> XaliCrates stops infinite loops automatically if a crate or reward name accidentally references its own placeholder.

### Global and Player

| Placeholder | Value |
|---|---|
| `%xcrates_placed%` *(alias: `%xcrates_placedcrates%`)* | Total placed crates across all worlds. |
| `%xcrates_virtual_keys_total%` *(alias: `%xcrates_total_virtual_keys%`)* | Total virtual keys owned by the player across all crates. |
| `%xcrates_lucky_enabled%` | Player's mining lucky-chest toggle (`true` or `false`). |
| `%xcrates_last_crate_opened%` | Raw crate ID of the player's last opened crate (`None` if none). |
| `%xcrates_last_crate_opened_rewards%` | Comma-separated raw **reward IDs** from the player's last opening, not display names (`None` if none). |

### Per-Crate

Replace `<crate>` with the crate ID (for example, `mythic`).

| Placeholder | Value |
|---|---|
| `%xcrates_keys_<crate>%` *(alias: `%xcrates_virtual_keys_<crate>%`)* | Virtual key balance for `<crate>`. |
| `%xcrates_physical_keys_<crate>%` | Matching physical key items for `<crate>` in the player's inventory (serial IDs are checked against the database when the key is actually used). |
| `%xcrates_total_keys_<crate>%` | Combined virtual keys and matching physical key items for `<crate>`. |
| `%xcrates_crates_<crate>%` *(alias: `%xcrates_virtual_crates_<crate>%`)* | Virtual crate balance for `<crate>`. |
| `%xcrates_cooldown_<crate>%` | Remaining cooldown for `<crate>`, or `-` when ready. |
| `%xcrates_crate_name_<crate>%` | Formatted display name of `<crate>`. |
| `%xcrates_last_player_<crate>%` | Last player who opened `<crate>` (`Nobody` if none). |
| `%xcrates_last_reward_<crate>%` | Reward ID last won from `<crate>` (`Nothing` if none). |
| `%xcrates_last_reward_name_<crate>%` | Formatted display name of the reward last won (`Nothing` if none). |

### Per-Reward

Replace `<crate>` with the crate ID and `<reward>` with the reward ID. Player-specific values include active luck boosts and win limits.

| Placeholder | Value |
|---|---|
| `%xcrates_reward_name_<crate>_<reward>%` | Formatted reward display name. |
| `%xcrates_reward_chance_<crate>_<reward>%` | Player's current win percentage (includes luck boosts and win caps). |
| `%xcrates_reward_base_chance_<crate>_<reward>%` | Base win percentage before luck boosts. |
| `%xcrates_reward_weight_<crate>_<reward>%` | Configured base weight. |
| `%xcrates_reward_rarity_<crate>_<reward>%` | Rarity tier ID (for example, `mythic`). |
| `%xcrates_reward_rarity_name_<crate>_<reward>%` | Formatted tier display name (`tiers.<rarity>.display-name`). |
| `%xcrates_reward_amount_<crate>_<reward>%` | Stack size of `display-item`. |
| `%xcrates_reward_guaranteed_<crate>_<reward>%` | Whether `guaranteed` is enabled (`true` or `false`). |
| `%xcrates_reward_fallback_only_<crate>_<reward>%` | Whether `fallback-only` is enabled (`true` or `false`). |
| `%xcrates_reward_bonus_eligible_<crate>_<reward>%` | Whether `bonus-eligible` is enabled (`true` or `false`). |
| `%xcrates_reward_wins_<crate>_<reward>%` | How many times the player has won this reward. |
| `%xcrates_reward_max_wins_<crate>_<reward>%` | Configured `max-wins` (`0` = unlimited). |
| `%xcrates_reward_remaining_wins_<crate>_<reward>%` | Remaining wins before hitting `max-wins` or `global-max-wins` (`unlimited` when both caps are `0`). |
| `%xcrates_reward_global_wins_<crate>_<reward>%` | Server-wide win count for this reward. |
| `%xcrates_reward_global_max_wins_<crate>_<reward>%` | Configured `global-max-wins` (`0` = unlimited). |
| `%xcrates_reward_obtainable_<crate>_<reward>%` | Whether the player can still win this reward (`true` or `false`). |

### Period Leaderboards

Supported `<period>` values: `day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, and `all`. `<n>` is a 1-based rank (`1`, `2`, `3`, ..., up to `history.top-size`, which supports `1–200`).

> [!NOTE]
> Leaderboards count saved history rows. With the default `history.max-per-player: 500`, players who open more than 500 crates lose older rows from `all`-time totals. Set `history.max-per-player: 0` in `config.yml` to keep full lifetime records.

| Placeholder | Value |
|---|---|
| `%xcrates_opens_<period>%` | Player's total opens across all crates during `<period>`. |
| `%xcrates_opens_<crate>_<period>%` | Player's opens of `<crate>` during `<period>`. |
| `%xcrates_top_<period>_<n>_player%` *(alias: `_name`)* | Name of rank `<n>` opener across all crates (`-` if empty). |
| `%xcrates_top_<period>_<n>_opens%` *(alias: `_count`)* | Open count of rank `<n>` across all crates (`0` if empty). |
| `%xcrates_top_<crate>_<period>_<n>_player%` *(alias: `_name`)* | Name of rank `<n>` opener for `<crate>` (`-` if empty). |
| `%xcrates_top_<crate>_<period>_<n>_opens%` *(alias: `_count`)* | Open count of rank `<n>` for `<crate>` (`0` if empty). |

## Usage Examples

### Scoreboard / TAB Sidebar

**File:** `plugins/TAB/config.yml` *(scoreboard snippet)*
```yaml
lines:
  - "&d&lCRATES"
  - "&7Total Virtual Keys: &f%xcrates_virtual_keys_total%"
  - "&7Mythic Keys: &d%xcrates_total_keys_mythic%"
  - "&7Weekly Opens: &f%xcrates_opens_week%"
  - "&7Daily Cooldown: &f%xcrates_cooldown_daily%"
```

**What you see in-game:**

```text
CRATES
Total Virtual Keys: 7
Mythic Keys: 2
Weekly Opens: 14
Daily Cooldown: 3 hours 12 minutes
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

**What you see in-game:**

```text
Mythic Crate
Your Keys: 2
Last Win: Alex - Mythic Blade
```

> [!TIP]
> Per-viewer placeholders on holograms require `holograms.provider: PACKETEVENTS` or `PROTOCOLLIB` in `config.yml`. See [Holograms](Crates-and-Rewards#holograms).

### XaliMenu Custom Item Lore

**File:** `plugins/XaliMenu/menus/crates.conf` *(item snippet)*
```hocon
lore = [
  "&7Your Keys: &f%xcrates_total_keys_mythic%"
  "&7Mythic Blade Chance: &d%xcrates_reward_chance_mythic_mythic_sword%% &8(Base: %xcrates_reward_base_chance_mythic_mythic_sword%%)"
  "&7Remaining Wins: &f%xcrates_reward_remaining_wins_mythic_mythic_sword%"
]
```

**What you see in-game (with a 2x MVP luck boost on `rare`, `epic`, and `mythic` rewards — VIP's 1.5x boost would show `13.04%`):**

```text
Your Keys: 2
Mythic Blade Chance: 16.67% (Base: 9.09%)
Remaining Wins: 1
```

### Leaderboard Hologram

**File:** `plugins/DecentHolograms/holograms/crates-top.yml` *(example)*
```yaml
lines:
  - "&d&lTop Weekly Openers"
  - "&e#1 &f%xcrates_top_week_1_player% &7- &d%xcrates_top_week_1_opens%"
  - "&7#2 &f%xcrates_top_week_2_player% &7- &d%xcrates_top_week_2_opens%"
  - "&6#3 &f%xcrates_top_week_3_player% &7- &d%xcrates_top_week_3_opens%"
```

**What you see in-game:**

```text
Top Weekly Openers
#1 Alex - 42
#2 Sam - 31
#3 Jordan - 19
```

## Built-In Player Placeholders (`{player_...}`)

These work even if PlaceholderAPI is not installed. Use them in open/tier actions, reward commands, key click commands, invalid-key commands, animation titles, and item materials/names/lore (such as `material: "head:{player_name}"`). They also work in reward holograms, XaliMenu catalogs, and packet holograms (`PACKETEVENTS`, `PROTOCOLLIB`).

Common tags: `{player_name}`, `{player_uuid}`, `{player_level}`, `{player_health_rounded}`, `{player_world}`, `{player_ping}`, `{player_colored_ping}`, and `{player_has_permission_<node>}`.

## Reward, Action, Title, and Key Placeholders

> [!WARNING]
> **Watch out for two tags whose meaning changes between reward settings and win actions:**
> - **`{reward}`**: Means the **reward ID** (like `mythic_sword`) inside reward settings (`display-item`, `commands`), but means the **reward display name** (like `Mythic Blade`) inside open and tier actions (`effects.actions`, `tiers.<rarity>.actions`).
> - **`%displayname%`**: Means the **reward display name** inside reward settings, but means the **player's username** inside open and tier actions!

### Reward Configs (`display-item`, `items`, `commands`, `player-commands`)

Supports text modifiers like `{rarity|upper}` and `{wins|plural:win,wins}`:

- `{chance}` *(legacy: `%chance%`)* — player's current win percentage (with luck boosts and win caps)
- `{base_chance}` *(legacy: `%base_chance%`)* — base win percentage
- `{weight}` *(legacy: `%weight%`, `%writtenchance%`)* — reward weight (`%weight%` trims `.0` like `50`, while `%writtenchance%` keeps the decimal like `50.0`)
- `{rarity}` *(legacy: `%rarity%`)* — tier display name; `{rarity_id}` — tier ID
- `{reward}` *(legacy: `%rewardname%`)* — raw reward ID (`rewardId`)
- `{displayname}` *(legacy: `%displayname%`)* — reward display name (not expanded inside its own `display-item.name`)
- `{crate}` *(legacy: `%crate%`)* — crate ID; `{cratename}` *(legacy: `%cratename%`)* — crate display name
- `{amount}`, `{guaranteed}`, `{fallback_only}`, `{bonus_eligible}`, `{wins}`, `{max_wins}`, `{remaining_wins}`, `{global_wins}`, `{global_max_wins}`, `{obtainable}`
- **Random number ranges** (in `commands` and `player-commands`): `%amountX-Y%` picks a random whole number from `X` to `Y` inclusive (for example, `give {player} diamond %amount2-5%`).

### Open and Tier Actions (`effects.actions`, `tiers.<rarity>.actions`)

In open and rarity-tier actions, `{reward}` and `%reward%` expand to the **reward display name**, while `{reward_id}` gives the raw reward ID.

| Tag | Value |
|---|---|
| `{player}` / `%player%`, `{name}` / `%name%`, `%displayname%` | Player's plain username (`player.name`, not formatted display name) |
| `{crate}` / `%crate%` | Raw crate ID (for example, `mythic`) |
| `{cratename}` / `%cratename%` | Formatted crate display name |
| `{key}` / `%key%` / `%keyname%` | Key display name |
| `{reward}` / `%reward%`, `{rewards}` / `%rewards%` | Reward display name (or comma-separated list) |
| `{reward_id}` | Raw reward ID |
| `{rarity}` / `%rarity%` / `%tier%`, `{rarity_id}` | Rarity display name and raw rarity ID |
| `{chance}` / `%chance%`, `{base_chance}` / `%base_chance%` | Effective and base win chances |
| `{reward_chance}`, `{reward_wins}`, `{reward_remaining_wins}` | Any reward token bare or prefixed with `reward_` |

### Animation Inventory Titles

Supports `%crate%`, `%cratename%`, `%crate_id%`, `%player%`, `%name%`, `%stage%`, `%stages%`, `{player_...}`, PlaceholderAPI, and Nexo/ItemsAdder glyphs.

### Physical Keys and Invalid-Key Commands

- **Key `name` / `lore`**: `%serial%` prints the first 8 characters of the key's unique ID (or `--------` on display-only items).
- **`keys.on-invalid-commands`**: `{player}`, `{uuid}`, `{crate}`, `{serial}`, and `{type}` (`copied`, `forged`, or `revoked`).

## Language File Placeholders

Messages in `plugins/XaliCrates/language/<lang>.yml` use named placeholders. The comment right above each key lists the exact names that message accepts.

Supported formatting modifiers:

- `{amount|number}` — formats large numbers with your locale's separator (for example, commas in `en-us`).
- `{time|duration}` — formats a duration using the `words` section (`day`/`days`, `hour`/`hours`, `minute`/`minutes`, `second`/`seconds`, `separator`).
- `{amount|plural:key,keys}` — picks the singular or plural word based on the number.

> [!NOTE]
> Player-supplied text (like usernames) is automatically treated as plain text so players cannot inject colors or clickable commands. Admin-configured crate, key, and reward names keep their colors.
