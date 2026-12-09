package mc.xalitoria.crates.paper.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Inventory visibility change triggered by an animation stage. */
enum class StageInventoryChange {
    NONE,
    CLOSE,
    OPEN,
}

/**
 * Execution engine used by an animation file in `plugins/XaliCrates/animations/<id>.yml`.
 *
 * `STAGES` runs the custom 9xN stage-grid engine; `EXTENSION` delegates to a code animation registered by a
 * `CrateExtension` or plugin (`extension: "<namespace>:<name>"`); the remaining values run the matching provided
 * procedural animation using the settings in the same file (falling back to `config.yml` `animations.*`).
 */
@Serializable
enum class AnimationType {
    STAGES,
    OPEN_CHEST,
    ROULETTE,
    CSGO,
    SLOT_MACHINE,
    MATCH,
    CHOOSE,
    MENU,
    ENCLOSE,
    DISCOVER,
    DISCOVER_EULA,
    EXTENSION,
}

/** Settings for the `open-chest` world animation. */
@Serializable
data class OpenChestConfig(
    /** Ticks the crate lid stays open while floating rewards rise above the block. */
    @SerialName("open-duration-ticks")
    @Within(1, 1200)
    val openDurationTicks: Int = 60,
    /** When true, displays the reward hologram before the chest closes. */
    @SerialName("early-reward-hologram")
    val earlyRewardHologram: Boolean = true,
    /** Delay in ticks before showing the early reward hologram. */
    @SerialName("reward-hologram-delay-ticks")
    @Within(0, 1200)
    val rewardHologramDelayTicks: Int = 0,
    /** When true, plays opening effects as soon as the chest opens rather than at the end. */
    @SerialName("early-open-effects")
    val earlyOpenEffects: Boolean = false,
)

/** Settings for the `roulette` inventory animation. */
@Serializable
data class RouletteConfig(
    /** Sound played on every roulette step. */
    @SerialName("tick-sound")
    val tickSound: SoundConfig = SoundConfig("block.iron_door.close", 0.5f, 1.5f),
    /** Starting tick interval between reward swaps. */
    @SerialName("tile-update-ticks")
    @Within(1, 200)
    val tileUpdateTicks: Int = 2,
    /** Number of ticks played at each speed tier before slowing down by 1 tick. */
    @SerialName("steps-per-speed")
    @Within(1, 200)
    val stepsPerSpeed: Int = 3,
    /** Stopping tick interval: the roulette lands when delay reaches this value. */
    @SerialName("final-tick-length")
    @Within(2, 200)
    val finalTickLength: Int = 11,
    /** Filler glass/block materials randomly cycled around the center slot. */
    @SerialName("filler-blocks")
    val fillerBlocks: List<String> = ["black_stained_glass_pane", "white_stained_glass_pane", "gray_stained_glass_pane"],
)

/** Settings for the `csgo` horizontal scroll animation. */
@Serializable
data class CsgoConfig(
    /** Sound played on every reel shift. */
    @SerialName("tick-sound")
    val tickSound: SoundConfig = SoundConfig("block.chest.locked", 0.5f, 1.5f),
    /** Material placed in slots 4 and 22 pointing at the winning center slot. */
    @SerialName("indicator-material")
    val indicatorMaterial: String = "redstone_torch",
    /** Starting tick interval between reel shifts. */
    @SerialName("tile-update-ticks")
    @Within(1, 200)
    val tileUpdateTicks: Int = 2,
    /** Number of shifts played at each speed tier before slowing down by 1 tick. */
    @SerialName("steps-per-speed")
    @Within(1, 200)
    val stepsPerSpeed: Int = 3,
    /** Stopping tick interval: the reel lands when delay reaches this value. */
    @SerialName("final-tick-length")
    @Within(2, 200)
    val finalTickLength: Int = 11,
    /** Ticks to keep the inventory open after landing before auto-closing. */
    @SerialName("close-delay-ticks")
    @Within(0, 1200)
    val closeDelayTicks: Int = 40,
    /** Filler materials cycled across rows 1 and 3. */
    @SerialName("filler-blocks")
    val fillerBlocks: List<String> = ["black_stained_glass_pane", "white_stained_glass_pane", "gray_stained_glass_pane"],
)

