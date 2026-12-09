package mc.xalitoria.crates.paper.extension

import mc.xalitoria.crates.paper.XaliCrates
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.event.server.PluginEnableEvent
import org.bukkit.event.server.ServerLoadEvent

/**
 * Loads `plugins/XaliCrates/extensions/` once every plugin has enabled on [ServerLoadEvent], activates waiting
 * extensions on [PluginEnableEvent], and cleans up registrations owned by a disabled plugin on [PluginDisableEvent].
 */
class ExtensionPluginListener(private val plugin: XaliCrates) : Listener {
    @EventHandler
    fun onServerLoad(event: ServerLoadEvent) {
        if (!plugin.extensions.isLoaded) {
            val count = plugin.extensions.ensureLoaded()
            plugin.revalidateCatalog()
            if (count > 0 || plugin.extensions.entries.isNotEmpty() || plugin.extensions.problems.isNotEmpty()) {
                plugin.logger.info(
                    "Loaded ${plugin.extensions.entries.size} crate extension(s) ($count registered" +
                        if (plugin.extensions.problems.isNotEmpty()) ", ${plugin.extensions.problems.size} broken jar(s))" else ")",
                )
            }
        }
    }

    @EventHandler
    fun onPluginEnable(event: PluginEnableEvent) {
        if (event.plugin === plugin) return
        if (plugin.extensions.isLoaded && plugin.extensions.pluginEnabled(event.plugin.name)) {
            plugin.logger.info("${event.plugin.name} enabled; registered waiting crate extension(s).")
            plugin.revalidateCatalog()
        }
    }

    @EventHandler
    fun onPluginDisable(event: PluginDisableEvent) {
        if (event.plugin === plugin || plugin.server.isStopping) return
        val removedApi = plugin.extensionRegistry.removeAll(event.plugin)
        val removedExt = plugin.extensions.pluginDisabled(event.plugin.name)
        if (removedApi || removedExt) {
            plugin.logger.info("${event.plugin.name} disabled; unregistered its crate extension hooks.")
            plugin.revalidateCatalog()
        }
    }
}
