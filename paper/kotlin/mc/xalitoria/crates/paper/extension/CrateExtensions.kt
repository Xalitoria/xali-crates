package mc.xalitoria.crates.paper.extension

import net.xalitoria.crates.AmbientCrateEffect
import net.xalitoria.crates.CrateAnimationFactory
import net.xalitoria.crates.CrateBehavior
import net.xalitoria.crates.CrateEffect
import net.xalitoria.crates.CrateExtension
import net.xalitoria.crates.CrateExtensionContext
import net.xalitoria.crates.XaliCratesApi
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import java.io.File
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * Discovers, loads, manages, and unloads `CrateExtension` jars from `plugins/XaliCrates/extensions/`.
 * Mirrors XaliMenu's `Extensions` architecture; the server sits behind [Host] so all lifecycle rules are unit-testable
 * without a running server.
 */
class CrateExtensions(
    private val host: Host,
    private val registry: ExtensionRegistry,
) {
    /** Server-facing operations needed by [CrateExtensions]. */
    interface Host {
        val plugin: Plugin
        val api: XaliCratesApi
        val folder: Path
        val logger: Logger
        val parent: ClassLoader
        fun enabledPlugins(): Map<String, ClassLoader>
        fun listen(listener: Listener)
        fun unlisten(listener: Listener)
        fun release(loader: AutoCloseable)
        fun closePending() {}
    }

    /** Lifecycle state of a discovered extension. */
    sealed interface State {
        data object Registered : State
        data class Waiting(val plugins: List<String>) : State
        data object Skipped : State
        data class Failed(val reason: String) : State
    }

    /** One discovered extension class in [file]. */
    class Entry internal constructor(
        val file: Path,
        val extension: CrateExtension?,
        val identifier: String,
        internal val loader: CrateExtensionClassLoader,
    ) {
        @Volatile
        var state: State = State.Waiting([])
            internal set

        val version: String get() = safe { extension?.version }
        val author: String get() = safe { extension?.author }

        internal val owner = Any()
        internal val listeners = ArrayList<Listener>()
    }

    private val lock = Any()

    @Volatile
    private var loaded = false

    @Volatile
    private var found: List<Entry> = []

    @Volatile
    private var broken: Map<String, String> = emptyMap()

    val isLoaded: Boolean get() = loaded
    val entries: List<Entry> get() = found
    val problems: Map<String, String> get() = broken

    fun find(identifier: String): Entry? = found.firstOrNull { it.identifier.equals(identifier, ignoreCase = true) }

    fun added(entry: Entry): List<String> = registry.addedBy(entry.owner)

    fun registeredCount(): Int = found.count { it.state == State.Registered }

    /** Loads extensions if not already loaded; returns count of registered extensions. */
    fun ensureLoaded(): Int = synchronized(lock) {
        if (loaded) found.count { it.state == State.Registered } else load()
    }

    /** Scans [Host.folder], instantiates extensions, and registers all whose dependencies are satisfied. */
    fun load(): Int = synchronized(lock) {
        check(!loaded && found.isEmpty() && broken.isEmpty()) { "Extensions are already loaded; unload them first" }
        loaded = true
        if (!host.folder.isDirectory()) {
            runCatching { Files.createDirectories(host.folder) }
            return 0
        }
        val entries = ArrayList<Entry>()
        val problems = LinkedHashMap<String, String>()
        val jars = Files.list(host.folder).use { stream ->
            stream.filter { it.extension == "jar" && !it.isDirectory() }.sorted().toList()
        }
        for (jar in jars) {
            val loader = CrateExtensionClassLoader(jar, host.parent) { host.enabledPlugins().values }
            val read = try {
                read(jar, loader)
            } catch (e: Exception) {
                problems[jar.name] = e.message ?: e::class.java.simpleName
                []
            }
            if (read.isEmpty()) {
                loader.close()
                if (jar.name !in problems) problems[jar.name] = "it holds no class that extends CrateExtension"
                continue
            }
            entries += read.map { it.build(jar, loader) }
        }
        val taken = HashSet<String>()
        for (entry in entries) {
            if (!taken.add(entry.identifier) && entry.state !is State.Failed) {
                entry.state = State.Failed("the identifier '${entry.identifier}' is already used by another extension")
            }
        }
        broken = problems
        found = entries
        entries.forEach(::attempt)
        entries.count { it.state == State.Registered }
    }

    /** Unregisters all extensions and releases their jars. When [closing] is true, closes deferred loaders immediately. */
    fun unload(closing: Boolean = false) = synchronized(lock) {
        for (entry in found.asReversed()) {
            if (entry.state == State.Registered) retire(entry)
            else registry.removeAll(entry.owner)
        }
        val loaders = found.map { it.loader }.distinct()
        loaded = false
        found = []
        broken = emptyMap()
        loaders.forEach(host::release)
        if (closing) host.closePending()
    }

    /** Calls [CrateExtension.onReload] on every currently registered extension. */
    fun notifyReload() = synchronized(lock) {
        for (entry in found) {
            if (entry.state != State.Registered) continue
            try {
                entry.extension?.onReload()
            } catch (e: Exception) {
                host.logger.log(Level.WARNING, "Extension ${entry.identifier} threw during reload", e)
            } catch (e: LinkageError) {
                host.logger.log(Level.WARNING, "Extension ${entry.identifier} threw during reload", e)
            }
        }
    }

    /** Registers any waiting extensions that depend on [plugin]. Returns true if any registered. */
    fun pluginEnabled(plugin: String): Boolean = synchronized(lock) {
        var changed = false
        for (entry in found) {
            val waiting = entry.state as? State.Waiting ?: continue
            if (waiting.plugins.none { it.equals(plugin, ignoreCase = true) }) continue
            attempt(entry)
            changed = changed or (entry.state == State.Registered)
        }
        changed
    }

    /** Unregisters any registered extensions that depend on [plugin], moving them back to Waiting. */
    fun pluginDisabled(plugin: String): Boolean = synchronized(lock) {
        var changed = false
        for (entry in found) {
            if (entry.state != State.Registered) continue
            if (!requires(entry, plugin)) continue
            retire(entry)
            entry.state = State.Waiting([plugin])
            changed = true
        }
        changed
    }

    private fun requires(entry: Entry, plugin: String): Boolean = try {
        entry.extension?.requiredPlugins.orEmpty().any { it.equals(plugin, ignoreCase = true) }
    } catch (_: Exception) {
        false
    } catch (_: LinkageError) {
        false
    }

    private fun read(jar: Path, loader: CrateExtensionClassLoader): List<Candidate> {
        var listed = true
        val names = JarFile(jar.toFile()).use { file ->
            file.getJarEntry(SERVICES)?.let { entry ->
                file.getInputStream(entry).bufferedReader().readLines()
                    .map { it.substringBefore('#').trim() }
                    .filter { it.isNotEmpty() }
            } ?: run {
                listed = false
                file.entries().asSequence()
                    .map { it.name }
                    .filter { it.endsWith(".class") && '$' !in it && !it.startsWith("META-INF/") && it != "module-info.class" }
                    .map { it.removeSuffix(".class").replace('/', '.') }
                    .toList()
            }
        }
        val candidates = ArrayList<Candidate>()
        for (name in names) {
            val type = try {
                Class.forName(name, false, loader)
            } catch (e: LinkageError) {
                host.logger.fine("Extension jar ${jar.name}: $name could not be loaded: $e")
                continue
            } catch (_: ClassNotFoundException) {
                if (listed) throw IllegalArgumentException("META-INF/services names $name, which is not in the jar")
                continue
            }
            if (!CrateExtension::class.java.isAssignableFrom(type) || type.isInterface || Modifier.isAbstract(type.modifiers)) continue
            candidates += Candidate(type.asSubclass(CrateExtension::class.java))
        }
        return candidates
    }

    private inner class Candidate(private val type: Class<out CrateExtension>) {
        fun build(jar: Path, loader: CrateExtensionClassLoader): Entry {
            val instance = try {
                instantiate(type)
            } catch (e: Exception) {
                return failed(jar, loader, "${type.name} could not be created: ${cause(e)}")
            } catch (e: LinkageError) {
                return failed(jar, loader, "${type.name} could not be created: ${linkage(e)}")
            } catch (e: Error) {
                if (e is VirtualMachineError) throw e
                return failed(jar, loader, "${type.name} could not be created: ${e.javaClass.simpleName}: ${e.message}")
            }
            val identifier = try {
                instance.identifier
            } catch (e: Exception) {
                return failed(jar, loader, "${type.name} has no identifier: ${cause(e)}")
            } catch (e: LinkageError) {
                return failed(jar, loader, "${type.name} has no identifier: ${linkage(e)}")
            } catch (e: Error) {
                if (e is VirtualMachineError) throw e
                return failed(jar, loader, "${type.name} has no identifier: ${e.javaClass.simpleName}: ${e.message}")
            }
            val entry = Entry(jar, instance, identifier, loader)
            if (!IDENTIFIER.matches(identifier)) {
                entry.state = State.Failed("'$identifier' is not a valid identifier; use lowercase letters, digits and _ - .")
            }
            return entry
        }

        private fun failed(jar: Path, loader: CrateExtensionClassLoader, reason: String): Entry =
            Entry(jar, null, type.name, loader).also { it.state = State.Failed(reason) }

        private fun instantiate(type: Class<out CrateExtension>): CrateExtension {
            val field = runCatching { type.getDeclaredField("INSTANCE") }.getOrNull()
            if (field != null && Modifier.isPublic(field.modifiers) && Modifier.isStatic(field.modifiers) && type.isAssignableFrom(field.type)) {
                (field.get(null) as? CrateExtension)?.let { return it }
            }
            return type.getDeclaredConstructor().newInstance()
        }
    }

    private fun attempt(entry: Entry) {
        if (entry.state is State.Failed) return
        val extension = entry.extension ?: return
        var began = false
        try {
            val enabled = host.enabledPlugins()
            val missing = extension.requiredPlugins.filter { it.lowercase() !in enabled }
            if (missing.isNotEmpty()) {
                entry.state = State.Waiting(missing)
                return
            }
            if (!extension.canRegister()) {
                entry.state = State.Skipped
                return
            }
            began = true
            extension.register(Context(entry))
            entry.state = State.Registered
            host.logger.info("Extension ${entry.identifier} ${entry.version} by ${entry.author} registered.")
        } catch (e: Exception) {
            fail(entry, cause(e), e, began)
        } catch (e: LinkageError) {
            fail(entry, linkage(e), e, began)
        }
    }

    private fun fail(entry: Entry, reason: String, error: Throwable, began: Boolean) {
        if (began) retire(entry) else registry.removeAll(entry.owner)
        entry.state = State.Failed(reason)
        host.logger.log(Level.WARNING, "Extension ${entry.identifier} could not be registered: $reason", error)
    }

    private fun retire(entry: Entry) {
        try {
            entry.extension?.unregister()
        } catch (e: Exception) {
            host.logger.log(Level.WARNING, "Extension ${entry.identifier} threw while unregistering", e)
        } catch (e: LinkageError) {
            host.logger.log(Level.WARNING, "Extension ${entry.identifier} threw while unregistering", e)
        }
        registry.removeAll(entry.owner)
        entry.listeners.forEach { runCatching { host.unlisten(it) } }
        entry.listeners.clear()
    }

    private fun cause(e: Exception): String =
        (e.cause?.takeIf { e is java.lang.reflect.InvocationTargetException } ?: e).let { it.message ?: it::class.java.simpleName }

    private fun linkage(e: LinkageError): String = when (e) {
        is NoClassDefFoundError -> "it uses ${e.message?.replace('/', '.')}, which is missing (is the required plugin installed?)"
        else -> e.toString()
    }

    private inner class Context(private val entry: Entry) : CrateExtensionContext {
        private val id = entry.identifier

        override val plugin: Plugin get() = host.plugin
        override val api: XaliCratesApi get() = host.api
        override val logger: Logger = Prefixed(host.logger, id)

        override val dataFolder: File
            get() {
                val base = host.folder.normalize()
                val resolved = base.resolve(id).normalize()
                check(resolved.startsWith(base) && resolved != base) { "Extension data folder escapes extensions directory: $id" }
                return resolved.toFile()
            }

        private fun named(name: String): String {
            require(ExtensionRegistry.LOCAL_NAME.matches(name)) {
                "'$name' is not a valid name; use lowercase letters, digits, and _ - . / without the identifier"
            }
            return "$id:$name"
        }

        override fun registerAnimation(name: String, factory: CrateAnimationFactory) =
            registry.addAnimation(entry.owner, named(name), factory)

        override fun registerEffect(name: String, effect: CrateEffect) =
            registry.addEffect(entry.owner, named(name), effect)

        override fun registerAmbientEffect(name: String, effect: AmbientCrateEffect) =
            registry.addAmbientEffect(entry.owner, named(name), effect)

        override fun registerBehavior(name: String, behavior: CrateBehavior) =
            registry.addBehavior(entry.owner, named(name), behavior)

        override fun registerListener(listener: Listener) {
            host.listen(listener)
            entry.listeners += listener
        }
    }

    private class Prefixed(private val target: Logger, id: String) : Logger(id, null) {
        init {
            level = Level.ALL
        }

        override fun log(record: LogRecord) = target.log(record)
    }

    private companion object {
        private inline fun safe(read: () -> String?): String = try {
            read() ?: "?"
        } catch (_: Exception) {
            "?"
        } catch (_: LinkageError) {
            "?"
        }

        const val SERVICES = "META-INF/services/net.xalitoria.crates.CrateExtension"
        val IDENTIFIER = Regex("[a-z0-9][a-z0-9_-]*(?:\\.[a-z0-9_-]+)*")
    }
}
