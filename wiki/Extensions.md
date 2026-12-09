# Extensions

XaliCrates supports standalone hot-reloadable code extensions placed in `plugins/XaliCrates/extensions/*.jar` — using the same architecture as XaliMenu extensions. Extensions require **no `plugin.yml` or `paper-plugin.yml`**, can depend on other plugins cleanly, and register custom animations, opening/pre-open effects, ambient world effects, crate behaviors, and Bukkit event listeners.

## Project Setup

Compile against `net.xalitoria.crates:api:0.10.1` and Paper/Folia as `compileOnly`. **Never shade** `xali-crates-api`, Paper/Folia, or the Kotlin runtime (Paper/XaliCrates provides them on the parent classloader).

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

Create a subclass of `net.xalitoria.crates.CrateExtension` (with a public no-arg constructor, or a Kotlin `object` with public static `INSTANCE`):

```kotlin
package com.example.cinematic

import net.xalitoria.crates.CrateExtension
import net.xalitoria.crates.CrateExtensionContext

class CinematicExtension : CrateExtension() {
    override val identifier = "cinematic"
    override val author = "YourName"
    override val version = "1.0.0"

    // Optional: wait until these Bukkit plugins are enabled before calling register()
    override val requiredPlugins = listOf("PlaceholderAPI")

    // Optional: extra runtime gate checked before register()
    override fun canRegister(): Boolean = true

    override fun register(context: CrateExtensionContext) {
        context.registerAnimation("meteor") { ctx -> MeteorAnimation(ctx) }
        context.registerEffect("beam") { ctx -> playBeam(ctx) }
        context.registerAmbientEffect("halo") { ctx -> tickHalo(ctx) }
        context.registerBehavior("pity", PityBehavior(context))
        context.registerListener(CinematicListener())
    }

    override fun onReload() {
        // Called during /xalicrates reload
    }

    override fun unregister() {
        // Clean up tasks, caches, or temporary resources when unloaded/reloaded
    }
}
```

### Discovery and Naming Rules

- **Discovery**: Place the fully qualified class name(s) in `META-INF/services/net.xalitoria.crates.CrateExtension`, or omit the service file and XaliCrates automatically scans top-level `.class` entries in the jar for concrete `CrateExtension` subclasses.
- **Identifier regex**: Must match `[a-z0-9][a-z0-9_-]*(?:\.[a-z0-9_-]+)*` (lowercase letters, digits, `_`, `-`, `.`). Duplicate identifiers across jars are rejected.
- **Registration namespacing**: Every hook registered on `CrateExtensionContext` is automatically namespaced as `<identifier>:<name>` (where `<name>` uses lowercase letters, digits, `_`, `-`, `.`, `/`).
- **Data folder**: `context.dataFolder` points to `plugins/XaliCrates/extensions/<identifier>/`.
- **Plugin dependency lifecycle**: If a plugin listed in `requiredPlugins` is not yet enabled, the extension stays in `Waiting` state and registers automatically when that plugin enables. If a required plugin disables later, the extension cleanly unregisters and returns to `Waiting`.
- **Third-party plugin classes**: Keep classes from an optional or required third-party plugin **out** of your `CrateExtension` subclass's own fields and method signatures (put them in helper classes created inside `register()`) so `NoClassDefFoundError` never occurs while checking `requiredPlugins`.

---

## Building Each Hook Type

### 1. Custom Animations (`CrateAnimationFactory` & `CrateAnimationSession`)

Go beyond chest inventories with 3D `Display` entities, particle beams, bossbars, sound sequences, or guarded custom GUIs:

```kotlin
import net.xalitoria.crates.AnimationContext
import net.xalitoria.crates.CrateAnimationSession
import org.bukkit.Particle
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player

class MeteorAnimation(private val ctx: AnimationContext) : CrateAnimationSession() {
    private var display: ItemDisplay? = null

    override fun start() {
        val rewards = ctx.rollOpening() // Respects reward-count, guaranteed, bonus-chances, luck & win caps
        val primary = rewards.firstOrNull()
        val loc = ctx.getLocation().add(0.5, 2.0, 0.5)

        val entity = loc.world?.spawn(loc, ItemDisplay::class.java) { d ->
            d.setItemStack(primary?.let { ctx.getRewardItem(it.id) })
            d.billboard = Display.Billboard.CENTER
            ctx.tagTemporaryEntity(d) // Automatically cleaned up on crash/chunk-reload/restart
        }
        display = entity

        ctx.player.scheduler.runDelayed(ctx.plugin, { _ ->
            if (!ctx.isFinished()) {
                loc.world?.spawnParticle(Particle.EXPLOSION, loc, 1)
                ctx.complete(rewards.map { it.id })
            }
        }, null, 40L)
    }

    // Keep dynamic/lucky chest blocks in the world until the animation finishes
    override fun keepsPlacedBlockUntilComplete(): Boolean = true

    override fun onFinish(immediate: Boolean, deferred: Boolean) {
        display?.takeIf { it.isValid }?.remove()
        display = null
    }
}
```

