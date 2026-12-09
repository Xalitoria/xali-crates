# Animations and Effects

XaliCrates separates **opening animations** (`animations/<id>.yml`) from **visual/audio effects** (`effects`, `tiers`, and `ambient` inside `crates/<id>.yml`). Every provided animation can be customized per file, duplicated into variants (such as `vip-csgo.yml`), or replaced with a custom stage-based grid or code extension.

## Built-In Animations

Set `opening.animation` in a crate file to any built-in name, animation file ID, or extension animation ID (`namespace:name`).

| Animation ID | Type | How It Works |
|---|---|---|
| `instant` | *(built-in, no file)* | Skips animation completely and immediately rolls and delivers the full opening (`reward-count` + `guaranteed` + `bonus-chances`). |
| `open-chest` | `OPEN_CHEST` | Opens a `Lidded` chest/barrel block state (reference-counted), floats a non-pickupable reward item upward above the crate, optionally displays an early reward hologram, and awards after `open-duration-ticks`. Keeps dynamic/lucky blocks intact until complete. |
| `roulette` | `ROULETTE` | 27-slot GUI where center slot 13 cycles rolled rewards while border glass panes randomize, decelerating every `steps-per-speed` steps until `final-tick-length`. |
| `csgo` | `CSGO` | 27-slot GUI with a 9-item horizontal reel scrolling across row 2 (slots 9–17) between top/bottom winner indicators (slots 4 and 22), decelerating onto center slot 13. |
| `slot-machine` | `SLOT_MACHINE` | 27-slot GUI with 3 vertical reels (columns 2, 4, and 6) that lock sequentially (`reel-steps + idx * reel-stagger`). Awards 3 rolled rewards when `opening.reward-count >= 3`, otherwise aligns 1 winning reward across all 3 reels. |
| `match` | `MATCH` | Interactive scratch-card grid pre-populated with `match-count` copies of the winner and `match-count - 1` copies of decoy rewards; the player clicks tiles until matching the winner `match-count` times. |
| `choose` | `CHOOSE` | Interactive pick-your-own GUI displaying all currently obtainable rollable rewards (auto-paginated at 45 per page when a crate has >54 rewards) for `opening.reward-count` picks. |
| `menu` | `MENU` | Instant reveal chest (`rows * 9`) placing `min-rewards..max-rewards` rolled rewards in random slots, auto-closing after 60 ticks. |
| `enclose` | `ENCLOSE` | Fills all `rows * 9` slots with rolled rewards and eliminates random slots with `fill-material` every `update-ticks` until `reward-amount` slots remain and are won. |
| `discover` | `DISCOVER` | Interactive mystery-chest grid where the player selects `min-rewards..max-rewards` chests, then clicks each selected chest to reveal and win its reward (unpicked covers stay visible). |
| `discover-eula` | `DISCOVER_EULA` | Same interactive flow as `discover`, except unpicked chests clear to air once selection completes. |
| `starburst` | `STAGES` | Shipped 3-stage custom grid starter animation (27 slots, magenta/gray panes, repeats stage 1 twelve times, awards `R1` at slot `2,5`). |

> [!TIP]
> On startup, when `animations.write-defaults: true`, XaliCrates seeds any missing files among the 11 shipped animations into `plugins/XaliCrates/animations/`. Existing files are never overwritten. Restore any default file at any time with `/xalicrates animations reset [animation]` (previous files are backed up as `<id>.yml.bak`).

---

## Customizing Procedural Presets (`animations/<id>.yml`)

Any file in `plugins/XaliCrates/animations/<id>.yml` can configure a procedural engine by setting `type` and its matching config section (any omitted fields inherit defaults from `config.yml` `animations.*`):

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

