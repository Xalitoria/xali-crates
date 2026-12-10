# Animations and Effects

Opening animations are configured in `plugins/XaliCrates/animations/<id>.yml`. Sounds, actions, particles, fireworks, and rarity tiers are configured under `effects`, `tiers`, and `ambient` in `plugins/XaliCrates/crates/<id>.yml`.

## Built-In Animations

Set `opening.animation` in a crate file to any built-in ID, animation file ID, or extension animation ID (`namespace:name`):

| Animation ID | Type | Behavior |
|---|---|---|
| `instant` | *(built-in, no file)* | Skips animation and immediately rolls and delivers (`reward-count` + `guaranteed` + `bonus-chances`). |
| `open-chest` | `OPEN_CHEST` | Opens a `Lidded` chest/barrel (reference-counted), floats a non-pickupable reward item upward, optionally displays an early reward hologram, and awards after `open-duration-ticks`. Keeps dynamic/lucky blocks intact until complete. |
| `roulette` | `ROULETTE` | 27-slot GUI cycling rewards in center slot 13 with random border panes, slowing every `steps-per-speed` steps until `final-tick-length`. |
| `csgo` | `CSGO` | 27-slot GUI scrolling a 9-item reel across row 2 (slots 9–17) between indicators (slots 4 and 22), stopping on center slot 13. |
| `slot-machine` | `SLOT_MACHINE` | 27-slot GUI with 3 vertical reels (columns 2, 4, 6) locking sequentially (`reel-steps + idx * reel-stagger`). Awards 3 rewards when `opening.reward-count >= 3`, or aligns 1 winner across all 3 reels. |
| `match` | `MATCH` | Scratch-card grid filled with `match-count` winner copies and `match-count - 1` decoy copies; player reveals tiles until matching the winner `match-count` times. |
| `choose` | `CHOOSE` | Pick-your-own GUI displaying all currently obtainable rollable rewards (auto-paginated at 45 per page when >54 rewards) for `opening.reward-count` picks. |
| `menu` | `MENU` | Instant reveal chest (`rows * 9`) placing `min-rewards..max-rewards` rolled rewards in random slots, auto-closing after 60 ticks. |
| `enclose` | `ENCLOSE` | Fills `rows * 9` slots with rolled rewards and replaces random slots with `fill-material` every `update-ticks` until `reward-amount` slots remain. |
| `discover` | `DISCOVER` | Mystery-chest grid where the player picks `min-rewards..max-rewards` chests, then clicks each chosen chest to reveal and claim (unpicked covers stay visible). |
| `discover-eula` | `DISCOVER_EULA` | Same flow as `discover`, except unpicked chests clear to air once selection completes. |
| `starburst` | `STAGES` | Shipped 3-stage custom grid starter (27 slots, magenta/gray panes, repeats stage 1 twelve times, awards `R1` at slot `2,5`). |

> [!TIP]
> When `animations.write-defaults: true`, XaliCrates seeds missing shipped animation files into `plugins/XaliCrates/animations/` on startup without overwriting edits. Restore defaults with `/xalicrates animations reset [animation]` (previous files are saved as `<id>.yml.bak`).

---

## Procedural Presets (`animations/<id>.yml`)

Create a custom variant (for example `vip-csgo.yml`) by specifying `type` and its matching config block. Omitted keys inherit defaults from `animations.*` in `config.yml`.

