package mc.xalitoria.crates.paper

import com.xalitoria.util.message.SafeFiller
import com.xalitoria.util.message.localeOf
import com.xalitoria.util.bukkit.coroutineScope
import com.xalitoria.util.bukkit.register
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.runTaskTimer
import com.xalitoria.util.config.YamlFile
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import com.xalitoria.util.message.toComponent
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import mc.xalitoria.crates.paper.animation.AnimationManager
import mc.xalitoria.crates.paper.api.CratesApiImpl
import mc.xalitoria.crates.paper.command.CratesCommand
import mc.xalitoria.crates.paper.data.config.ConfigFiles
import mc.xalitoria.crates.paper.data.config.MainConfig
import mc.xalitoria.crates.paper.data.config.MessageConfig
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.DatabaseManager
import mc.xalitoria.crates.paper.data.model.AnimationConfig
import mc.xalitoria.crates.paper.data.model.ConfigProblem
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.Validation
import mc.xalitoria.crates.paper.editor.EditorFiles
import mc.xalitoria.crates.paper.editor.EditorRelay
import mc.xalitoria.crates.paper.editor.EditorServer
import mc.xalitoria.crates.paper.editor.EditorSessions
import mc.xalitoria.crates.paper.editor.PendingEdits
import mc.xalitoria.crates.paper.extension.CrateExtensionHost
import mc.xalitoria.crates.paper.extension.CrateExtensions
import mc.xalitoria.crates.paper.extension.ExtensionPluginListener
import mc.xalitoria.crates.paper.extension.ExtensionRegistry
import mc.xalitoria.crates.paper.external.CratesExpansion
import mc.xalitoria.crates.paper.external.EconomyHook
import mc.xalitoria.crates.paper.external.ItemsAdderHook
import mc.xalitoria.crates.paper.external.MenuHook
import mc.xalitoria.crates.paper.external.NexoHook
import mc.xalitoria.crates.paper.external.RedeemHook
import mc.xalitoria.crates.paper.gui.editor.CrateEditorManager
import mc.xalitoria.crates.paper.hologram.HologramService
import mc.xalitoria.crates.paper.listener.CrateListeners
import mc.xalitoria.crates.paper.service.BukkitNames
import mc.xalitoria.crates.paper.service.CompositeWorldObjectBridge
import mc.xalitoria.crates.paper.service.CrateLeaderboardService
import mc.xalitoria.crates.paper.service.CrateOpenService
import mc.xalitoria.crates.paper.service.CrateRegistry
import mc.xalitoria.crates.paper.service.CrateStore
import mc.xalitoria.crates.paper.service.EffectPlayer
import mc.xalitoria.crates.paper.service.ItemFactory
import mc.xalitoria.crates.paper.service.ItemProtectionService
import mc.xalitoria.crates.paper.service.KeyService
import mc.xalitoria.crates.paper.service.LuckyChestService
import mc.xalitoria.crates.paper.service.PlacedCrateService
import mc.xalitoria.crates.paper.service.ProximityHider
import mc.xalitoria.crates.paper.service.WorldObjectBridge
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.xalitoria.crates.CrateReloadEvent
import net.xalitoria.crates.XaliCratesApi
import org.bukkit.command.CommandSender
import org.bukkit.permissions.Permission
import org.bukkit.plugin.ServicePriority
import org.bukkit.plugin.java.JavaPlugin
import java.net.URLEncoder
import java.text.MessageFormat
import kotlin.io.path.readText

/**
 * XaliCrates Paper/Folia plugin entry point.
 *
 * Depends on `XaliMenu` for customizable player-facing menus, soft-depends on `XaliRedeem` for full-inventory overflow
 * and dynamic non-config rewards, and provides both a non-editable in-game admin crate editor and a live web editor.
 */
class XaliCrates : JavaPlugin() {
    lateinit var config: YamlFile<MainConfig>
        private set

    lateinit var messageConfig: YamlFile<MessageConfig>
        private set

    /** Fills the `{name}`s of the language file's messages, writing numbers and times the way its language does. */
    @Volatile
    lateinit var filler: SafeFiller
        private set

    private var cooldownPurgeTask: io.papermc.paper.threadedregions.scheduler.ScheduledTask? = null

    lateinit var scope: CoroutineScope
        private set

    @Volatile
    var crates: Map<String, CrateConfig> = emptyMap()
        internal set

    @Volatile
    var animationConfigs: Map<String, AnimationConfig> = emptyMap()
        internal set

    @Volatile
    var problems: Map<String, List<ConfigProblem>> = emptyMap()
        internal set

    lateinit var items: ItemFactory
        private set