### Procedural Engine Default Settings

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
| `discover` | *(used for both `DISCOVER` and `DISCOVER_EULA`)* `tick-sound: (entity.item.pickup, 0.5, 1.5)`, `click-sound: (block.tripwire.click_on, 0.5, 1.2)`, `uncover-sound: (entity.player.levelup, 0.5, 1.2)`, `rows: 3`, `min-rewards: 1`, `max-rewards: 4`, `show-slot-count: true`, `cover-material: chest`, `cover-name: "&aReward #%number%"`, `cover-lore: "&7You have &f%remaining% &7picks left."`, `picked-material: lime_stained_glass`, `picked-name: "&aPicked! Uncover all to unlock"`, `unlock-name: "&aClick to reveal your reward!"` |

---

## Stage-Based Custom Grid Animations (`type: STAGES`)

Stage-based animations let you draw frame-by-frame 9-column inventory grids, interactive pick/reveal phases, looping stages, sounds, potion effects, and totem animations — visually in the [web editor](Web-Editor-and-Migration) or in YAML.

### Root `STAGES` Fields

| Key | Default | Description |
|---|---|---|
| `type` | `STAGES` | Must be `STAGES` for grid animations. |
| `inventory-title` | `null` | Optional animation-wide title overriding `crate.opening.inventory-title`. |
| `inventory-size` | `27` | Chest size (`9..54`, multiple of 9). |
| `default-frame-ticks` | `4` (`1..1200`) | Default duration per stage when `stay-ticks: 0`. |
| `auto-close-ticks` | `60` (`0..1200`) | Ticks before closing after the final stage. |
| `min-select` | `4` (`1..54`) | Number of `RS` slots the player must pick in interactive selection stages. |
| `symbols` | *(see table below)* | Symbol tokens used inside `grid` rows. |
| `fillers` | `{"F": gray_stained_glass_pane}` | Map of custom symbol tokens to `AnimationItem` definitions (`material`, `name`, `lore`, `glow`, `amount-from-slot`, `custom-model-data`, `item-model`). |
| `closed-select-item` / `selected-item` / `opened-selected-item` / `unselected-item` / `reveal-item` / `next-stage-item` | *(built-in defaults)* | Custom items for interactive selection and reveal phases. `opened-selected-item` supports `reveal-instantly` and `by-rarity` overrides. |
| `stages` | `[]` | Ordered list of `AnimationStage` frames. |
| `sounds` | `stage: ui.button.click`, `click: entity.bat.takeoff`, `end: null` | Default stage, click, and completion sounds. |
| `end-effects` | `particles: []` | Particles played when the animation ends. |

### Default Grid Symbols (`symbols`)

| Key | Default Token | Meaning |
|---|---|---|
| `air` | `A` | Empty slot. |
| `random-reward` | `R` | Random display reward item (re-rolled each frame). |
| `reward-symbols` | `["R1"]` | Named persistent rolled reward slots (`R1`, `R2`, ...) retained until cleared by `reset-rewards`. |
| `random-filler` | `RF` | Random filler from `fillers`. |
| `select-reward` | `RS` | Interactive mystery slot the player clicks to select (`min-select`). |
| `open-selected-reward` | `OS` | Selected slot ready to be opened. |
| `reveal-reward` | `RR` | Click-to-reveal reward slot. |
| `selected-reveal-reward` | `SR` | Reveals rewards inside previously selected slots. |
| `next-stage` | `NS` | Clickable button advancing to the next stage. |

### Stage Properties (`stages[]`)

| Key | Default | Description |
|---|---|---|
| `inventory-title` | `null` | Per-stage title updated **in place** without resetting the player's cursor. |
| `grid` | `[]` | List of comma-separated rows, each with 9 symbols (e.g. `"F,F,F,F,R1,F,F,F,F"`). |
| `repeat-stage` | `0` | 1-based stage index to repeat instead of supplying a new grid. |
| `repeat-times` | `0` | How many times to repeat `repeat-stage`. |
| `stay-ticks` | `0` | Ticks to display this stage (`0` uses `default-frame-ticks`; `-1` waits for player interaction). |
| `reset-rewards` | `[]` | Reward symbols (e.g. `["R1"]`) to re-roll at the start of this stage. |
| `reward-slots` | `[]` | Winning slots in `"row,col"` 1-based format (e.g. `["2,5"]` for row 2, column 5). |
| `sound` | `null` | Optional `SoundConfig` overriding `sounds.stage` for this stage. |
| `potion-effects` | `[]` | Temporary potion effects applied to the player during this stage. |
| `inventory-change` | `NONE` | `NONE`, `CLOSE`, or `OPEN`. |
| `totem-effect` | `false` | Plays a totem-of-undying visual effect on the player. |

