package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.info
import com.xalitoria.util.message.send
import com.xalitoria.util.message.warn
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import kotlinx.coroutines.launch
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.migrate.SpecializedCratesMigrator
import org.bukkit.command.CommandSender
import java.nio.file.Path

/** What `migrate specializedcrates [path] [--dry-run] [--overwrite] [--skip-data]` was asked for. Flags and the path come in any order. */
internal data class MigrateOptions(
    val path: String? = null,
    val dryRun: Boolean = false,
    val overwrite: Boolean = false,
    val skipData: Boolean = false,
) {
    companion object {
        val FLAGS = ["--dry-run", "--overwrite", "--skip-data"]

        fun parse(raw: String): MigrateOptions {
            var options = MigrateOptions()
            for (token in raw.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }) {
                options = when (token.lowercase()) {
                    "--dry-run" -> options.copy(dryRun = true)
                    "--overwrite" -> options.copy(overwrite = true)
                    "--skip-data" -> options.copy(skipData = true)
                    else -> if (options.path == null) options.copy(path = token) else options
                }
            }
            return options
        }
    }
}

/** `/xalicrates migrate specializedcrates`, the way in from the plugin XaliCrates started out as a replacement for. */
internal class MigrateCommand(plugin: XaliCrates) : CommandGroup(plugin) {
    fun node(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("migrate")
        .permission(Permissions.ADMIN_MIGRATE)
        .then(
            Commands.literal("specializedcrates")
                .executes { run(it) { sender -> runMigrate(sender, MigrateOptions()) } }
                .then(
                    Commands.argument("options", StringArgumentType.greedyString())
                        .suggests { _, b ->
                            b.suggestLastToken { prior ->
                                val used = prior.map { it.lowercase() }.toSet()
                                MigrateOptions.FLAGS.filter { it !in used }
                            }
                        }
                        .executes { run(it) { sender -> runMigrate(sender, MigrateOptions.parse(str(it, "options"))) } },
                ),
        )

    private fun runMigrate(sender: CommandSender, options: MigrateOptions) {
        val pluginsDir = plugin.dataPath.parent
        val source = if (options.path != null) Path.of(options.path) else pluginsDir.resolve("SpecializedCrates")
        if (!source.toFile().isDirectory) {
            sender send msg.migrate.sourceMissing(plugin.filler, source.toAbsolutePath().toString())
            return
        }
        val menuDir = plugin.server.pluginManager.getPlugin("XaliMenu")?.dataPath?.resolve("menus")
            ?: pluginsDir.resolve("XaliMenu/menus")

        sender send msg.migrate.started(plugin.filler, source.toAbsolutePath().toString())
        plugin.scope.launch {
            try {
                val report = SpecializedCratesMigrator.migrate(
                    sourceDir = source,
                    targetDataDir = plugin.dataPath,
                    xaliMenuDir = menuDir,
                    dryRun = options.dryRun,
                    overwrite = options.overwrite,
                    skipData = options.skipData,
                )
                plugin.runTask {
                    if (!options.dryRun) {
                        plugin.reload()
                        plugin.scope.launch { runCatching { plugin.placed.loadAllFromDb() } }
                    }
                    val mode = if (options.dryRun) "dry-run" else "applied"
                    sender send msg.migrate.finished(plugin.filler,
                        mode,
                        report.cratesMigrated,
                        report.animationsMigrated,
                        report.menusGenerated,
                        report.placedCratesMigrated,
                        report.playersMigrated,
                    )
                    if (report.warnings.isNotEmpty()) {
                        sender send msg.migrate.warningCount(plugin.filler, report.warnings.size)
                        report.warnings.take(10).forEach { w ->
                            plugin.logger.warning("[Migrate] $w")
                            sender warn w
                        }
                        if (report.warnings.size > 10) {
                            report.warnings.drop(10).forEach { plugin.logger.warning("[Migrate] $it") }
                        }
                    }
                    if (!options.dryRun && report.menusGenerated > 0) {
                        sender info msg.migrate.menusReloadHint(plugin.filler, report.menusGenerated)
                    }
                }
            } catch (e: Exception) {
                plugin.logger.warning("SpecializedCrates migration failed: ${e.message}")
                plugin.runTask { sender fail msg.migrate.failed(plugin.filler, e.message ?: e::class.simpleName.orEmpty()) }
            }
        }
    }
}