    lateinit var effects: EffectPlayer
        private set

    lateinit var keys: KeyService
        private set

    lateinit var itemProtection: ItemProtectionService
        private set

    lateinit var holograms: HologramService
        private set

    lateinit var placed: PlacedCrateService
        private set

    lateinit var proximity: ProximityHider
        private set

    lateinit var luckyChests: LuckyChestService
        private set

    lateinit var openService: CrateOpenService
        private set

    lateinit var leaderboards: CrateLeaderboardService
        private set

    lateinit var animations: AnimationManager
        private set

    lateinit var editorGui: CrateEditorManager
        private set

    /** Registered code animations, effects, ambient effects, and crate behaviors (from extensions and plugins). */
    lateinit var extensionRegistry: ExtensionRegistry
        private set

    /** Extension jar loader for `plugins/XaliCrates/extensions/`. */
    lateinit var extensions: CrateExtensions
        private set

    /** Public API implementation registered with Bukkit's services manager. */
    lateinit var api: CratesApiImpl
        private set

    /** Changes to crate files made from inside the game. */
    lateinit var crateStore: CrateStore
        private set

    lateinit var menuHook: MenuHook
        private set

    var redeemHook: RedeemHook? = null
        private set

    var economyHook: EconomyHook? = null
        private set

    /** Isolated optional bridge for multi-block custom furniture and blocks (Nexo, ItemsAdder). */
    var worldBridge: WorldObjectBridge? = null
        private set

    internal lateinit var listeners: CrateListeners
        private set

    var hasPlaceholders: Boolean = false
        private set

    internal lateinit var editorSessions: EditorSessions
        private set

    internal lateinit var pendingEdits: PendingEdits
        private set

    internal lateinit var editorFiles: EditorFiles
        private set

    internal lateinit var editorServer: EditorServer
        private set

    internal lateinit var editorRelay: EditorRelay
        private set

    private var expansion: CratesExpansion? = null