/** Settings for the `slot-machine` 3-reel vertical spinner animation. */
@Serializable
data class SlotMachineConfig(
    /** Sound played while the reels spin. */
    @SerialName("tick-sound")
    val tickSound: SoundConfig = SoundConfig("block.note_block.hat", 0.5f, 1.5f),
    /** Sound played when each reel locks in place. */
    @SerialName("stop-sound")
    val stopSound: SoundConfig = SoundConfig("entity.experience_orb.pickup", 0.8f, 1.2f),
    /** Indicator material marking the winning middle row. */
    @SerialName("indicator-material")
    val indicatorMaterial: String = "gold_nugget",
    /** Ticks between vertical reel shifts. */
    @SerialName("spin-ticks")
    @Within(1, 200)
    val spinTicks: Int = 2,
    /** Number of shifts before the first reel stops. */
    @SerialName("reel-steps")
    @Within(1, 200)
    val reelSteps: Int = 12,
    /** Additional shifts between consecutive reels locking in. */
    @SerialName("reel-stagger")
    @Within(1, 200)
    val reelStagger: Int = 6,
    /** Ticks to keep the inventory open after all reels lock in. */
    @SerialName("close-delay-ticks")
    @Within(0, 1200)
    val closeDelayTicks: Int = 40,
    /** Filler materials drawn around the three reels. */
    @SerialName("filler-blocks")
    val fillerBlocks: List<String> = ["black_stained_glass_pane", "gray_stained_glass_pane"],
)

/** Settings for the `match` interactive scratch-card tile-matching animation. */
@Serializable
data class MatchConfig(
    /** Number of inventory rows (1 to 6). */
    @Within(1, 6)
    val rows: Int = 3,
    /** How many matching tiles a player must uncover to win that reward. */
    @SerialName("match-count")
    @Within(2, 9)
    val matchCount: Int = 3,
    /** Material used for unrevealed scratch tiles. */
    @SerialName("cover-material")
    val coverMaterial: String = "ender_chest",
    /** Display name for unrevealed scratch tiles (`%number%` is the 1-based slot). */
    @SerialName("cover-name")
    val coverName: String = "&dMystery Tile #%number%",
    /** Lore line for unrevealed scratch tiles (`%needed%` is `match-count`). */
    @SerialName("cover-lore")
    val coverLore: String = "&7Click to reveal — match &f%needed% &7to win!",
    /** Sound played when uncovering a tile. */
    @SerialName("click-sound")
    val clickSound: SoundConfig = SoundConfig("block.tripwire.click_on", 0.6f, 1.3f),
    /** Sound played when a match is completed. */
    @SerialName("win-sound")
    val winSound: SoundConfig = SoundConfig("entity.player.levelup", 1.0f, 1.2f),
    /** Ticks to keep the inventory open after matching before auto-closing. */
    @SerialName("close-delay-ticks")
    @Within(0, 1200)
    val closeDelayTicks: Int = 40,
    /** Filler materials for non-tile slots. */
    @SerialName("filler-blocks")
    val fillerBlocks: List<String> = ["black_stained_glass_pane", "gray_stained_glass_pane"],
)

/** Settings for the `choose` pick-your-own reward GUI animation. */
@Serializable
data class ChooseConfig(
    /** Sound played when the player picks their reward. */
    @SerialName("pick-sound")
    val pickSound: SoundConfig = SoundConfig("entity.player.levelup", 0.8f, 1.3f),
    /** Lore hint appended to each selectable reward item. */
    @SerialName("hint-lore")
    val hintLore: String = "&aClick to choose this reward!",
    /** Filler material for empty slots around the selectable rewards. */
    @SerialName("filler-material")
    val fillerMaterial: String = "gray_stained_glass_pane",
)

