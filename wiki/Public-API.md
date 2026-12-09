# XaliCrates Public API

`crates/api` (`net.xalitoria.crates`) exposes only JDK and Bukkit types via Bukkit's `ServicesManager`.

```kotlin
val crates = XaliCratesApi.find() ?: return

// Grant virtual keys asynchronously
crates.giveVirtualKeys(player.uniqueId, "vote", 2).thenAccept { newBalance ->
    // updated balance
}

// Issue serialized physical keys (overflow converts according to config)
crates.givePhysicalKeys(player, "rare", 1)

// Open a crate programmatically
crates.openCrate(player, "rare", force = false, skipAnimation = false)

// Register custom animations, effects, ambient effects, or behaviors from another plugin
crates.registerAnimation(myPlugin, "meteor") { ctx ->
    object : CrateAnimationSession() {
        override fun start() {
            val won = ctx.rollReward()
            // Run world-space 3D Display entities, beams, bossbars, or guarded GUIs, then complete:
            ctx.complete(if (won != null) listOf(won.id) else emptyList())
        }
        override fun keepsPlacedBlockUntilComplete(): Boolean = true
    }
}
```

## Code Extensions (`plugins/XaliCrates/extensions/*.jar`)

Drop a jar containing a subclass of `CrateExtension` (or Kotlin `object`) into `plugins/XaliCrates/extensions/` — compiled with `xali-crates-api` and Paper/Folia as `compileOnly`, never shading either or the Kotlin runtime:

```kotlin
class CinematicExtension : CrateExtension() {
    override val identifier = "cinematic"
    override val author = "YourName"
    override val version = "1.0.0"

    override fun register(context: CrateExtensionContext) {
        context.registerAnimation("meteor") { ctx -> MeteorSession(ctx) }
        context.registerEffect("beam") { ctx -> /* play custom open/pre-open effect */ }
        context.registerAmbientEffect("halo") { ctx -> /* tick placed-crate world effect */ }
        context.registerBehavior("pity", PityBehavior())
        context.registerListener(MyListener())
    }
}
```

Use registered hooks directly in YAML:
- `opening.animation: "cinematic:meteor"` (with optional `opening.animation-settings: {}`), or as a reusable preset in `animations/<id>.yml` with `type: EXTENSION`, `extension: "cinematic:meteor"`, and `settings: {}`.
- `effects.custom` / `tiers.<rarity>.custom` (`phase: OPEN` or `PRE_OPEN`) and `ambient.custom`.
- `behaviors:` on any crate.

Manage extensions in-game via `/xalicrates extensions [list|info <id>|reload]`.

## Events

- `CratePreOpenEvent` (cancellable; override `animation`, `skipAnimation`, `silent`, `cancelMessage`)
- `KeyUseEvent` (cancellable; exposes `keyCrateId` and `amount`)
- `CrateAnimationStartEvent` (override `animationId` or `skipAnimation`)
- `CrateRewardRollEvent` (inspect `initialRewards`, mutate `getRewardIds()` / `setRewardIds()`)
- `CrateRerollEvent` (cancellable; adjust `cost`)
- `CrateRewardDeliverEvent` (cancellable; `suppressItems`, `suppressCommands`)
- `CrateEffectsPlayEvent` (cancellable; `preOpen`, toggle `silent`)
- `CrateOpenEvent` (includes location, `placedCrate`, `silent`, `deferred`)
- `KeyGiveEvent` / `KeyTakeEvent`
- `CratePlaceEvent` (cancellable; adjust `expiresAt`)
- `CrateRemoveEvent` (`CrateRemoveReason`)
- `CratePreviewOpenEvent` (cancellable)
- `LuckyChestSpawnEvent` (cancellable)
- `CrateReloadEvent`