    override fun onEnable() {
        instance = this
        scope = coroutineScope()

        val pm = server.pluginManager

        try {
            config = loadMainConfig()
            messageConfig = loadMessages(config.data)
            filler = SafeFiller(localeOf(config.data.language), messageConfig.data.words)
        } catch (e: Exception) {
            logger.severe("Failed to load XaliCrates configuration: ${e.message}")
            pm.disablePlugin(this)
            return
        }
        debugEnabled = config.data.debug

        try {
            DatabaseManager.connect(this, config.data.database)
        } catch (e: Exception) {
            logger.severe("Failed to connect to the XaliCrates database: ${e.message}")
            pm.disablePlugin(this)
            return
        }

        registerPermissions()

        items = ItemFactory(this)
        effects = EffectPlayer(this)
        keys = KeyService(this)
        itemProtection = ItemProtectionService(this)
        holograms = HologramService(this).also { it.open() }
        placed = PlacedCrateService(this).also { it.particlesEnabled = config.data.particles.enabled }
        proximity = ProximityHider(this).also { it.start() }
        luckyChests = LuckyChestService(this)
        openService = CrateOpenService(this)
        leaderboards = CrateLeaderboardService(this)
        animations = AnimationManager(this)
        editorGui = CrateEditorManager(this)
        extensionRegistry = ExtensionRegistry()
        api = CratesApiImpl(this)
        extensions = CrateExtensions(CrateExtensionHost(this, api), extensionRegistry)
        crateStore = CrateStore({ dataPath.resolve("crates") }, { animationConfigs.keys + extensionRegistry.animationIds }, BukkitNames) { id, crate -> applyCrate(id, crate) }

        CrateRegistry.writeDefaultsIfEmpty(dataPath, config.data.animations)
        loadCatalog()

        hasPlaceholders = pm.isPluginEnabled("PlaceholderAPI")
        if (pm.isPluginEnabled("XaliRedeem")) {
            redeemHook = runCatching { RedeemHook(this) }.getOrNull()
        }
        if (pm.isPluginEnabled("Vault") || pm.isPluginEnabled("VaultUnlocked")) {
            economyHook = runCatching { EconomyHook.create(this) }.getOrNull()
        }

        menuHook = MenuHook(this)
        if (config.data.menus.writeDefaults) {
            val written = menuHook.writeDefaultMenus()
            if (written.isNotEmpty()) {
                logger.info("Wrote the missing menus ${written.joinToString(", ")} into plugins/XaliCrates/menus.")
            }
        }
        val namespace = menuHook.registerMenus()
        for (left in menuHook.leftovers()) {
            val file = "plugins/XaliMenu/menus/${left.file}.conf"
            val shipped = "$namespace:${left.menu}"
            logger.warning(
                if (menuHook.configuredFor(left.menu) == left.file) {
                    // The config an earlier version wrote still names it, so it is the menu that opens.
                    "$file was written by an earlier XaliCrates, and menus.${left.menu} in the config still names it, so it is what opens. " +
                        "Set menus.${left.menu} to \"$shipped\" and delete the file to use the menu XaliCrates ships" +
                        if (left.oldDefault) " (it is an old default that XaliMenu cannot draw: layout and legend became matrix)." else "."
                } else {
                    "$file was written by an earlier XaliCrates and is not used any more: the menu opened is $shipped. " +
                        if (left.oldDefault) "It is an old default that XaliMenu cannot draw (layout and legend became matrix): delete it." else "Delete it, or keep it as your own menu and set menus.${left.menu} to \"${left.file}\"."
                },
            )
        }

        if (hasPlaceholders) {
            expansion = CratesExpansion(this).also { it.register() }
        }

        editorSessions = EditorSessions({ config.data.editor.sessionMinutes })
        pendingEdits = PendingEdits()
        editorServer = EditorServer(this, editorSessions, pendingEdits)
        editorFiles = editorServer.files
        editorRelay = EditorRelay(this, editorServer.api)
        if (config.data.editor.enabled) {
            editorServer.start()?.let { err -> logger.warning("Could not start web editor HTTP endpoint: $err") }
        }

        server.servicesManager.register(XaliCratesApi::class.java, api, this, ServicePriority.Normal)
        listeners = CrateListeners(this)
        pm.registerEvents(listeners, this)
        pm.registerEvents(ExtensionPluginListener(this), this)
        itemProtection.start()
        val bridges = mutableListOf<WorldObjectBridge>()
        if (pm.isPluginEnabled("Nexo")) {
            runCatching {
                val hook = NexoHook(this)
                bridges.add(hook)
                pm.registerEvents(hook, this)
            }.onFailure { logger.warning("Failed to hook Nexo furniture/block support: ${it.message}") }
        }
        if (pm.isPluginEnabled("ItemsAdder")) {
            runCatching {
                val hook = ItemsAdderHook(this)
                bridges.add(hook)
                pm.registerEvents(hook, this)
            }.onFailure { logger.warning("Failed to hook ItemsAdder furniture/block support: ${it.message}") }
        }
        worldBridge = when (bridges.size) {
            0 -> null
            1 -> bridges[0]
            else -> CompositeWorldObjectBridge(bridges)
        }

        scope.launch {
            runCatching { mc.xalitoria.crates.paper.data.db.repository.CooldownRepository.purgeExpired() }
            runCatching { placed.loadAllFromDb() }
                .onFailure { logger.warning("Failed to load placed crates: ${it.message}") }
            runCatching { openService.warmupLastOpened() }
                .onFailure { logger.warning("Failed to warm up last-opened placeholders: ${it.message}") }
            leaderboards.start()
            for (player in server.onlinePlayers) {
                runCatching {
                    keys.load(player.uniqueId)
                    openService.loadPlayer(player.uniqueId)
                    leaderboards.loadPlayer(player.uniqueId)
                }
                openService.deliverPending(player)
            }
        }
        cooldownPurgeTask = runTaskTimer(20L * 60 * 30, 20L * 60 * 30) {
            scope.launch { runCatching { mc.xalitoria.crates.paper.data.db.repository.CooldownRepository.purgeExpired() } }
        }

        val cmd = CratesCommand(this)
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            cmd.register(event.registrar())
        }

