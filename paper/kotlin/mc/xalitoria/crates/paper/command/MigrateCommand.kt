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
import mc.xalitoria.crates.paper.migrate.CrazyCratesMigrator
import mc.xalitoria.crates.paper.migrate.ExcellentCratesMigrator
import mc.xalitoria.crates.paper.migrate.SpecializedCratesMigrator
import org.bukkit.command.CommandSender
import java.nio.file.Path

/** Supported third-party crate plugins for `/xalicrates migrate`. */
internal enum class MigrateSource(val literal: String, val displayName: String, val defaultFolder: String) {
    SPECIALIZED("specializedcrates", "SpecializedCrates", "SpecializedCrates"),
    CRAZY("crazycrates", "CrazyCrates", "CrazyCrates"),
    EXCELLENT("excellentcrates", "ExcellentCrates", "ExcellentCrates"),
}

/** What `migrate <source> [path] [--dry-run] [--overwrite] [--skip-data]` was asked for. Flags and the path come in any order. */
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

/** `/xalicrates migrate <specializedcrates|crazycrates|excellentcrates>`, importing configs and data from other crate plugins. */
internal class MigrateCommand(plugin: XaliCrates) : CommandGroup(plugin) {
    fun node(): LiteralArgumentBuilder<CommandSourceStack> {
        val root = Commands.literal("migrate").permission(Permissions.ADMIN_MIGRATE)
        for (source in MigrateSource.entries) {
            root.then(
                Commands.literal(source.literal)
                    .executes { run(it) { sender -> runMigrate(sender, source, MigrateOptions()) } }
                    .then(
                        Commands.argument("options", StringArgumentType.greedyString())
                            .suggests { _, b ->
                                b.suggestLastToken { prior ->
                                    val used = prior.map { it.lowercase() }.toSet()
                                    MigrateOptions.FLAGS.filter { it !in used }
                                }
                            }
                            .executes { run(it) { sender -> runMigrate(sender, source, MigrateOptions.parse(str(it, "options"))) } },
                    ),
            )
        }
        return root
    }

    private fun runMigrate(sender: CommandSender, sourceKind: MigrateSource, options: MigrateOptions) {
        val pluginsDir = plugin.dataPath.parent.toAbsolutePath().normalize()
        val source = if (options.path != null) {
            val resolved = pluginsDir.resolve(options.path).toAbsolutePath().normalize()
            if (!resolved.startsWith(pluginsDir)) {
                sender send msg.migrate.sourceMissing(plugin.filler, options.path)
                return
            }
            resolved
        } else {
            pluginsDir.resolve(sourceKind.defaultFolder)
        }
        if (!source.toFile().isDirectory) {
            sender send msg.migrate.sourceMissing(plugin.filler, source.toAbsolutePath().toString())
            return
        }
        val menuDir = plugin.server.pluginManager.getPlugin("XaliMenu")?.dataPath?.resolve("menus")
            ?: pluginsDir.resolve("XaliMenu/menus")

        sender send msg.migrate.startedFrom(plugin.filler, sourceKind.displayName, source.toAbsolutePath().toString())
        plugin.scope.launch {
            try {
                val report = when (sourceKind) {
                    MigrateSource.SPECIALIZED -> SpecializedCratesMigrator.migrate(
                        sourceDir = source,
                        targetDataDir = plugin.dataPath,
                        xaliMenuDir = menuDir,
                        dryRun = options.dryRun,
                        overwrite = options.overwrite,
                        skipData = options.skipData,
                    )
                    MigrateSource.CRAZY -> CrazyCratesMigrator.migrate(
                        sourceDir = source,
                        targetDataDir = plugin.dataPath,
                        dryRun = options.dryRun,
                        overwrite = options.overwrite,
                        skipData = options.skipData,
                    )
                    MigrateSource.EXCELLENT -> ExcellentCratesMigrator.migrate(
                        sourceDir = source,
                        targetDataDir = plugin.dataPath,
                        dryRun = options.dryRun,
                        overwrite = options.overwrite,
                        skipData = options.skipData,
                    )
                }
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
                plugin.logger.warning("${sourceKind.displayName} migration failed: ${e.message}")
                plugin.runTask { sender fail msg.migrate.failed(plugin.filler, e.message ?: e::class.simpleName.orEmpty()) }
            }
        }
    }
}