Key `AnimationContext` helpers:
- Rolling: `rollReward()`, `rollReward(excludeIds)`, `rollOpening()`, `getEligibleRewards()`, `getRewardItem(rewardId)`.
- Guarded GUIs: `createGuardedInventory(size, title)`, `markGuiItem(item)`, `updateInventoryTitle(title)` (in-place update without cursor reset), plus session callbacks `onInventoryClick(slot)` and `onInventoryClose(player)` (return `true` to allow closing/skipping).
- Completion: call `complete(rewardIds)` or `completeWithRolled()` once done; check `isFinished()` in scheduled tasks. Always clean up spawned entities and tasks inside `onFinish(immediate, deferred)` so disconnects, deaths, and reloads leave nothing behind.
- Safety: call `tagTemporaryEntity(entity)` on every temporary entity so XaliCrates removes any orphans if the server crashes.

### 2. Custom Effects (`CrateEffect`)

Triggered from `effects.custom` or `tiers.<rarity>.custom` during either `PRE_OPEN` or `OPEN`:

```kotlin
context.registerEffect("beam") { ctx ->
    if (ctx.isSilent) return@registerEffect
    val loc = ctx.getLocation().add(0.5, 1.0, 0.5)
    val count = ctx.settings["count"]?.toIntOrNull() ?: 30
    loc.world?.spawnParticle(org.bukkit.Particle.FIREWORK, loc, count, 0.3, 1.0, 0.3, 0.08)
}
```

### 3. Ambient World Effects (`AmbientCrateEffect`)

Ticked on each placed crate's owning region thread every `particles.tick-interval` ticks:

```kotlin
context.registerAmbientEffect("halo") { ctx ->
    val radius = ctx.settings["radius"]?.toDoubleOrNull() ?: 1.1
    val angle = (ctx.step % 36) * (Math.PI / 18.0)
    val loc = ctx.getLocation().add(0.5 + Math.cos(angle) * radius, 1.3, 0.5 + Math.sin(angle) * radius)
    loc.world?.spawnParticle(org.bukkit.Particle.END_ROD, loc, 1, 0.0, 0.0, 0.0, 0.0)
}
```

### 4. Custom Crate Behaviors (`CrateBehavior`)

Attach reusable gameplay logic (such as pity counters, streak milestones, custom eligibility gates, or custom reward delivery) to any crate:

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
            return BehaviorResult.deny("&cYou need level $minLevel to open this crate.")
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

All `CrateBehavior` hooks: `checkOpen`, `onInteract` (return `true` to consume click), `modifyWeight`, `onPreOpen`, `onRewardDeliver` (return `true` to replace default delivery), `onOpenComplete`, `onPlace`, and `onRemove`.

---

## Wiring Extensions in YAML

Reference registered hooks directly in `crates/<id>.yml` or `animations/<id>.yml`:

```yaml
# crates/mythic.yml
opening:
  animation: "cinematic:meteor" # Or reference an animations/<preset>.yml with type: EXTENSION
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

---

## Managing Extensions In-Game

All extension management commands require `xalicrates.admin`:

| Command | Action |
|---|---|
| `/xalicrates extensions` or `/xalicrates extensions list` | Lists every discovered extension jar with its state (`Registered`, `Waiting`, `Skipped`, or `Failed`) and any broken-jar problems. |
| `/xalicrates extensions info <id>` | Displays version, author, state, and every animation, effect, ambient effect, and behavior registered by `<id>`. |
| `/xalicrates extensions reload` | Unregisters all loaded extensions, closes old classloaders, rescans `plugins/XaliCrates/extensions/*.jar`, and registers all extensions fresh without restarting the server. |