**File:** `plugins/XaliCrates/animations/vip-csgo.yml`
```yaml
type: CSGO
inventory-title: "&8&l> &d%crate% &7(Spinning...)"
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

Reference it in a crate with `opening.animation: vip-csgo`.

### Procedural Engine Defaults

| Section | Exact Keys and Defaults |
|---|---|
| `open-chest` | `open-duration-ticks: 60`, `early-reward-hologram: true`, `reward-hologram-delay-ticks: 0`, `early-open-effects: false` |
| `roulette` | `tick-sound: (block.iron_door.close, 0.5, 1.5)`, `tile-update-ticks: 2`, `steps-per-speed: 3`, `final-tick-length: 11`, `filler-blocks: [black_stained_glass_pane, white_stained_glass_pane, gray_stained_glass_pane]` |
| `csgo` | `tick-sound: (block.chest.locked, 0.5, 1.5)`, `indicator-material: redstone_torch`, `tile-update-ticks: 2`, `steps-per-speed: 3`, `final-tick-length: 11`, `close-delay-ticks: 40`, `filler-blocks: [black_stained_glass_pane, white_stained_glass_pane, gray_stained_glass_pane]` |
| `slot-machine` | `tick-sound: (block.note_block.hat, 0.5, 1.5)`, `stop-sound: (entity.experience_orb.pickup, 0.8, 1.2)`, `indicator-material: gold_nugget`, `spin-ticks: 2`, `reel-steps: 12`, `reel-stagger: 6`, `close-delay-ticks: 40`, `filler-blocks: [black_stained_glass_pane, gray_stained_glass_pane]` |
| `match` | `rows: 3` (`1..6`, clamped `2..6`), `match-count: 3` (`2..9`, clamped `2..5`), `cover-material: ender_chest`, `cover-name: "&dMystery Tile #%number%"`, `cover-lore: "&7Click to reveal — match &f%needed% &7to win!"`, `click-sound: (block.tripwire.click_on, 0.6, 1.3)`, `win-sound: (entity.player.levelup, 1.0, 1.2)`, `close-delay-ticks: 40`, `filler-blocks: [black_stained_glass_pane, gray_stained_glass_pane]` |
| `choose` | `pick-sound: (entity.player.levelup, 0.8, 1.3)`, `hint-lore: "&aClick to choose this reward!"`, `filler-material: gray_stained_glass_pane` |
| `menu` | `rows: 3`, `min-rewards: 1`, `max-rewards: 5` |
| `enclose` | `tick-sound: (entity.player.levelup, 0.5, 1.5)`, `fill-material: magenta_stained_glass_pane`, `reward-amount: 1`, `update-ticks: 2`, `rows: 3` |
| `discover` | *(used for `DISCOVER` and `DISCOVER_EULA`)* `tick-sound: (entity.item.pickup, 0.5, 1.5)`, `click-sound: (block.tripwire.click_on, 0.5, 1.2)`, `uncover-sound: (entity.player.levelup, 0.5, 1.2)`, `rows: 3`, `min-rewards: 1`, `max-rewards: 4`, `show-slot-count: true`, `cover-material: chest`, `cover-name: "&aReward #%number%"`, `cover-lore: "&7You have &f%remaining% &7picks left."`, `picked-material: lime_stained_glass`, `picked-name: "&aPicked! Uncover all to unlock"`, `unlock-name: "&aClick to reveal your reward!"` |

---

## Stage-Based Grid Animations (`type: STAGES`)

`STAGES` animations define frame-by-frame 9-column inventory grids with loops, interactive pick/reveal steps, per-stage titles, sounds, potion effects, and totem popups. They can be edited in YAML or visually in the [web editor](Web-Editor-and-Migration#live-web-editor).

### `STAGES` Example

**File:** `plugins/XaliCrates/animations/pulse.yml`
```yaml
type: STAGES
inventory-title: "&8&l> &d%crate% &7(%stage%/%stages%)"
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
  - repeat-stage: 1
    repeat-times: 10
  - inventory-title: "&a&lWinner"
    stay-ticks: 30
    reward-slots: ["2,5"]
    grid:
      - "F,F,F,M,M,M,F,F,F"
      - "F,F,M,F,R1,F,M,F,F"
      - "F,F,F,M,M,M,F,F,F"
```

### Root `STAGES` Fields

| Key | Default | Description |
|---|---|---|
| `type` | `STAGES` | Must be `STAGES`. |
| `inventory-title` | `null` | Animation-wide title overriding `crate.opening.inventory-title`. |
| `inventory-size` | `27` | Inventory size (`9..54`, multiple of 9). |
| `default-frame-ticks` | `4` (`1..1200`) | Default stage duration when `stay-ticks: 0`. |
| `auto-close-ticks` | `60` (`0..1200`) | Ticks before closing after the final stage. |
| `min-select` | `4` (`1..54`) | Number of `RS` slots the player must select. |
| `symbols` | *(see below)* | Symbol tokens used inside `grid` rows. |
| `fillers` | `{"F": gray_stained_glass_pane}` | Custom symbol map to `AnimationItem` (`material`, `name`, `lore`, `glow`, `amount-from-slot`, `custom-model-data`, `item-model`). |
| `closed-select-item` / `selected-item` / `opened-selected-item` / `unselected-item` / `reveal-item` / `next-stage-item` | *(built-in defaults)* | Items for interactive selection/reveal stages. `opened-selected-item` supports `reveal-instantly` and `by-rarity` overrides. |
| `stages` | `[]` | Ordered list of `AnimationStage` frames. |
| `sounds` | `stage: ui.button.click`, `click: entity.bat.takeoff`, `end: null` | Default stage, click, and end sounds. |
| `end-effects` | `particles: []` | Particles played when the animation ends. |

### Default Grid Symbols (`symbols`)

| Key | Default | Meaning |
|---|---|---|
| `air` | `A` | Empty slot. |
| `random-reward` | `R` | Random display reward item (re-rolled each frame). |
| `reward-symbols` | `["R1"]` | Persistent rolled reward slots (`R1`, `R2`, ...) kept until cleared by `reset-rewards`. |
| `random-filler` | `RF` | Random filler from `fillers`. |
| `select-reward` | `RS` | Mystery slot clicked by the player (`min-select`). |
| `open-selected-reward` | `OS` | Selected slot ready to open. |
| `reveal-reward` | `RR` | Click-to-reveal reward slot. |
| `selected-reveal-reward` | `SR` | Reveals rewards inside previously selected slots. |
| `next-stage` | `NS` | Clickable button advancing to the next stage. |

### Stage Properties (`stages[]`)

| Key | Default | Description |
|---|---|---|
| `inventory-title` | `null` | Per-stage title updated **in place** without resetting the cursor. |
| `grid` | `[]` | List of comma-separated rows with 9 symbols each (e.g., `"F,F,F,F,R1,F,F,F,F"`). |
| `repeat-stage` | `0` | 1-based stage index to repeat instead of providing a new grid. |
| `repeat-times` | `0` | Repetition count for `repeat-stage`. |
| `stay-ticks` | `0` | Ticks to hold this stage (`0` uses `default-frame-ticks`; `-1` waits for player input). |
| `reset-rewards` | `[]` | Reward symbols (e.g., `["R1"]`) to re-roll at stage start. |
| `reward-slots` | `[]` | Winning slots in `"row,col"` 1-based format (e.g., `["2,5"]`). |
| `sound` | `null` | Optional `SoundConfig` overriding `sounds.stage`. |
| `potion-effects` | `[]` | Temporary potion effects applied during this stage. |
| `inventory-change` | `NONE` | `NONE`, `CLOSE`, or `OPEN`. |
| `totem-effect` | `false` | Plays a Totem of Undying visual effect. |

### Dynamic In-Place Inventory Titles

Title precedence:

```text
repeatTitleOverride -> stage.inventory-title -> animation.inventory-title -> crate.opening.inventory-title
```

Updates occur in place (`ClientboundOpenScreenPacket` + `sendAllDataToRemote()`), keeping the cursor position intact. Titles support `&` / `&#rrggbb` / MiniMessage colors, Nexo and ItemsAdder glyphs (`<shift:N>`, font images), PlaceholderAPI, `{player_...}`, and `%crate%`, `%cratename%`, `%crate_id%`, `%player%`, `%name%`, `%stage%`, and `%stages%`.