/** Settings for the `menu` instant reward-reveal grid animation. */
@Serializable
data class MenuAnimConfig(
    /** Number of inventory rows (1 to 6). */
    @Within(1, 6)
    val rows: Int = 3,
    /** Minimum number of rewards revealed in the chest. */
    @SerialName("min-rewards")
    @Within(1, 54)
    val minRewards: Int = 1,
    /** Maximum number of rewards revealed in the chest. */
    @SerialName("max-rewards")
    @Within(1, 54)
    val maxRewards: Int = 5,
)

/** Settings for the `enclose` closing-border animation. */
@Serializable
data class EncloseConfig(
    /** Sound played as each slot is enclosed. */
    @SerialName("tick-sound")
    val tickSound: SoundConfig = SoundConfig("entity.player.levelup", 0.5f, 1.5f),
    /** Material that fills eliminated slots. */
    @SerialName("fill-material")
    val fillMaterial: String = "magenta_stained_glass_pane",
    /** Number of final reward slots left remaining at the end. */
    @SerialName("reward-amount")
    @Within(1, 54)
    val rewardAmount: Int = 1,
    /** Ticks between enclosing consecutive slots. */
    @SerialName("update-ticks")
    @Within(1, 200)
    val updateTicks: Int = 2,
    /** Number of inventory rows (1 to 6). */
    @Within(1, 6)
    val rows: Int = 3,
)

/** Settings for the `discover` and `discover-eula` reveal-grid animations. */
@Serializable
data class DiscoverConfig(
    /** Sound played on step ticks. */
    @SerialName("tick-sound")
    val tickSound: SoundConfig = SoundConfig("entity.item.pickup", 0.5f, 1.5f),
    /** Sound played when selecting a mystery chest. */
    @SerialName("click-sound")
    val clickSound: SoundConfig = SoundConfig("block.tripwire.click_on", 0.5f, 1.2f),
    /** Sound played when uncovering a selected reward. */
    @SerialName("uncover-sound")
    val uncoverSound: SoundConfig = SoundConfig("entity.player.levelup", 0.5f, 1.2f),
    /** Number of inventory rows (1 to 6). */
    @Within(1, 6)
    val rows: Int = 3,
    /** Minimum number of mystery slots the player picks. */
    @SerialName("min-rewards")
    @Within(1, 54)
    val minRewards: Int = 1,
    /** Maximum number of mystery slots the player picks. */
    @SerialName("max-rewards")
    @Within(1, 54)
    val maxRewards: Int = 4,
    /** When true, sets each cover item's stack size to its 1-based slot number. */
    @SerialName("show-slot-count")
    val showSlotCount: Boolean = true,
    /** Material for unselected mystery slots. */
    @SerialName("cover-material")
    val coverMaterial: String = "chest",
    /** Display name for unselected mystery slots (`%number%` is the 1-based slot). */
    @SerialName("cover-name")
    val coverName: String = "&aReward #%number%",
    /** Lore line for unselected mystery slots (`%remaining%` is picks left). */
    @SerialName("cover-lore")
    val coverLore: String = "&7You have &f%remaining% &7picks left.",
    /** Material shown on picked slots before reveal. */
    @SerialName("picked-material")
    val pickedMaterial: String = "lime_stained_glass",
    /** Display name while selecting more slots. */
    @SerialName("picked-name")
    val pickedName: String = "&aPicked! Uncover all to unlock",
    /** Display name once all picks are made and ready to click to reveal. */
    @SerialName("unlock-name")
    val unlockName: String = "&aClick to reveal your reward!",
)

