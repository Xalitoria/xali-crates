# Animations and Effects

Opening animations live in `plugins/XaliCrates/animations/<id>.yml`. Sounds, chat messages, particles, fireworks, and rarity tiers live under `effects`, `tiers`, and `ambient` inside each crate file (`plugins/XaliCrates/crates/<id>.yml`).

## Built-In Animations

Set `opening.animation` in a crate file to any built-in ID, animation file ID, or extension animation ID (`namespace:name`):

| Animation ID | Type | How It Plays |
|---|---|---|
| `instant` | *(built-in, no file)* | Skips the animation and gives rewards right away. |
| `open-chest` | `OPEN_CHEST` | Opens the crate lid (on chests, ender chests, barrels, and shulkers), floats the winning item up, shows an optional hologram, and grants the prize after `open-duration-ticks`. |
| `roulette` | `ROULETTE` | A 27-slot menu cycling rewards in the center slot with colorful glass borders, slowing down until the winner lands. |
| `csgo` | `CSGO` | A 27-slot menu scrolling a 9-item reel across the middle row between two pointers until the winner stops in the center. |
| `slot-machine` | `SLOT_MACHINE` | A 27-slot menu with 3 vertical spinning reels that lock in one by one. Grants 3 rewards when `opening.reward-count >= 3`, or lines up 1 reward across all 3 reels. |
| `match` | `MATCH` | Scratch-card grid where players click tiles until they reveal `match-count` matching copies of the winning reward. |
| `choose` | `CHOOSE` | Pick-your-own menu showing all obtainable rewards (automatically paged past 54) for `opening.reward-count` picks. |
| `menu` | `MENU` | Instant reveal chest placing `min-rewards..max-rewards` rolled rewards in random slots, then closing after 3 seconds. |
| `enclose` | `ENCLOSE` | Fills the chest with rolled rewards and covers random slots until only `reward-amount` winning slots remain. |
| `discover` | `DISCOVER` | Mystery-chest grid where the player picks `min-rewards..max-rewards` chests, then clicks each pick to reveal and claim the prize. |
| `discover-eula` | `DISCOVER_EULA` | Same as `discover`, except unpicked chests disappear once the player finishes choosing. |
| `starburst` | `STAGES` | Starter 3-stage custom grid (27 slots, magenta and gray glass panes, loops stage 1 twelve times, awards `R1` at row 2 column 5). |

> [!TIP]
> When `animations.write-defaults: true`, XaliCrates creates missing default animation files in `plugins/XaliCrates/animations/` on startup without overwriting your edits. Restore defaults with `/xalicrates animations reset [animation]` — your old copy is backed up as `<id>.yml.bak`.

## Custom Animation Presets (`animations/<id>.yml`)

Create custom variants (such as `vip-csgo.yml`) by setting `type` and its matching config block. If you leave out the **entire** engine block (for example, `csgo:`), XaliCrates falls back to `animations.<engine>` in `config.yml`. Once you include the engine block, any sub-key you leave out uses the built-in default instead of `config.yml`.

**File:** `plugins/XaliCrates/animations/vip-csgo.yml`
```yaml
type: CSGO
inventory-title: "&8&l> &d%cratename% &7(Spinning...)"
csgo:
  tick-sound:
    sound: block.chest.locked
    volume: 0.5
    pitch: 1.5
  indicator-material: redstone_torch
  tile-update-ticks: 2
  steps-per-speed: 3
  final-tick-length: 11
  close-delay-ticks: 40
  filler-blocks:
    - magenta_stained_glass_pane
    - purple_stained_glass_pane
    - black_stained_glass_pane
```

Use it in any crate by setting `opening.animation: vip-csgo`.

> [!NOTE]
> **Quick guide to numbers in these tables:**
> - **Ticks:** Minecraft runs at **20 ticks per second** (`20` ticks = `1` second, `40` ticks = `2` seconds).
> - **Clamped values:** If a setting has a range (like `2..6`), numbers outside that range automatically snap to the nearest limit.
> - **1-based numbers:** Stage numbers, rows, and columns start counting at `1`, not `0`.