---

## Opening Effects, Rarity Tiers, and Ambient Effects

### `effects` and `tiers`

Crates define default `effects:` plus optional rarity overrides under `tiers.<rarity>:` matched to each winning reward's `rarity:` field.

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
effects:
  actions:
    - type: PRE_BROADCAST
      value: "&d%player% &7is opening a &f%crate%&7..."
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
  custom:
    - type: "cinematic:beam"
      phase: PRE_OPEN # OPEN (default) or PRE_OPEN
      settings:
        color: "#aa00ff"

tiers:
  mythic:
    display-name: "&d&lMYTHIC"
    override-defaults: true # true (default) replaces crate-level effects; false merges
    actions:
      - type: BROADCAST
        value: "&d&lMYTHIC &f%player% &7won &d{reward} &7from &f%crate%&7."
      - type: TITLE
        value: "&d&lMYTHIC WIN"
      - type: SUBTITLE
        value: "&f{reward}"
    sounds:
      - sound: ui.toast.challenge_complete
        volume: 1.0
        pitch: 1.0
    custom:
      - type: "cinematic:lightning"
        phase: OPEN
        settings: {}
```

### `CrateActionType` Values

| Type | Phase | Behavior |
|---|---|---|
| `PRE_BROADCAST` | Before animation (`PRE_OPEN`) | Broadcasts to all players (suppressed by `-s`/`-silent`). |
| `MESSAGE` | On reward win (`OPEN`) | Sends chat message to the player. |
| `BROADCAST` | On reward win (`OPEN`) | Broadcasts to all online players (suppressed by `-s`/`-silent`). |
| `ACTIONBAR` | On reward win (`OPEN`) | Displays action bar text to the player. |
| `TITLE` / `SUBTITLE` | On reward win (`OPEN`) | Displays title/subtitle using `crates.title-fade-in`, `title-stay`, `title-fade-out`. |
| `COMMAND` | On reward win (`OPEN`) | Runs a console command. |
| `PLAYER_COMMAND` | On reward win (`OPEN`) | Runs a command as the player. |

### Ambient Effects (`ambient`)

Placed crates tick continuous ambient particles or custom effects for players within `particles.view-distance` every `particles.tick-interval` ticks.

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
  custom:
    - type: "cinematic:halo"
      settings:
        radius: "1.2"
```

Supported `ParticleAnimation` shapes: `NONE`, `CIRCLE`, `SPIRAL`, `DOUBLE_SPIRAL`, `GROWING_SPIRAL`, `TILTED_RINGS`, `OFFSET_TILTED_RINGS`.

---

## Extension Animation Presets

Animations registered by an extension (or `XaliCratesApi.registerAnimation`) can be referenced directly via `opening.animation: "namespace:name"` with `opening.animation-settings: {}`, or stored as a reusable preset:

**File:** `plugins/XaliCrates/animations/meteor.yml`
```yaml
type: EXTENSION
extension: "cinematic:meteor"
inventory-title: "&8&l> &d%crate%"
settings:
  height: "14"
  duration-ticks: "50"
```

Keys in a crate's `opening.animation-settings` merge on top of the preset's `settings`. See [Extensions](Extensions).