/** One item used as a filler or interactive button inside a custom stage-based animation. */
@Serializable
data class AnimationItem(
    /** Material key (e.g. `gray_stained_glass_pane`, `chest`, `ender_chest`). */
    val material: String = "gray_stained_glass_pane",
    /** Optional display name. */
    val name: String = " ",
    /** Optional lore lines. */
    val lore: List<String> = [],
    /** Adds an enchantment glint. */
    val glow: Boolean = false,
    /** When true, sets the stack size to the slot number (1-indexed), useful for numbered mystery chests. */
    @SerialName("amount-from-slot")
    val amountFromSlot: Boolean = false,
    /** Optional custom model data integer. */
    @SerialName("custom-model-data")
    @Within(0, Int.MAX_VALUE.toLong())
    val customModelData: Int = 0,
    /** Optional resource pack item model key. */
    @SerialName("item-model")
    val itemModel: String? = null,
)

/** Configuration for the `open-selected-reward` reveal stage in pick-a-chest animations. */
@Serializable
data class OpenedSelectedItemConfig(
    /** When true, selected slots immediately show the won reward without needing a click to reveal. */
    @SerialName("reveal-instantly")
    val revealInstantly: Boolean = false,
    /** Default mystery item shown before clicking to reveal (when `reveal-instantly` is false and rarity isn't matched). */
    val item: AnimationItem = AnimationItem(material = "white_stained_glass_pane", name = "&f&l???"),
    /** Optional per-rarity reveal items (keyed by reward rarity, e.g. `common`, `rare`, `legendary`). */
    @SerialName("by-rarity")
    val byRarity: Map<String, AnimationItem> = emptyMap(),
)

/** Replacement item for slots that the player did NOT select during a selection stage. */
@Serializable
data class UnselectedItemConfig(
    /** Use a random filler item from `fillers`. */
    @SerialName("random-filler")
    val randomFiller: Boolean = false,
    /** Specific filler symbol from `fillers` (overrides `item` when set). */
    val filler: String? = null,
    /** Explicit item shown in unselected slots (default AIR). */
    val item: AnimationItem = AnimationItem(material = "air", name = ""),
)

/** Symbols used inside stage grids to place dynamic rewards, fillers and interactive controls. */
@Serializable
data class AnimationSymbols(
    /** Empty slot symbol. */
    val air: String = "A",
    /** Replaced with a freshly rolled random reward on every frame. */
    @SerialName("random-reward")
    val randomReward: String = "R",
    /** Persistent reward symbols (e.g. `R1`, `R2`) that keep the same rolled reward until listed in `reset-rewards`. */
    @SerialName("reward-symbols")
    val rewardSymbols: List<String> = ["R1"],
    /** Replaced with a random entry from `fillers`. */
    @SerialName("random-filler")
    val randomFiller: String = "RF",
    /** Clickable mystery chest symbol; once `min-select` are picked, advances to the next stage. */
    @SerialName("select-reward")
    val selectReward: String = "RS",
    /** Displays the player's selected mystery slots for reveal or instant award. */
    @SerialName("open-selected-reward")
    val openSelectedReward: String = "OS",
    /** Clickable symbol that uncovers a random reward into the pool for `selected-reveal-reward`. */
    @SerialName("reveal-reward")
    val revealReward: String = "RR",
    /** Displays rewards uncovered via `reveal-reward` in arbitrary positions. */
    @SerialName("selected-reveal-reward")
    val selectedRevealReward: String = "SR",
    /** Clickable button that advances to the next stage (pair with `stay-ticks: -1`). */
    @SerialName("next-stage")
    val nextStage: String = "NS",
)

