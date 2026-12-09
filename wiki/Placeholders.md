# Placeholders

XaliCrates provides four placeholder layers:

1. **PlaceholderAPI expansion** (`%xcrates_...%`) for scoreboards, holograms, chat, and XaliMenu menus.
2. **Built-in `util` player placeholders** (`{player_...}`) that work without PlaceholderAPI.
3. **Reward, action, title, and key placeholders** (`Placeholderable`) inside crate and animation configs.
4. **Language file placeholders** (`SafeFiller`) inside `plugins/XaliCrates/language/<lang>.yml`.

---

## PlaceholderAPI (`%xcrates_...%`)

Requires **PlaceholderAPI**. The expansion registers under the identifier `xcrates` (`persist = true`) and publishes static plus dynamic loaded-crate placeholders via `getPlaceholders()` for `/papi parse` tab-completion and `/papi info xcrates`.

> [!NOTE]
> `PlaceholderGuard` enforces thread-local cycle detection and recursion depth limits (`MAX_REQUEST_DEPTH = 4`, `MAX_PARSE_DEPTH = 2`), preventing `StackOverflowError` if a crate or reward display name references its own placeholder.

### Global and Player Placeholders

| Placeholder | Description |
|---|---|
| `%xcrates_placed%` *(alias: `%xcrates_placedcrates%`)* | Total number of placed crates across all worlds. |
| `%xcrates_virtual_keys_total%` *(alias: `%xcrates_total_virtual_keys%`)* | Sum of all virtual keys held by the player across all crates. |
| `%xcrates_lucky_enabled%` | Whether the player has personal lucky-chest spawns enabled (`true` / `false`). |
| `%xcrates_last_crate_opened%` | Display name of the last crate opened by the player (`None` if none). |
| `%xcrates_last_crate_opened_rewards%` | Reward summary from the player's last opening (`None` if none). |

### Per-Crate Placeholders

Replace `<crate>` with the crate ID (for example `mythic`).

| Placeholder | Description |
|---|---|
| `%xcrates_keys_<crate>%` *(alias: `%xcrates_virtual_keys_<crate>%`)* | Player's virtual key balance for `<crate>`. |
| `%xcrates_physical_keys_<crate>%` | Number of valid physical keys for `<crate>` in the player's inventory. |
| `%xcrates_total_keys_<crate>%` | Combined virtual + physical keys for `<crate>`. |
| `%xcrates_crates_<crate>%` *(alias: `%xcrates_virtual_crates_<crate>%`)* | Player's virtual crate balance for `<crate>`. |
| `%xcrates_cooldown_<crate>%` | Formatted remaining cooldown for `<crate>`, or `-` when ready. |
| `%xcrates_crate_name_<crate>%` | Formatted display name of `<crate>`. |
| `%xcrates_last_player_<crate>%` | Name of the last player who opened `<crate>` (`Nobody` if none). |
| `%xcrates_last_reward_<crate>%` | Reward ID last won from `<crate>` (`Nothing` if none). |
| `%xcrates_last_reward_name_<crate>%` | Formatted display name of the reward last won from `<crate>` (`Nothing` if none). |

### Per-Reward Placeholders

Replace `<crate>` with the crate ID and `<reward>` with the reward ID. All player-dependent fields reflect the player's active luck multipliers and win counters.

| Placeholder | Description |
|---|---|
| `%xcrates_reward_name_<crate>_<reward>%` | Formatted reward display name. |
| `%xcrates_reward_chance_<crate>_<reward>%` | Player-adjusted calculated win percentage (with luck multipliers and win caps). |
| `%xcrates_reward_base_chance_<crate>_<reward>%` | Unmodified base win percentage. |
| `%xcrates_reward_weight_<crate>_<reward>%` | Configured base weight. |
| `%xcrates_reward_rarity_<crate>_<reward>%` | Rarity tier ID (e.g. `mythic`). |
| `%xcrates_reward_rarity_name_<crate>_<reward>%` | Formatted display name of the rarity tier (`tiers.<rarity>.display-name`). |
| `%xcrates_reward_amount_<crate>_<reward>%` | Stack amount of `display-item`. |
| `%xcrates_reward_guaranteed_<crate>_<reward>%` | Whether the reward is `guaranteed` (`true` / `false`). |
| `%xcrates_reward_fallback_only_<crate>_<reward>%` | Whether the reward is `fallback-only` (`true` / `false`). |
| `%xcrates_reward_bonus_eligible_<crate>_<reward>%` | Whether the reward is `bonus-eligible` (`true` / `false`). |
| `%xcrates_reward_wins_<crate>_<reward>%` | Player's recorded win count for this reward. |
| `%xcrates_reward_max_wins_<crate>_<reward>%` | Configured per-player `max-wins` (`0` = unlimited). |
| `%xcrates_reward_remaining_wins_<crate>_<reward>%` | Remaining wins before the player hits `max-wins` / `global-max-wins`. |
| `%xcrates_reward_global_wins_<crate>_<reward>%` | Server-wide recorded win count for this reward. |
| `%xcrates_reward_global_max_wins_<crate>_<reward>%` | Configured `global-max-wins` (`0` = unlimited). |
| `%xcrates_reward_obtainable_<crate>_<reward>%` | Whether the player can currently still win this reward (`true` / `false`). |

### Period Leaderboard Placeholders

