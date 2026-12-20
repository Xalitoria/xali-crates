package net.xalitoria.crates

import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import java.io.File
import java.util.Collections
import java.util.logging.Logger

/**
 * A jar in `plugins/XaliCrates/extensions` that adds custom animations, opening/ambient effects, and crate behaviors
 * beyond YAML inventory configs — the same way a XaliMenu extension extends XaliMenu. The extension is not a plugin:
 * XaliCrates discovers the class, creates it, and calls [register] once every plugin has enabled and the plugins in
 * [requiredPlugins] are among them. An extension jar runs with full server permissions; only install trusted jars.
 *
 * Subclass this class (or declare a Kotlin `object`) with a public no-arg constructor and keep classes of required
 * plugins out of its fields, signatures, and constructor — place plugin-specific logic in separate classes loaded
 * only when [register] runs. Compile against `xali-crates-api`, Paper/Folia, and third-party plugins as
 * `compileOnly`, without shading any of them or the Kotlin runtime.
 *
 * Everything registered through [CrateExtensionContext] is namespaced as `<identifier>:<name>` and removed
 * automatically when the extension unloads or one of its [requiredPlugins] disables.
 */
abstract class CrateExtension {
    /**
     * Namespace prefix before `:` for everything this extension registers, and the name of its data folder: lower case
     * letters, digits, and `_ - .` (such as `cinematic` or `mythic`). Must be unique across extensions.
     */
    abstract val identifier: String

    /** Who wrote the extension; shown by `/xalicrates extensions`. */
    abstract val author: String

    /** Version of the extension; shown by `/xalicrates extensions`. */
    abstract val version: String

    /**
     * Plugins that must be enabled for [register] to run, by name. The extension waits for them, unregisters when
     * one disables, and registers again if it re-enables. Defaults to none.
     */
    open val requiredPlugins: List<String> get() = Collections.emptyList()

    /**
     * Additional registration check asked after [requiredPlugins] are enabled. Return `false` to mark the extension
     * as skipped until `/xalicrates extensions reload`. Defaults to `true`.
     */
    open fun canRegister(): Boolean = true

    /**
     * Registers animations, effects, ambient effects, behaviors, and listeners through [context]. Called on the
     * global region thread. If this throws, everything already added is rolled back and the extension is marked failed.
     */
    abstract fun register(context: CrateExtensionContext)

    /**
     * Called when the extension is unloaded (before its registrations and listeners are removed) so it can cancel
     * custom tasks, close connections, or clean up spawned entities. Defaults to a no-op.
     */
    open fun unregister() {}

    /**
     * Called on `/xalicrates reload` after crate configs have been reloaded, allowing extensions with their own config
     * files in [CrateExtensionContext.dataFolder] to refresh without a full classloader reload. Defaults to a no-op.
     */
    open fun onReload() {}
}

/**
 * Registration surface given to [CrateExtension.register]. Everything registered here is namespaced as
 * `<identifier>:<name>` and removed automatically when the extension unloads.
 */
interface CrateExtensionContext {
    /** XaliCrates plugin instance, owning this extension's tasks and listeners. */
    val plugin: Plugin

    /** XaliCrates public API. */
    val api: XaliCratesApi

    /** Logger named after the extension's identifier (forwards records to XaliCrates' logger). */
    val logger: Logger

    /** `plugins/XaliCrates/extensions/<identifier>`, created on demand by the extension. */
    val dataFolder: File

    /** Registers custom animation `<identifier>:<name>` usable in `opening.animation` or `type: EXTENSION` presets. */
    fun registerAnimation(name: String, factory: CrateAnimationFactory)

    /** Registers custom open/pre-open effect `<identifier>:<name>` usable in `effects.custom` and `tiers.<rarity>.custom`. */
    fun registerEffect(name: String, effect: CrateEffect)

    /** Registers custom ambient effect `<identifier>:<name>` usable in `ambient.custom`. */
    fun registerAmbientEffect(name: String, effect: AmbientCrateEffect)

    /** Registers custom crate behavior `<identifier>:<name>` usable in crate `behaviors`. */
    fun registerBehavior(name: String, behavior: CrateBehavior)

    /** Registers a Bukkit [Listener] owned by this extension and automatically unregistered on unload. */
    fun registerListener(listener: Listener)
}