/** One stage (frame or loop) in a custom inventory animation. */
@Serializable
data class AnimationStage(
    /** Optional inventory title for this stage (null inherits the animation or crate title). Updated in place without resetting the player's cursor. Supports colors, MiniMessage, Nexo/ItemsAdder glyphs, PlaceholderAPI, and `%crate%`, `%player%`, `%stage%`, `%stages%`. */
    @SerialName("inventory-title")
    val inventoryTitle: String? = null,
    /** Rows of comma-separated symbols (9 columns per row, e.g. `"F,F,F,R1,R,R1,F,F,F"`). Omit when repeating another stage. */
    val grid: List<String> = [],
    /** 1-based stage index to repeat (`0` means do not repeat another stage). */
    @SerialName("repeat-stage")
    @Within(0, 500)
    val repeatStage: Int = 0,
    /** How many times to play `repeat-stage`. */
    @SerialName("repeat-times")
    @Within(0, 500)
    val repeatTimes: Int = 0,
    /** Ticks this stage stays active (`0` uses `default-frame-ticks`, `-1` waits indefinitely for player interaction). */
    @SerialName("stay-ticks")
    @Within(-1, 12000)
    val stayTicks: Int = 0,
    /** Persistent reward symbols to re-roll when entering this stage. */
    @SerialName("reset-rewards")
    val resetRewards: List<String> = [],
    /** Winning slot coordinates as `"row,col"` (1-based) awarded when the animation completes on this stage. */
    @SerialName("reward-slots")
    val rewardSlots: List<String> = [],
    /** Optional sound overriding `sounds.stage`. */
    val sound: SoundConfig? = null,
    /** Optional potion effects applied to the viewer on this stage. */
    @SerialName("potion-effects")
    val potionEffects: List<PotionEffectSpec> = [],
    /** Temporarily close or reopen the animation inventory on this stage. */
    @SerialName("inventory-change")
    val inventoryChange: StageInventoryChange = StageInventoryChange.NONE,
    /** Plays the Totem of Undying visual effect on the viewer. */
    @SerialName("totem-effect")
    val totemEffect: Boolean = false,
)

/** Sounds played during a custom animation. */
@Serializable
data class AnimationSounds(
    /** Default sound played on every stage transition. */
    val stage: SoundConfig? = SoundConfig(sound = "ui.button.click", volume = 0.5f, pitch = 1.0f),
    /** Sound played when the player clicks an interactive slot. */
    val click: SoundConfig? = SoundConfig(sound = "entity.bat.takeoff", volume = 0.5f, pitch = 1.0f),
    /** Sound played when the animation ends. */
    val end: SoundConfig? = null,
)

/** Visual effects played when a custom animation completes. */
@Serializable
data class AnimationEndEffects(
    /** Particle bursts spawned at the player when the animation finishes. */
    val particles: List<ParticleConfig> = [],
)

/**
 * Root configuration of a crate animation (`plugins/XaliCrates/animations/<id>.yml`).
 *
 * Defaults to `type: STAGES` (custom 9xN stage grid); setting `type` to any provided procedural engine (`CSGO`, `ROULETTE`,
 * `SLOT_MACHINE`, `MATCH`, `CHOOSE`, `MENU`, `ENCLOSE`, `DISCOVER`, `DISCOVER_EULA`, `OPEN_CHEST`) runs that engine
 * with the matching settings block in this file.
 */
