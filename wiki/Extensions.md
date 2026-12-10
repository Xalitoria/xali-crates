# Extensions

XaliCrates loads standalone, hot-reloadable extension jars from `plugins/XaliCrates/extensions/*.jar`. Extensions require no `plugin.yml` or `paper-plugin.yml` and can register custom animations, opening/pre-open effects, ambient world effects, crate behaviors, and Bukkit listeners.

## Project Setup

Declare `net.xalitoria.crates:api:0.10.1` and Paper/Folia as `compileOnly`. Never shade `xali-crates-api`, Paper/Folia, or the Kotlin standard library.

**File:** `build.gradle.kts`
```kotlin
plugins {
    kotlin("jvm") version "2.4.21"
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("net.xalitoria.crates:api:0.10.1")
    compileOnly("dev.folia:folia-api:26.3.build.6-alpha") // or io.papermc.paper:paper-api
}
```

---

## Subclassing `CrateExtension`

Extend `net.xalitoria.crates.CrateExtension` with a public no-arg constructor (or a Kotlin `object` exposing public static `INSTANCE`):

```kotlin
package com.example.cinematic

import net.xalitoria.crates.CrateExtension
import net.xalitoria.crates.CrateExtensionContext

class CinematicExtension : CrateExtension() {
    override val identifier = "cinematic"
    override val author = "YourName"
    override val version = "1.0.0"

    override val requiredPlugins = listOf("PlaceholderAPI")
    override fun canRegister(): Boolean = true

    override fun register(context: CrateExtensionContext) {
        context.registerAnimation("meteor") { ctx -> MeteorAnimation(ctx) }
        context.registerEffect("beam") { ctx -> playBeam(ctx) }
        context.registerAmbientEffect("halo") { ctx -> tickHalo(ctx) }
        context.registerBehavior("pity", PityBehavior())
        context.registerListener(CinematicListener())
    }

    override fun onReload() {
        // Called during /xalicrates reload
    }

    override fun unregister() {
        // Clean up tasks, caches, or temporary state
    }
}
```

### Discovery and Lifecycle Rules

- **Discovery**: List the fully qualified class name(s) in `META-INF/services/net.xalitoria.crates.CrateExtension`, or omit the file to let XaliCrates scan top-level `.class` entries for concrete `CrateExtension` subclasses.
- **Identifier regex**: Must match `[a-z0-9][a-z0-9_-]*(?:\.[a-z0-9_-]+)*`. Duplicate identifiers across jars are rejected.
- **Namespacing**: Hooks registered via `CrateExtensionContext` become `<identifier>:<name>` (`<name>` allows lowercase letters, digits, `_`, `-`, `.`, `/`).
- **Data directory**: `context.dataFolder` points to `plugins/XaliCrates/extensions/<identifier>/`.
- **Plugin dependencies**: If a plugin in `requiredPlugins` is not enabled yet, the extension stays `Waiting` and registers automatically when that plugin enables. If the plugin later disables, the extension unregisters and returns to `Waiting`.
- **Class isolation**: Keep third-party plugin types out of the `CrateExtension` subclass's own fields and method signatures (place them in helper classes created inside `register()`) to prevent `NoClassDefFoundError` during `requiredPlugins` checks.

---

## Hook Implementations

### 1. Custom Animations (`CrateAnimationFactory` & `CrateAnimationSession`)

```kotlin
import net.xalitoria.crates.AnimationContext
import net.xalitoria.crates.CrateAnimationSession
import org.bukkit.Particle
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay

class MeteorAnimation(private val ctx: AnimationContext) : CrateAnimationSession() {
    private var display: ItemDisplay? = null

    override fun start() {
        val rewards = ctx.rollOpening()
        val primary = rewards.firstOrNull()
        val loc = ctx.getLocation().add(0.5, 2.0, 0.5)

        display = loc.world?.spawn(loc, ItemDisplay::class.java) { d ->
            d.setItemStack(primary?.let { ctx.getRewardItem(it.id) })
            d.billboard = Display.Billboard.CENTER
            ctx.tagTemporaryEntity(d)
        }

        ctx.player.scheduler.runDelayed(ctx.plugin, { _ ->
            if (!ctx.isFinished()) {
                loc.world?.spawnParticle(Particle.EXPLOSION, loc, 1)
                ctx.complete(rewards.map { it.id })
            }
        }, null, 40L)
    }

    override fun keepsPlacedBlockUntilComplete(): Boolean = true

    override fun onFinish(immediate: Boolean, deferred: Boolean) {
        display?.takeIf { it.isValid }?.remove()
        display = null
    }
}
```

