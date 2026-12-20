package mc.xalitoria.crates.paper.extension

import mc.xalitoria.crates.paper.XaliCrates
import net.xalitoria.crates.XaliCratesApi
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.logging.Logger

/** Server host wiring [CrateExtensions] to [XaliCrates], its plugin manager, and its Folia schedulers. */
class CrateExtensionHost(
    private val crates: XaliCrates,
    override val api: XaliCratesApi,
) : CrateExtensions.Host {
    private val pendingClose = ConcurrentHashMap.newKeySet<AutoCloseable>()

    override val plugin: Plugin get() = crates
    override val folder: Path get() = crates.dataPath.resolve("extensions")
    override val logger: Logger get() = crates.logger
    override val parent: ClassLoader get() = XaliCrates::class.java.classLoader

    override fun enabledPlugins(): Map<String, ClassLoader> = crates.server.pluginManager.plugins
        .filter { it.isEnabled && it !== crates }
        .associate { it.name.lowercase() to it.javaClass.classLoader }

    override fun listen(listener: Listener) = crates.server.pluginManager.registerEvents(listener, crates)

    override fun unlisten(listener: Listener) = HandlerList.unregisterAll(listener)

    /** Defers closing an unloaded extension's classloader briefly in case an in-flight animation still finishes. */
    override fun release(loader: AutoCloseable) {
        if (crates.isEnabled && !crates.server.isStopping) {
            pendingClose.add(loader)
            crates.server.asyncScheduler.runDelayed(crates, {
                if (pendingClose.remove(loader)) try { loader.close() } catch (_: Throwable) {}
            }, RELEASE_SECONDS, TimeUnit.SECONDS)
        } else {
            pendingClose.remove(loader)
            try { loader.close() } catch (_: Throwable) {}
        }
    }

    override fun closePending() {
        val iter = pendingClose.iterator()
        while (iter.hasNext()) {
            val loader = iter.next()
            if (pendingClose.remove(loader)) try { loader.close() } catch (_: Throwable) {}
        }
    }

    private companion object {
        const val RELEASE_SECONDS = 300L
    }
}