Supported `<period>` values: `day`, `week`, `month`, `year`, `rolling_day`, `rolling_week`, `rolling_month`, `rolling_year`, and `all`. `<n>` is a 1-based rank (`1`, `2`, `3`, ...).

| Placeholder | Description |
|---|---|
| `%xcrates_opens_<period>%` | Player's total opens across all crates during `<period>`. |
| `%xcrates_opens_<crate>_<period>%` | Player's opens of `<crate>` during `<period>`. |
| `%xcrates_top_<period>_<n>_player%` *(alias: `_name`)* | Name of the rank `<n>` opener across all crates (`-` if empty). |
| `%xcrates_top_<period>_<n>_opens%` *(alias: `_count`)* | Open count of rank `<n>` across all crates (`0` if empty). |
| `%xcrates_top_<crate>_<period>_<n>_player%` *(alias: `_name`)* | Name of rank `<n>` for `<crate>` (`-` if empty). |
| `%xcrates_top_<crate>_<period>_<n>_opens%` *(alias: `_count`)* | Open count of rank `<n>` for `<crate>` (`0` if empty). |

---

## Built-In Player Placeholders (`{player_...}`)

Powered by `com.xalitoria.util` without requiring PlaceholderAPI, `{player_...}` placeholders work in all player-scoped crate text: open/tier actions, reward commands, key click commands, invalid-key commands, animation and inventory titles, item materials/names/lore (for example `material: "head:{player_name}"`), reward holograms, XaliMenu catalogs, and per-viewer packet holograms (`PACKETEVENTS` / `PROTOCOLLIB`).

Common tokens include `{player_name}`, `{player_uuid}`, `{player_level}`, `{player_health_rounded}`, `{player_world}`, `{player_ping}`, `{player_colored_ping}`, and `{player_has_permission_<node>}`.

---

## Reward, Action, Title, and Key Placeholders

### Reward Configs (`display-item`, `items`, `commands`, `player-commands`)

Reward items and commands expand calculated `RewardPlaceholderValues` via `LocalizedPlaceholders` (supporting modifiers like `{rarity|upper}` and `{wins|plural:win,wins}`):

- `{chance}` *(legacy: `%chance%`)* — player-adjusted probability percentage (includes luck multipliers and win caps)
- `{base_chance}` *(legacy: `%base_chance%`)* — unmodified base percentage
- `{weight}` *(legacy: `%weight%`, `%writtenchance%`)* — reward weight
- `{rarity}` *(legacy: `%rarity%`)* — tier display name; `{rarity_id}` — tier ID
- `{reward}` *(legacy: `%rewardname%`)* — reward display name; `{reward_id}` — reward ID
- `{displayname}` *(legacy: `%displayname%`)* — reward display name (excluded inside its own `display-item.name`)
- `{crate}` *(legacy: `%crate%`)* — crate ID; `{cratename}` *(legacy: `%cratename%`)* — crate display name
- `{amount}`, `{guaranteed}`, `{fallback_only}`, `{bonus_eligible}`, `{wins}`, `{max_wins}`, `{remaining_wins}`, `{global_wins}`, `{global_max_wins}`, `{obtainable}`
- **Random quantity ranges** (in reward `commands` and `player-commands`): `%amountX-Y%` expands to a random integer between `X` and `Y` inclusive (for example `give {player} diamond %amount2-5%`).

### Open / Tier Actions (`effects.actions`, `tiers.<rarity>.actions`)

Supports `{player}` / `%player%`, `{name}` / `%name%`, `%displayname%`, `{crate}` / `%crate%`, `{cratename}` / `%cratename%`, `{key}` / `%key%` / `%keyname%`, `{reward}` / `%reward%`, `{rewards}` / `%rewards%`, `{reward_id}`, `{rarity}` / `%rarity%` / `%tier%`, `{rarity_id}`, `{chance}` / `%chance%`, `{base_chance}` / `%base_chance%`, plus every reward token both bare and `reward_`-prefixed (such as `{reward_chance}`, `{reward_wins}`, `{reward_remaining_wins}`).

### Animation Inventory Titles

`%crate%`, `%cratename%`, `%crate_id%`, `%player%`, `%name%`, `%stage%`, `%stages%`, plus `{player_...}`, PlaceholderAPI, and Nexo/ItemsAdder glyphs.

### Physical Keys and Invalid-Key Commands

- Key `name` and `lore`: `%serial%` shows the first 8 characters of the key's UUID serial (or `--------` for display-only items).
- `keys.on-invalid-commands`: `{player}`, `{uuid}`, `{crate}`, `{serial}`, and `{type}` (`copied`, `forged`, or `revoked`).

---

## Language File Placeholders (`SafeFiller`)

All messages in `plugins/XaliCrates/language/<lang>.yml` use named `SafeFiller` tokens. The `@YamlComment` above each entry lists the exact placeholder names provided for that message.

Supported formatters inside `{name|formatter}`:
- `{amount|number}` — locale-formatted integer.
- `{time|duration}` — duration formatted using the `words` section (`day`/`days`, `hour`/`hours`, `minute`/`minutes`, `second`/`seconds`, `separator`).
- `{amount|plural:key,keys}` — selects singular or plural text based on the numeric value.

> [!NOTE]
> Player-supplied text and untrusted input are automatically passed through `verbatim()` by `SafeFiller`, preventing chat/MiniMessage click-action injection, while admin-configured crate, key, and reward names preserve their formatting.