@Serializable
data class AnimationConfig(
    /** Execution engine: `STAGES` for a custom 9xN stage grid, `EXTENSION` for a code extension animation, or a provided procedural engine such as `CSGO`, `ROULETTE`, `DISCOVER`. */
    val type: AnimationType = AnimationType.STAGES,
    /** Optional default inventory title for this animation (null inherits the crate's `opening.inventory-title`). Supports colors, MiniMessage, Nexo/ItemsAdder glyphs, PlaceholderAPI, and `%crate%`, `%player%`, `%stage%`, `%stages%`. */
    @SerialName("inventory-title")
    val inventoryTitle: String? = null,
    /** Registered extension animation id (`namespace:name`, e.g. `cinematic:meteor_drop`) used when `type` is `EXTENSION`. */
    val extension: String? = null,
    /** Key-value settings passed to the extension animation when `type` is `EXTENSION`. */
    val settings: Map<String, String> = emptyMap(),
    /** Settings used when `type` is `OPEN_CHEST`. */
    @SerialName("open-chest")
    val openChest: OpenChestConfig? = null,
    /** Settings used when `type` is `ROULETTE`. */
    val roulette: RouletteConfig? = null,
    /** Settings used when `type` is `CSGO`. */
    val csgo: CsgoConfig? = null,
    /** Settings used when `type` is `SLOT_MACHINE`. */
    @SerialName("slot-machine")
    val slotMachine: SlotMachineConfig? = null,
    /** Settings used when `type` is `MATCH`. */
    val match: MatchConfig? = null,
    /** Settings used when `type` is `CHOOSE`. */
    val choose: ChooseConfig? = null,
    /** Settings used when `type` is `MENU`. */
    val menu: MenuAnimConfig? = null,
    /** Settings used when `type` is `ENCLOSE`. */
    val enclose: EncloseConfig? = null,
    /** Settings used when `type` is `DISCOVER` or `DISCOVER_EULA`. */
    val discover: DiscoverConfig? = null,
    /** Inventory size in slots (multiple of 9, from 9 to 54). */
    @SerialName("inventory-size")
    @Within(9, 54)
    val inventorySize: Int = 27,
    /** Default ticks each stage stays visible before advancing. */
    @SerialName("default-frame-ticks")
    @Within(1, 1200)
    val defaultFrameTicks: Int = 4,
    /** Ticks to keep the inventory open after the final stage before auto-closing. */
    @SerialName("auto-close-ticks")
    @Within(0, 1200)
    val autoCloseTicks: Int = 60,
    /** Minimum number of `select-reward` slots the player must pick before advancing. */
    @SerialName("min-select")
    @Within(1, 54)
    val minSelect: Int = 4,
    /** Symbol definitions used in `stages[].grid`. */
    val symbols: AnimationSymbols = AnimationSymbols(),
    /** Named filler items referenced by symbol in stage grids. */
    val fillers: Map<String, AnimationItem> = mapOf(
        "F" to AnimationItem(material = "gray_stained_glass_pane", name = " "),
    ),
    /** Unselected mystery chest item for `select-reward` slots. */
    @SerialName("closed-select-item")
    val closedSelectItem: AnimationItem = AnimationItem(
        material = "chest",
        name = "&6&l???",
        lore = ["&7Click to select this mystery chest."],
        amountFromSlot = true,
    ),
    /** Highlighted item shown after a player selects a `select-reward` slot. */
    @SerialName("selected-item")
    val selectedItem: AnimationItem = AnimationItem(
        material = "white_stained_glass_pane",
        name = "&f&lSelected",
        lore = ["&7You selected this mystery chest."],
        amountFromSlot = true,
    ),
    /** Reveal settings for `open-selected-reward` slots. */
    @SerialName("opened-selected-item")
    val openedSelectedItem: OpenedSelectedItemConfig = OpenedSelectedItemConfig(),
    /** Replacement for unselected `select-reward` slots after selection ends. */
    @SerialName("unselected-item")
    val unselectedItem: UnselectedItemConfig = UnselectedItemConfig(),
    /** Clickable item for `reveal-reward` slots. */
    @SerialName("reveal-item")
    val revealItem: AnimationItem = AnimationItem(
        material = "cyan_stained_glass_pane",
        name = "&bClick to reveal",
        glow = true,
    ),
    /** Clickable button for `next-stage` slots. */
    @SerialName("next-stage-item")
    val nextStageItem: AnimationItem = AnimationItem(
        material = "ender_chest",
        name = "&eContinue",
        glow = true,
    ),
    /** Ordered sequence of stages (1-indexed when referenced by `repeat-stage`). */
    val stages: List<AnimationStage> = [],
    /** Sound configuration for stages, clicks, and completion. */
    val sounds: AnimationSounds = AnimationSounds(),
    /** Particle effects played on animation completion. */
    @SerialName("end-effects")
    val endEffects: AnimationEndEffects = AnimationEndEffects(),
)