        logger.info(
            "Enabled XaliCrates: ${crates.size} crate(s), ${animationConfigs.size} custom animation(s), " +
                "redeem=${redeemHook != null}, economy=${economyHook != null}, placeholders=$hasPlaceholders",
        )
    }

    override fun onDisable() {
        server.servicesManager.unregisterAll(this)
        expansion?.unregister()
        cooldownPurgeTask?.cancel()
        cooldownPurgeTask = null
        if (::editorRelay.isInitialized) editorRelay.close()
        if (::editorServer.isInitialized) editorServer.stop()
        if (::animations.isInitialized) animations.shutdown()
        if (::extensions.isInitialized) extensions.unload(closing = true)
        if (::itemProtection.isInitialized) itemProtection.shutdown()
        if (::leaderboards.isInitialized) leaderboards.shutdown()
        if (::proximity.isInitialized) proximity.shutdown()
        if (::placed.isInitialized) placed.shutdown()
        if (::holograms.isInitialized) holograms.close()
        if (::scope.isInitialized) {
            runBlocking {
                withTimeoutOrNull(3_000L) {
                    val children = scope.coroutineContext[Job]?.children?.toList().orEmpty()
                    for (child in children) runCatching { child.join() }
                }
            }
            scope.cancel("XaliCrates disabling")
            runBlocking { withTimeoutOrNull(3_000L) { scope.coroutineContext[Job]?.cancelAndJoin() } }
        }
        DatabaseManager.close()
        if (instance === this) instance = null
    }

    fun reload(): Pair<Int, Int> {
        val prevEditor = config.data.editor
        animations.finishAllOnReload()
        val nextConfig = loadMainConfig()
        val nextMessages = loadMessages(nextConfig.data)
        config = nextConfig
        messageConfig = nextMessages
        filler = SafeFiller(localeOf(config.data.language), messageConfig.data.words)
        debugEnabled = config.data.debug
        placed.particlesEnabled = config.data.particles.enabled
        loadCatalog()
        placed.removeVisuals()
        holograms.open()
        placed.rebuildVisuals()
        placed.startTicker()
        itemProtection.refreshAll()
        leaderboards.reload()
        val nextEditor = config.data.editor
        val bindChanged = prevEditor.host != nextEditor.host || prevEditor.port != nextEditor.port
        if (nextEditor.enabled) {
            if (!editorServer.running || bindChanged) {
                if (editorServer.running) editorServer.stop()
                editorServer.start()?.let { err -> logger.warning("Could not start web editor HTTP endpoint: $err") }
            }
        } else if (editorServer.running) {
            editorServer.stop()
        }
        extensions.notifyReload()
        server.pluginManager.callEvent(CrateReloadEvent(crates.size, animationConfigs.size, extensions.registeredCount()))
        return crates.size to animationConfigs.size
    }

    /** Re-runs catalog validation after extensions register or unregister so `/xalicrates errors` stays accurate. */
    fun revalidateCatalog() {
        val ext = extensionRegistry.knownExtensions(extensions.isLoaded)
        val nextProblems = LinkedHashMap<String, List<ConfigProblem>>()
        problems["config.yml"]?.let { nextProblems["config.yml"] = it }
        for ([id, anim] in animationConfigs) {
            val issues = Validation.validateAnimation(id, anim, BukkitNames, ext)
            if (issues.isNotEmpty()) nextProblems["animations/$id"] = issues
        }
        for ([id, crate] in crates) {
            val issues = Validation.validateCrate(id, crate, animationConfigs.keys, crates.keys, BukkitNames, ext)
            if (issues.isNotEmpty()) nextProblems["crates/$id"] = issues
        }
        problems = nextProblems
    }

    /**
     * Puts one crate that was just written or deleted (null) into effect, without reloading the rest. A crate that still
     * has errors is left as it was loaded.
     */
    fun applyCrate(id: String, updated: CrateConfig?) {
        val cleanId = id.lowercase()
        val source = "crates/$cleanId"
        if (updated == null) {
            crates = crates - cleanId
            problems = problems - source
            return
        }
        val found = Validation.validateCrate(cleanId, updated, animationConfigs.keys, crates.keys + cleanId, BukkitNames, extensionRegistry.knownExtensions(extensions.isLoaded))
        problems = if (found.isEmpty()) problems - source else problems + (source to found)
        if (found.any { it.severity == ConfigProblem.Severity.ERROR }) return
        crates = crates + (cleanId to updated)
        placed.refreshVisuals(cleanId)
        itemProtection.refreshAll()
    }

    fun toggleDebug(): Boolean = setDebug(!debugEnabled)

    fun setDebug(enabled: Boolean): Boolean {
        debugEnabled = enabled
        return debugEnabled
    }

    fun displayNameOf(id: String, crate: CrateConfig): String =
        crate.displayName?.takeIf { it.isNotBlank() } ?: crate.crateItem.name?.takeIf { it.isNotBlank() } ?: id

    fun startWebEditor(sender: CommandSender, initialCrate: String?, autoReload: Boolean) {
        startWebSession(sender, initialCrate, shared = false, readOnly = false, autoReload = autoReload)
    }

    fun startSharedWebEditor(sender: CommandSender, initialCrate: String?, readOnly: Boolean) {
        startWebSession(sender, initialCrate, shared = true, readOnly = readOnly, autoReload = false)
    }

    fun stopWebSessions(owner: String?, shared: Boolean): Int {
        val direct = editorSessions.clearMatching(owner = owner, shared = shared)
        val relayed = editorRelay.stop(owner = owner, shared = shared)
        return direct + relayed
    }

    private fun startWebSession(
        sender: CommandSender,
        initialCrate: String?,
        shared: Boolean,
        readOnly: Boolean,
        autoReload: Boolean,
    ) {
        val settings = config.data.editor
        val cleanCrate = initialCrate?.lowercase()?.also { id ->
            if (id !in crates) {
                sender fail messageConfig.data.commands.unknownCrate(filler, initialCrate)
                return
            }
        }
        val owner = sender.name
        val player = sender as? org.bukkit.entity.Player
        val ownerIp = player?.let { runCatching { it.address?.address?.hostAddress }.getOrNull() }
        val ownerUuid = player?.uniqueId

        if (settings.enabled && editorServer.running) {
            val token = editorSessions.create(
                owner = owner,
                shared = shared,
                readOnly = readOnly,
                autoReload = autoReload,
                initialCrate = cleanCrate,
                ownerIp = ownerIp,
                ownerUuid = ownerUuid,
            )
            val apiUrl = settings.publicUrl.trim().trimEnd('/').ifEmpty { "http://${settings.host}:${settings.port}" }
            val site = settings.site.trimEnd('/')
            val link = buildString {
                append("$site/#api=").append(URLEncoder.encode(apiUrl, Charsets.UTF_8))
                append("&token=").append(token)
                if (cleanCrate != null) append("&crate=").append(URLEncoder.encode(cleanCrate, Charsets.UTF_8))
            }
            sendClickableLink(sender, link)
            return
        }

        scope.launch {
            val result = editorRelay.start(
                owner = owner,
                crate = cleanCrate,
                readOnly = readOnly,
                shared = shared,
                autoReload = autoReload,
                ownerIp = ownerIp,
                ownerUuid = ownerUuid,
            )
            runTask {
                when (result) {
                    is EditorRelay.Started.Ok -> sendClickableLink(sender, result.link)
                    is EditorRelay.Started.Failed -> sender send messageConfig.data.editor.webFailed(filler, result.reason)
                }
            }
        }
    }

    private fun sendClickableLink(sender: CommandSender, url: String) {
        val text = messageConfig.data.editor.webLink(filler, url)
        val component = text.toComponent()
            .clickEvent(ClickEvent.openUrl(url))
            .hoverEvent(HoverEvent.showText("&aClick to open the XaliCrates web editor".toComponent()))
        sender.sendMessage(component)
    }

    private fun loadCatalog() {
        val loaded = CrateRegistry.loadAll(dataPath, BukkitNames, extensionRegistry.knownExtensions(extensions.isLoaded))
        val found = LinkedHashMap(loaded.problems)
        val next = LinkedHashMap(loaded.crates)
        // A file that cannot be loaded changes nothing: what was loaded from it before stays.
        for ([id, crate] in crates) {
            if (id !in next && CrateRegistry.crateFile(dataPath.resolve("crates"), id) != null) {
                next[id] = crate
                val source = "crates/$id"
                found[source] = found[source].orEmpty() +
                    ConfigProblem("file", "has errors, so the version loaded before is still in use", ConfigProblem.Severity.WARNING)
            }
        }
        val settings = config.data.warnings() +
            listOfNotNull(CrateRegistry.unknownSetting(MainConfig.serializer(), dataPath.resolve("config.yml").readText()))
        if (settings.isNotEmpty()) found["config.yml"] = settings
        crates = next
        animationConfigs = loaded.animations
        problems = found
        if (problems.isNotEmpty()) {
            val errs = problems.values.flatten().count { it.severity == ConfigProblem.Severity.ERROR }
            val warns = problems.values.flatten().count { it.severity == ConfigProblem.Severity.WARNING }
            logger.warning("Loaded crates with $errs error(s) and $warns warning(s). Run /xalicrates errors for details.")
        }
    }

    private fun loadMainConfig(): YamlFile<MainConfig> = ConfigFiles.main(dataPath)

    private fun loadMessages(cfg: MainConfig): YamlFile<MessageConfig> = ConfigFiles.messages(dataPath, cfg.language)

    private fun registerPermissions() {
        val pm = server.pluginManager
        for ([node, default] in Permissions.DEFAULTS) {
            if (pm.getPermission(node) == null) pm.addPermission(Permission(node, default))
        }
    }

    companion object {
        @Volatile
        private var instance: XaliCrates? = null

        @Volatile
        private var debugEnabled: Boolean = false

        fun debug(message: String, vararg args: Any?) {
            if (!debugEnabled) return
            val formatted = if (args.isEmpty()) message else runCatching { MessageFormat.format(message, *args) }.getOrDefault(message)
            instance?.logger?.info("[DEBUG] $formatted")
        }
    }
}