### Dynamic In-Place Inventory Titles

Inventory titles are resolved in strict precedence order:

```text
repeatTitleOverride -> stage.inventory-title -> animation.inventory-title -> crate.opening.inventory-title
```

Titles update in place (via `ClientboundOpenScreenPacket` + `sendAllDataToRemote()`) so the player's cursor never jumps to the center of the screen. They support `&` / `&#rrggbb` / MiniMessage colors, Nexo and ItemsAdder glyphs (`<shift:N>`, font images), PlaceholderAPI, built-in `{player_...}` placeholders, and `%crate%`, `%cratename%`, `%crate_id%`, `%player%`, `%name%`, `%stage%`, and `%stages%`.

---

## Opening Effects, Rarity Tiers, and Ambient Effects

### `effects` and `tiers`

Every crate defines default `effects:` plus optional rarity-specific overrides under `tiers.<rarity>:` (matched against each winning reward's `rarity:` field):

```yaml
effects:
  actions:
    - type: PRE_BROADCAST
      value: "&d%player% &7is opening a &f%crate%&7..."
    - type: MESSAGE
      value: "&aYou won &f{reward} &7({rarity}&7, {chance}% chance)!"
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
    override-defaults: true # When true (default), replaces crate-level effects instead of merging
    actions:
      - type: BROADCAST
        value: "&d&lMYTHIC! &f%player% &7won &d{reward} &7from &f%crate%&7!"
      - type: TITLE
        value: "&d&lMYTHIC WIN!"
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

### Supported `CrateActionType` Values

| Type | When It Runs | Behavior |
|---|---|---|
| `PRE_BROADCAST` | Before animation starts (`PRE_OPEN`) | Broadcasts to the server (suppressed when opening with `-s`/`-silent`). |
| `MESSAGE` | On reward win (`OPEN`) | Sends a chat message to the opening player. |
| `BROADCAST` | On reward win (`OPEN`) | Broadcasts to all online players (suppressed when `-s`/`-silent`). |
| `ACTIONBAR` | On reward win (`OPEN`) | Displays an action bar message to the player. |
| `TITLE` / `SUBTITLE` | On reward win (`OPEN`) | Displays a title/subtitle using `crates.title-fade-in`, `title-stay`, and `title-fade-out`. |
| `COMMAND` | On reward win (`OPEN`) | Runs a console command. |
| `PLAYER_COMMAND` | On reward win (`OPEN`) | Runs a command as the opening player. |

### Ambient Effects (`ambient`)

Placed crates tick continuous ambient effects around their block/furniture location for players within `particles.view-distance` (every `particles.tick-interval` ticks):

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

Supported `ParticleAnimation` shapes: `NONE`, `CIRCLE`, `SPIRAL`, `DOUBLE_SPIRAL`, `GROWING_SPIRAL`, `TILTED_RINGS`, and `OFFSET_TILTED_RINGS`.

---

## Extension Animation Presets (`type: EXTENSION`)

Custom animations registered by a code extension (or another plugin via `XaliCratesApi.registerAnimation`) can be referenced either:
1. Directly on a crate via `opening.animation: "namespace:name"` with `opening.animation-settings: {}`, or
2. As a reusable preset file in `plugins/XaliCrates/animations/<preset>.yml`:

```yaml
type: EXTENSION
extension: "cinematic:meteor"
inventory-title: "&8&l> &d%crate%"
settings:
  height: "14"
  duration-ticks: "50"
```

Any keys set in a crate's `opening.animation-settings` merge on top of the preset's `settings`, letting multiple crates share one preset with per-crate overrides. See [Extensions](Extensions) to build your own animations and effects.
