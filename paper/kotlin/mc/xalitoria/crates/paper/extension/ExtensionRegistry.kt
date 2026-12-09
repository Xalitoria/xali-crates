package mc.xalitoria.crates.paper.extension

import mc.xalitoria.crates.paper.data.model.KnownExtensions
import net.xalitoria.crates.AmbientCrateEffect
import net.xalitoria.crates.CrateAnimationFactory
import net.xalitoria.crates.CrateBehavior
import net.xalitoria.crates.CrateEffect
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe registry of code-provided animations, opening/pre-open effects, ambient effects, and crate behaviors
 * registered either by `CrateExtension` jars or by external Paper plugins through `XaliCratesApi`.
 *
 * Every entry is owned by an opaque token (an extension's internal owner or a `Plugin`) so unloading removes
 * everything that owner added without affecting others.
 */
class ExtensionRegistry {
    private data class Owned<T>(val owner: Any, val value: T)

    private val animations = ConcurrentHashMap<String, Owned<CrateAnimationFactory>>()
    private val effects = ConcurrentHashMap<String, Owned<CrateEffect>>()
    private val ambientEffects = ConcurrentHashMap<String, Owned<AmbientCrateEffect>>()
    private val behaviors = ConcurrentHashMap<String, Owned<CrateBehavior>>()

    fun animation(id: String): CrateAnimationFactory? = animations[id.lowercase()]?.value

    fun effect(id: String): CrateEffect? = effects[id.lowercase()]?.value

    fun ambientEffect(id: String): AmbientCrateEffect? = ambientEffects[id.lowercase()]?.value

    fun behavior(id: String): CrateBehavior? = behaviors[id.lowercase()]?.value

    val animationIds: Set<String> get() = animations.keys.toSortedSet()

    val effectIds: Set<String> get() = effects.keys.toSortedSet()

    val ambientEffectIds: Set<String> get() = ambientEffects.keys.toSortedSet()

    val behaviorIds: Set<String> get() = behaviors.keys.toSortedSet()

    fun knownExtensions(loaded: Boolean): KnownExtensions = KnownExtensions(
        loaded = loaded,
        animations = animations.keys.toSet(),
        effects = effects.keys.toSet(),
        ambientEffects = ambientEffects.keys.toSet(),
        behaviors = behaviors.keys.toSet(),
    )

    fun addAnimation(owner: Any, fullName: String, factory: CrateAnimationFactory) =
        putUnique(animations, "animation", owner, fullName, factory)

    fun addEffect(owner: Any, fullName: String, effect: CrateEffect) =
        putUnique(effects, "effect", owner, fullName, effect)

    fun addAmbientEffect(owner: Any, fullName: String, effect: AmbientCrateEffect) =
        putUnique(ambientEffects, "ambient effect", owner, fullName, effect)

    fun addBehavior(owner: Any, fullName: String, behavior: CrateBehavior) =
        putUnique(behaviors, "behavior", owner, fullName, behavior)

    /** Removes every registration belonging to [owner]. Returns `true` if anything was removed. */
    fun removeAll(owner: Any): Boolean {
        var removed = false
        removed = animations.entries.removeIf { it.value.owner === owner } || removed
        removed = effects.entries.removeIf { it.value.owner === owner } || removed
        removed = ambientEffects.entries.removeIf { it.value.owner === owner } || removed
        removed = behaviors.entries.removeIf { it.value.owner === owner } || removed
        return removed
    }

    /** Human-readable list of everything registered by [owner], e.g. `animation cinematic:meteor`. */
    fun addedBy(owner: Any): List<String> = buildList {
        animations.entries.filter { it.value.owner === owner }.map { it.key }.sorted().forEach { add("animation $it") }
        effects.entries.filter { it.value.owner === owner }.map { it.key }.sorted().forEach { add("effect $it") }
        ambientEffects.entries.filter { it.value.owner === owner }.map { it.key }.sorted().forEach { add("ambient $it") }
        behaviors.entries.filter { it.value.owner === owner }.map { it.key }.sorted().forEach { add("behavior $it") }
    }

    private fun <T> putUnique(
        map: ConcurrentHashMap<String, Owned<T>>,
        kind: String,
        owner: Any,
        rawName: String,
        value: T,
    ) {
        val key = rawName.lowercase()
        require(FULL_NAME.matches(key)) {
            "'$rawName' is not a valid $kind id; use '<namespace>:<name>' with lowercase letters, digits, and _ - . /"
        }
        val prev = map.putIfAbsent(key, Owned(owner, value))
        if (prev != null) {
            if (prev.owner === owner) {
                map[key] = Owned(owner, value)
            } else {
                throw IllegalArgumentException("$kind '$key' is already registered by another extension or plugin")
            }
        }
    }

    companion object {
        val FULL_NAME = Regex("[a-z0-9][a-z0-9_.-]*:[a-z0-9_./-]+")
        val LOCAL_NAME = Regex("[a-z0-9_./-]+")

        /** Normalizes a plugin-supplied [name], prefixing [ownerNamespace] if no `:` is already present. */
        fun qualifyForPlugin(ownerNamespace: String, name: String): String {
            val clean = name.trim().lowercase()
            if (':' in clean) {
                require(FULL_NAME.matches(clean)) {
                    "'$name' is not a valid id; use '<namespace>:<name>' with lowercase letters, digits, and _ - . /"
                }
                return clean
            }
            require(LOCAL_NAME.matches(clean)) {
                "'$name' is not a valid name; use lowercase letters, digits, and _ - . /"
            }
            val ns = ownerNamespace.lowercase().replace(Regex("[^a-z0-9_.-]"), "")
            require(ns.isNotEmpty()) { "Owner namespace '$ownerNamespace' cannot be empty" }
            return "$ns:$clean"
        }
    }
}