### World and Reel Engine Defaults

| Engine | Key | Default |
|---|---|---|
| `open-chest` | `open-duration-ticks` | `60` *(min `10`)* |
| `open-chest` | `early-reward-hologram` | `true` |
| `roulette` | `tick-sound` | `block.iron_door.close` (`volume: 0.5`, `pitch: 1.5`) |
| `roulette` | `tile-update-ticks` / `steps-per-speed` / `final-tick-length` | `2` / `3` / `11` |
| `roulette` | `filler-blocks` | `[black_stained_glass_pane, white_stained_glass_pane, gray_stained_glass_pane]` |
| `csgo` | `tick-sound` | `block.chest.locked` (`volume: 0.5`, `pitch: 1.5`) |
| `csgo` | `indicator-material` | `redstone_torch` |
| `csgo` | `tile-update-ticks` / `steps-per-speed` / `final-tick-length` / `close-delay-ticks` | `2` / `3` / `11` / `40` *(close delay min `20`)* |
| `csgo` | `filler-blocks` | `[black_stained_glass_pane, white_stained_glass_pane, gray_stained_glass_pane]` |
| `slot-machine` | `tick-sound` / `stop-sound` | `block.note_block.hat` (`0.5`, `1.5`) / `entity.experience_orb.pickup` (`0.8`, `1.2`) |
| `slot-machine` | `indicator-material` | `gold_nugget` |
| `slot-machine` | `spin-ticks` / `reel-steps` / `reel-stagger` / `close-delay-ticks` | `2` / `12` *(min `3`)* / `6` / `40` *(min `20`)* |
| `slot-machine` | `filler-blocks` | `[black_stained_glass_pane, gray_stained_glass_pane]` |

*(Reserved for future use on `open-chest`: `reward-hologram-delay-ticks` and `early-open-effects` are accepted in YAML without warnings but do not change behavior yet.)*

### Interactive and Grid Engine Defaults

| Engine | Key | Default |
|---|---|---|
| `match` | `rows` / `match-count` | `3` (clamped `2..6`) / `3` (clamped `2..5`) |
| `match` | `cover-material` | `ender_chest` |
| `match` | `cover-name` / `cover-lore` | `"&dMystery Tile #%number%"` / `"&7Click to reveal — match &f%needed% &7to win!"` |
| `match` | `click-sound` / `win-sound` | `block.tripwire.click_on` (`0.6`, `1.3`) / `entity.player.levelup` (`1.0`, `1.2`) |
| `match` | `close-delay-ticks` / `filler-blocks` | `40` *(min `20`)* / `[black_stained_glass_pane, gray_stained_glass_pane]` |
| `choose` | `pick-sound` | `entity.player.levelup` (`volume: 0.8`, `pitch: 1.3`) |
| `choose` | `hint-lore` / `filler-material` | `"&aClick to choose this reward!"` / `gray_stained_glass_pane` |
| `menu` | `rows` / `min-rewards` / `max-rewards` | `3` / `1` / `5` |
| `enclose` | `tick-sound` | `entity.player.levelup` (`volume: 0.5`, `pitch: 1.5`) |
| `enclose` | `fill-material` / `reward-amount` / `update-ticks` / `rows` | `magenta_stained_glass_pane` / `1` / `2` / `3` |
| `discover` *(and `discover-eula`)* | `tick-sound` / `click-sound` / `uncover-sound` | `entity.item.pickup` (`0.5`, `1.5`) / `block.tripwire.click_on` (`0.5`, `1.2`) / `entity.player.levelup` (`0.5`, `1.2`) |
| `discover` *(and `discover-eula`)* | `rows` / `min-rewards` / `max-rewards` / `show-slot-count` | `3` / `1` / `4` / `true` |
| `discover` *(and `discover-eula`)* | `cover-material` / `cover-name` / `cover-lore` | `chest` / `"&aReward #%number%"` / `"&7You have &f%remaining% &7picks left."` |
| `discover` *(and `discover-eula`)* | `picked-material` / `picked-name` / `unlock-name` | `lime_stained_glass` / `"&aPicked! Uncover all to unlock"` / `"&aClick to reveal your reward!"` |