Key `AnimationContext` methods:
- **Rolling**: `rollReward()`, `rollReward(excludeIds)`, `rollOpening()`, `getEligibleRewards()`, `getRewardItem(rewardId)`.
- **Guarded GUIs**: `createGuardedInventory(size, title)`, `markGuiItem(item)`, `updateInventoryTitle(title)` (in-place update), plus session callbacks `onInventoryClick(slot)` and `onInventoryClose(player)` (return `true` to allow closing/skipping).
- **Completion**: Call `complete(rewardIds)` or `completeWithRolled()` once done; guard delayed tasks with `isFinished()`; clean up entities and tasks in `onFinish(immediate, deferred)`.
- **Crash cleanup**: Call `tagTemporaryEntity(entity)` on every temporary entity so orphans are removed after a crash or restart.

### 2. Custom Effects (`CrateEffect`)

Triggered from `effects.custom` or `tiers.<rarity>.custom` (`PRE_OPEN` or `OPEN`):

```kotlin
context.registerEffect("beam") { ctx ->
    if (ctx.isSilent) return@registerEffect
    val loc = ctx.getLocation().add(0.5, 1.0, 0.5)
    val count = ctx.settings["count"]?.toIntOrNull() ?: 30
    loc.world?.spawnParticle(org.bukkit.Particle.FIREWORK, loc, count, 0.3, 1.0, 0.3, 0.08)
}
```

### 3. Ambient World Effects (`AmbientCrateEffect`)

Ticked on the placed crate's owning region thread every `particles.tick-interval` ticks:

```kotlin
context.registerAmbientEffect("halo") { ctx ->
    val radius = ctx.settings["radius"]?.toDoubleOrNull() ?: 1.1
    val angle = (ctx.step % 36) * (Math.PI / 18.0)
    val loc = ctx.getLocation().add(0.5 + Math.cos(angle) * radius, 1.3, 0.5 + Math.sin(angle) * radius)
    loc.world?.spawnParticle(org.bukkit.Particle.END_ROD, loc, 1, 0.0, 0.0, 0.0, 0.0)
}
```

### 4. Custom Crate Behaviors (`CrateBehavior`)

```kotlin
import net.xalitoria.crates.BehaviorCompleteContext
import net.xalitoria.crates.BehaviorOpenContext
import net.xalitoria.crates.BehaviorResult
import net.xalitoria.crates.BehaviorRollContext
import net.xalitoria.crates.CrateBehavior
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class PityBehavior : CrateBehavior() {
    private val misses = ConcurrentHashMap<UUID, Int>()

    override fun checkOpen(context: BehaviorOpenContext): BehaviorResult {
        val minLevel = context.settings["min-level"]?.toIntOrNull() ?: 0
        if (context.player.level < minLevel && !context.isForce) {
            return BehaviorResult.deny("&cLevel $minLevel is required to open this crate.")
        }
        return BehaviorResult.allow()
    }

    override fun modifyWeight(context: BehaviorRollContext): Double {
        val targetRarity = context.settings["target-rarity"] ?: return context.currentWeight
        if (!context.rarity.equals(targetRarity, ignoreCase = true)) return context.currentWeight
        val playerId = context.playerId ?: return context.currentWeight
        val threshold = context.settings["threshold"]?.toIntOrNull() ?: 25
        val count = misses[playerId] ?: 0
        return if (count >= threshold) context.currentWeight * 5.0 else context.currentWeight
    }

    override fun onOpenComplete(context: BehaviorCompleteContext) {
        val targetRarity = context.settings["target-rarity"] ?: return
        val wonTarget = context.rewards.any { it.rarity.equals(targetRarity, ignoreCase = true) }
        val id = context.player.uniqueId
        if (wonTarget) misses.remove(id) else misses.merge(id, context.openedCount, Int::plus)
    }
}
```

All `CrateBehavior` methods: `checkOpen`, `onInteract` (return `true` to consume click), `modifyWeight`, `onPreOpen`, `onRewardDeliver` (return `true` to replace default delivery), `onOpenComplete`, `onPlace`, `onRemove`.

---

## Wiring Extensions in YAML

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
opening:
  animation: "cinematic:meteor" # Or reference an animations/<preset>.yml (type: EXTENSION)
  animation-settings:
    height: "14"

effects:
  custom:
    - type: "cinematic:beam"
      phase: PRE_OPEN
      settings:
        count: "40"

ambient:
  custom:
    - type: "cinematic:halo"
      settings:
        radius: "1.2"

behaviors:
  - type: "cinematic:pity"
    settings:
      min-level: "10"
      target-rarity: "mythic"
      threshold: "25"
```

See [Extension Animation Presets](Animations-and-Effects#extension-animation-presets) for reusable animation presets and [Public API](Public-API) for registering hooks from a standard Bukkit plugin.

---

## Managing Extensions In-Game

Requires `xalicrates.admin`:

| Command | Action |
|---|---|
| `/xalicrates extensions` or `/xalicrates extensions list` | Lists extension jars with state (`Registered`, `Waiting`, `Skipped`, `Failed`) and load errors. |
| `/xalicrates extensions info <id>` | Displays version, author, state, and registered animations, effects, ambient effects, and behaviors. |
| `/xalicrates extensions reload` | Unregisters all extensions, closes old classloaders, rescans `plugins/XaliCrates/extensions/*.jar`, and registers fresh without restarting. |