## Stage-Based Grid Animations (`type: STAGES`)

`STAGES` animations let you design custom 9-column inventory animations frame by frame. You can add loops, interactive pick-and-reveal screens, sounds, potion effects, and totem popups. Write them in YAML or paint them visually in the [web editor](Web-Editor-and-Migration#live-web-editor).

### Looping `STAGES` Example

**File:** `plugins/XaliCrates/animations/pulse.yml`
```yaml
type: STAGES
inventory-title: "&8&l> &d%cratename% &7(%stage%/%stages%)"
inventory-size: 27
default-frame-ticks: 4
auto-close-ticks: 40

fillers:
  F:
    material: black_stained_glass_pane
    name: " "
  M:
    material: magenta_stained_glass_pane
    name: " "

sounds:
  stage:
    sound: ui.button.click
    volume: 0.6
    pitch: 1.4

stages:
  - stay-ticks: 3
    reset-rewards: ["R1"]
    grid:
      - "M,M,M,M,M,M,M,M,M"
      - "M,F,F,F,R1,F,F,F,M"
      - "M,M,M,M,M,M,M,M,M"
  # Loop stage 1 ten times to build suspense
  - repeat-stage: 1
    repeat-times: 10
  # Final reveal frame
  - inventory-title: "&a&lWinner!"
    stay-ticks: 30
    reward-slots: ["2,5"]
    grid:
      - "F,F,F,M,M,M,F,F,F"
      - "F,F,M,F,R1,F,M,F,F"
      - "F,F,F,M,M,M,F,F,F"
```

### Interactive Pick-and-Reveal `STAGES` Example (`RS` / `OS`)

Use `stay-ticks: -1` with `RS` (pickable mystery slots) and `OS` (revealable chosen slots) to build pick-a-chest animations:

**File:** `plugins/XaliCrates/animations/pick-three.yml`
```yaml
type: STAGES
inventory-title: "&8&l> &d%cratename%"
inventory-size: 27
# Player must pick 3 mystery slots before moving to stage 2
min-select: 3
auto-close-ticks: 40

fillers:
  F:
    material: black_stained_glass_pane
    name: " "

stages:
  # Stage 1: wait for the player to click 3 RS slots
  - inventory-title: "&ePick 3 Mystery Chests!"
    stay-ticks: -1
    grid:
      - "F,F,F,F,F,F,F,F,F"
      - "F,RS,F,RS,RS,RS,F,RS,F"
      - "F,F,F,F,F,F,F,F,F"
  # Stage 2: click each selected slot (OS) to reveal and claim
  - inventory-title: "&aClick Your Picks to Open!"
    stay-ticks: -1
    grid:
      - "F,F,F,F,F,F,F,F,F"
      - "F,OS,F,OS,OS,OS,F,OS,F"
      - "F,F,F,F,F,F,F,F,F"
```

> [!NOTE]
> Remember: `20` ticks = `1` second, out-of-range numbers clamp to the allowed limits, and stage numbers, rows, and columns start counting at `1` (so row `2`, column `5` is `"2,5"`).

### Root `STAGES` Fields

| Key | Default | Description |
|---|---|---|
| `type` | `STAGES` | Must be `STAGES`. |
| `inventory-title` | `null` | Animation title overriding `crate.opening.inventory-title`. |
| `inventory-size` | `27` | Menu size (`9..54`, multiple of 9). |
| `default-frame-ticks` | `4` (`1..1200`) | Default frame duration when `stay-ticks: 0`. |
| `auto-close-ticks` | `60` (`0..1200`) | Ticks before the menu closes after the last stage. |
| `min-select` | `4` (`1..54`) | How many `RS` slots the player must select. |
| `symbols` | *(see below)* | Symbol letters used inside `grid` rows. |
| `fillers` | `{"F": gray_stained_glass_pane}` | Custom symbols mapped to items (`material`, `name`, `lore`, `glow`, `amount-from-slot`, `custom-model-data`, `item-model`). |
| `closed-select-item` / `selected-item` / `opened-selected-item` / `unselected-item` / `reveal-item` / `next-stage-item` | *(built-in defaults)* | Custom items for interactive selection and reveal stages. `opened-selected-item` supports `reveal-instantly` and `by-rarity` overrides. |
| `stages` | `[]` | Ordered list of animation frames. |
| `sounds` | `stage: ui.button.click`, `click: entity.bat.takeoff`, `end: null` | Default stage, click, and end sounds. |
| `end-effects` | `particles: []` | Particles played when the animation ends. |

### Default Grid Symbols (`symbols`)

| Key | Default | Meaning |
|---|---|---|
| `air` | `A` | Empty slot. |
| `random-reward` | `R` | Random display reward item (re-rolled each frame). |
| `reward-symbols` | `["R1"]` | Locked rolled reward slots (`R1`, `R2`, ...) kept until cleared by `reset-rewards`. |
| `random-filler` | `RF` | Random filler from `fillers`. |
| `select-reward` | `RS` | Mystery slot clicked by the player (up to `min-select`). |
| `open-selected-reward` | `OS` | Previously selected slot ready to click and open. |
| `reveal-reward` | `RR` | Click-to-reveal reward slot. |
| `selected-reveal-reward` | `SR` | Reveals rewards inside previously selected slots. |
| `next-stage` | `NS` | Clickable button advancing to the next stage. |

### Stage Properties (`stages[]`)

| Key | Default | Description |
|---|---|---|
| `inventory-title` | `null` | Per-stage title that updates smoothly without resetting the player's cursor. |
| `grid` | `[]` | List of comma-separated rows with 9 symbols each (for example, `"F,F,F,F,R1,F,F,F,F"`). |
| `repeat-stage` | `0` | 1-based stage number to repeat instead of writing a new grid. |
| `repeat-times` | `0` | How many times to repeat `repeat-stage`. |
| `stay-ticks` | `0` | Ticks to hold this frame (`0` uses `default-frame-ticks`; `-1` waits for player input). |
| `reset-rewards` | `[]` | Reward symbols (for example, `["R1"]`) to re-roll when the stage starts. |
| `reward-slots` | `[]` | Winning slots in `"row,col"` 1-based format (for example, `["2,5"]`). |
| `sound` | `null` | Optional sound overriding `sounds.stage`. |
| `potion-effects` | `[]` | Temporary potion effects applied during this stage. |
| `inventory-change` | `NONE` | `NONE`, `CLOSE`, or `OPEN`. |
| `totem-effect` | `false` | Plays a Totem of Undying animation on the player's screen. |

### Dynamic Inventory Titles

Inventory titles pick the most specific value set. A repeated stage's title overrides a stage's `inventory-title`, which overrides the animation's `inventory-title`, which overrides the crate's `opening.inventory-title`.

Title changes update smoothly in place without resetting the player's mouse cursor. Titles support `&` / `&#rrggbb` / MiniMessage colors, Nexo and ItemsAdder glyphs (`<shift:N>`, font images), PlaceholderAPI, `{player_...}`, and `%crate%`, `%cratename%`, `%crate_id%`, `%player%`, `%name%`, `%stage%`, and `%stages%`.

## Opening Effects, Rarity Tiers, and Ambient Effects

### Crate `effects` and Rarity `tiers`

Set default win effects under `effects:`. Then add bigger celebrations for rare prizes under `tiers.<rarity>:` matching each reward's `rarity:` field.

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
effects:
  actions:
    - type: PRE_BROADCAST
      value: "&d{player} &7is opening a &f{cratename}&7..."
    - type: MESSAGE
      value: "&aYou won &f{reward} &7({rarity}&7, {chance}% chance)."
    - type: ACTIONBAR
      value: "&dWon: &f{reward}"
  sounds:
    - sound: entity.player.levelup
      volume: 1.0
      pitch: 1.2
  particles:
    - type: totem_of_undying
      animation: NONE
      amount: 20
      speed: 0.1
      range-x: 0.6
      range-y: 0.6
      range-z: 0.6
      offset-x: 0.0
      offset-y: 0.5
      offset-z: 0.0
  fireworks:
    - colors: ["AQUA", "WHITE"]
      fade-colors: ["PURPLE"]
      shape: STAR
      flicker: false
      trail: true
      power: 1

tiers:
  mythic:
    display-name: "&d&lMYTHIC"
    # true (default) replaces crate-level effects; false combines both
    override-defaults: true
    actions:
      - type: BROADCAST
        value: "&d&lMYTHIC &f{player} &7won &d{reward} &7from &f{cratename}&7!"
      - type: TITLE
        value: "&d&lMYTHIC WIN"
      - type: SUBTITLE
        value: "&f{reward}"
    sounds:
      - sound: ui.toast.challenge_complete
        volume: 1.0
        pitch: 1.0
```

**What players see in chat on a Mythic win:**

```text
MYTHIC Steve won Mythic Blade from Mythic Crate!
```

### Action Types

| Type | When It Runs | What It Does |
|---|---|---|
| `PRE_BROADCAST` | Before animation (`PRE_OPEN`) | Sends a chat message to all online players (hidden when `-s` or `-silent` is used). |
| `MESSAGE` | On reward win (`OPEN`) | Sends a chat message to the winning player. |
| `BROADCAST` | On reward win (`OPEN`) | Sends a chat message to all online players (hidden when `-s` or `-silent` is used). |
| `ACTIONBAR` | On reward win (`OPEN`) | Shows text above the player's hotbar. |
| `TITLE` / `SUBTITLE` | On reward win (`OPEN`) | Shows a screen title using `crates.title-fade-in`, `title-stay`, and `title-fade-out`. |
| `COMMAND` | On reward win (`OPEN`) | Runs a console command. |
| `PLAYER_COMMAND` | On reward win (`OPEN`) | Runs a command as the winning player. |

### Ambient Effects (`ambient`)

Placed crates can play looping particles whenever players stand within `particles.view-distance`:

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
ambient:
  particles:
    - type: dust
      animation: DOUBLE_SPIRAL
      amount: 2
      speed: 0.02
      offset-y: 0.5
      color: "#d946ef"
```

Supported particle shapes: `NONE`, `CIRCLE`, `SPIRAL`, `DOUBLE_SPIRAL`, `GROWING_SPIRAL`, `TILTED_RINGS`, and `OFFSET_TILTED_RINGS`.

### Optional Extension Custom Effects

If you install an [extension jar](Extensions) or a plugin using the [Public API](Public-API) that registers custom effects (such as `cinematic:beam` or `cinematic:halo`), add a `custom:` list under `effects:`, `tiers.<rarity>:`, or `ambient:`:

**File:** `plugins/XaliCrates/crates/mythic.yml` *(requires an extension providing `cinematic:beam` and `cinematic:halo`)*
```yaml
effects:
  custom:
    - type: "cinematic:beam"
      # OPEN (default) or PRE_OPEN
      phase: PRE_OPEN
      settings:
        count: "40"

tiers:
  mythic:
    custom:
      - type: "cinematic:beam"
        phase: OPEN
        settings:
          count: "60"

ambient:
  custom:
    - type: "cinematic:halo"
      settings:
        radius: "1.2"
```

## Extension Animation Presets

Animations added by an extension (or through `XaliCratesApi.registerAnimation`) work directly with `opening.animation: "namespace:name"` and `opening.animation-settings: {}`, or as a reusable preset file:

**File:** `plugins/XaliCrates/animations/meteor.yml`
```yaml
type: EXTENSION
extension: "cinematic:meteor"
inventory-title: "&8&l> &d%cratename%"
settings:
  height: "14"
  duration-ticks: "50"
```

Any keys in a crate's `opening.animation-settings` override the preset's `settings`. See [Extensions](Extensions).
