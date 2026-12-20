package mc.xalitoria.crates.paper.editor

import com.xalitoria.util.message.info
import com.xalitoria.util.message.send
import com.xalitoria.util.paper.runTask
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.model.ConfigProblem
import mc.xalitoria.crates.paper.data.model.ConfigProblem.Severity
import mc.xalitoria.crates.paper.data.model.Validation
import mc.xalitoria.crates.paper.editor.EditorGuard.SaveDecision
import mc.xalitoria.crates.paper.service.CrateRegistry
import org.bukkit.Bukkit
import org.bukkit.Keyed
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.entity.Player
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Transport-agnostic API handler shared by the direct [EditorServer] and encrypted [EditorRelay].
 *
 * ```
 * GET    /v1/info
 * GET    /v1/registries
 * GET    /v1/glyphs
 * POST   /v1/items
 * GET    /v1/pack            (supports Range: bytes=start-end for streaming large packs)
 * GET    /v1/skin?url=...    (allowlisted textures.minecraft.net proxy)
 * GET    /v1/crates/<id>
 * PUT    /v1/crates/<id>
 * POST   /v1/crates/<id>/check
 * DELETE /v1/crates/<id>
 * GET    /v1/animations/<id>
 * PUT    /v1/animations/<id>
 * POST   /v1/animations/<id>/check
 * DELETE /v1/animations/<id>
 * ```
 */
internal class EditorApi(
    private val plugin: XaliCrates,
    val files: EditorFiles,
    val pending: PendingEdits,
) {
    private val packs = EditorPacks(plugin)
    @Volatile
    private var cachedStaticRegistries: Map<String, List<String>>? = null

    /** Incoming HTTP or relay API request dispatched to [EditorApi.handle]. */
    data class Call(
        val method: String,
        val path: String,
        val query: String?,
        val body: ByteArray,
        val range: String? = null,
    )

    /** Authenticated editor session identity and permissions attached to a [Call]. */
    data class Caller(
        val owner: String,
        val shared: Boolean = false,
        val from: String = owner,
        val readOnly: Boolean = false,
        val autoReload: Boolean = false,
        val initialCrate: String? = null,
        val ownerIp: String? = null,
        val ownerUuid: UUID? = null,
        val clientIp: String? = null,
        val viaRelay: Boolean = false,
    )

    /** Outgoing HTTP or relay response returned by [EditorApi.handle]. */
    data class Reply(
        val status: Int,
        val body: ByteArray = ByteArray(0),
        val type: String = JSON,
        val cache: String? = "no-store",
        val file: Path? = null,
        val headers: Map<String, String> = emptyMap(),
    )

    fun handle(call: Call, caller: Caller): Reply {
        val path = call.path.trimEnd('/').ifEmpty { "/" }
        return when {
            call.method == "GET" && path == "/info" -> info(caller)
            call.method == "GET" && path == "/registries" -> registries()
            call.method == "GET" && path == "/glyphs" -> json(200, GlyphsReply(packs.glyphs()))
            call.method == "POST" && path == "/items" -> {
                val req = Wire.read<ItemsRequest>(call.body.decodeToString()) ?: return json(400, ErrorReply("Malformed JSON request"))
                json(200, ItemsReply(packs.items(req.materials.take(500))))
            }
            call.method == "GET" && path == "/pack" -> handlePack(call)
            call.method == "GET" && path == "/skin" -> handleSkin(call)
            path.startsWith("/crates/") -> handleCrate(call, caller, path.removePrefix("/crates/"))
            path.startsWith("/animations/") -> handleAnimation(call, caller, path.removePrefix("/animations/"))
            else -> json(404, ErrorReply("Unknown endpoint"))
        }
    }

    private fun hasEditPermission(player: Player): Boolean {
        if (runCatching { plugin.server.isOwnedByCurrentRegion(player) }.getOrDefault(false)) {
            return runCatching { player.hasPermission(Permissions.ADMIN_EDIT) }.getOrDefault(false)
        }
        val result = CompletableFuture<Boolean>()
        val scheduled = runCatching {
            player.scheduler.run(plugin, {
                result.complete(runCatching { player.hasPermission(Permissions.ADMIN_EDIT) }.getOrDefault(false))
            }, {
                result.complete(false)
            })
        }.getOrNull()
        if (scheduled == null) return runCatching { player.hasPermission(Permissions.ADMIN_EDIT) }.getOrDefault(false)
        return runCatching { result.get(1L, TimeUnit.SECONDS) }.getOrDefault(false)
    }

    private fun evaluateAccess(caller: Caller): Pair<SaveDecision, Player?> {
        val online = plugin.server.onlinePlayers
        val matched = caller.clientIp?.let { clientIp ->
            online.filter { EditorGuard.ipsMatch(runCatching { it.address?.address?.hostAddress }.getOrNull(), clientIp) }.singleOrNull()
        }
        val ownerStillAllowed = caller.ownerUuid?.let { uuid ->
            val player = plugin.server.getPlayer(uuid)
            player != null && hasEditPermission(player)
        } ?: true
        val adminIps = ArrayList<String>()
        val nonAdminIps = ArrayList<String>()
        for (player in online) {
            val ip = runCatching { EditorGuard.normalizeIp(player.address?.address?.hostAddress) }.getOrNull() ?: continue
            if (hasEditPermission(player)) adminIps.add(ip) else nonAdminIps.add(ip)
        }
        val decision = EditorGuard.checkSave(
            policy = plugin.config.data.editor.verifyIp,
            shared = caller.shared,
            readOnly = caller.readOnly,
            ownerIp = caller.ownerIp,
            ownerStillAllowed = ownerStillAllowed,
            clientIp = caller.clientIp,
            onlineAdminIps = adminIps,
            onlineNonAdminIps = nonAdminIps,
            relayTrustIpDisabled = caller.viaRelay && !plugin.config.data.editor.relay.trustIp,
        )
        return decision to matched
    }

    private fun info(caller: Caller): Reply {
        val [decision, matched] = evaluateAccess(caller)
        val [ipVerified, ipNotice] = when (decision) {
            SaveDecision.Allow -> true to null
            SaveDecision.ReadOnly -> false to null
            SaveDecision.PermissionRevoked -> false to "${caller.owner} no longer has ${Permissions.ADMIN_EDIT} permission to save crates."
            is SaveDecision.Hold -> if (caller.shared) {
                true to null
            } else {
                false to "IP check (${decision.reason}): your browser IP does not match an online admin in-game. Edits can still be submitted, but saves will be held in /xcrates edits until approved in-game."
            }
        }
        val packFile = packs.pack()
        return json(
            200,
            InfoReply(
                plugin = plugin.name,
                version = plugin.pluginMeta.version,
                serverVersion = plugin.server.minecraftVersion,
                owner = caller.owner,
                shared = caller.shared,
                readOnly = caller.readOnly,
                autoReload = caller.autoReload,
                initialCrate = caller.initialCrate,
                crates = files.listCrates(),
                animations = files.listAnimations(),
                builtinAnimations = Validation.BUILTIN_ANIMATIONS.sorted(),
                providedAnimations = CrateRegistry.DEFAULT_ANIMATION_NAMES.sorted(),
                pack = packFile != null || packs.packUrl() != null,
                packSize = packFile?.let { runCatching { Files.size(it) }.getOrNull() },
                packHash = packs.packHash(),
                packUrl = packs.packUrl(),
                redeemAvailable = plugin.redeemHook != null,
                economyAvailable = plugin.economyHook != null,
                ipVerified = ipVerified,
                ipNotice = ipNotice,
                clientName = matched?.name,
            ),
        )
    }

    private fun registries(): Reply {
        val staticRegs = cachedStaticRegistries ?: run {
            val access = RegistryAccess.registryAccess()
            fun <T : Keyed> keys(key: RegistryKey<T>): List<String> = runCatching {
                access.getRegistry(key).keyStream().map { it.value() }.toList().sorted()
            }.getOrDefault([])
            mapOf(
                "materials"      to Material.entries.filter { it.isItem && !it.isLegacy }.map { it.key.key }.sorted(),
                "blocks"         to Material.entries.filter { it.isBlock && !it.isLegacy }.map { it.key.key }.sorted(),
                "sounds"         to keys(RegistryKey.SOUND_EVENT),
                "particles"      to Particle.entries.map { it.key.key }.sorted(),
                "enchantments"   to keys(RegistryKey.ENCHANTMENT),
                "entities"       to keys(RegistryKey.ENTITY_TYPE),
                "potionEffects"  to keys(RegistryKey.MOB_EFFECT),
                "attributes"     to keys(RegistryKey.ATTRIBUTE),
                "bannerPatterns" to keys(RegistryKey.BANNER_PATTERN),
            ).also { cachedStaticRegistries = it }
        }

        return json(
            200,
            RegistriesReply(
                staticRegs + mapOf(
                    "worlds"     to runCatching { Bukkit.getWorlds().map { it.name }.sorted() }.getOrDefault([]),
                    "menus"      to plugin.menuHook.menus,
                    "vouchers"   to runCatching { plugin.redeemHook?.vouchers?.sorted() ?: [] }.getOrDefault([]),
                    "currencies" to (plugin.economyHook?.currencies() ?: []),

                    "extensionAnimations"     to plugin.extensionRegistry.animationIds.toList(),
                    "extensionEffects"        to plugin.extensionRegistry.effectIds.toList(),
                    "extensionAmbientEffects" to plugin.extensionRegistry.ambientEffectIds.toList(),
                    "extensionBehaviors"      to plugin.extensionRegistry.behaviorIds.toList(),
                )
            ),
            cache = "private, max-age=60",
        )
    }

    private fun handlePack(call: Call): Reply {
        val file = packs.pack() ?: return json(404, ErrorReply("No server resource pack found"))
        val size = Files.size(file)
        val part = call.range?.let { byteRange(it, size) }
        if (call.range != null && part == null) {
            return Reply(
                status = 416,
                body = Wire.write(ErrorReply("Requested byte range is outside the pack")).toByteArray(Charsets.UTF_8),
                type = JSON,
                headers = mapOf("Content-Range" to "bytes */$size"),
            )
        }
        if (part == null) return Reply(status = 200, type = "application/zip", cache = "private, max-age=300", file = file)
        val bytes = Files.newByteChannel(file).use { channel ->
            channel.position(part.first)
            ByteBuffer.allocate((part.last - part.first + 1).toInt()).also { buf ->
                while (buf.hasRemaining() && channel.read(buf) >= 0) { /* fill buffer */ }
            }.array()
        }
        return Reply(
            status = 206,
            body = bytes,
            type = "application/zip",
            cache = "private, max-age=300",
            headers = mapOf("Content-Range" to "bytes ${part.first}-${part.last}/$size"),
        )
    }

    private fun handleSkin(call: Call): Reply {
        val params = LinkedHashMap<String, String>()
        if (!call.query.isNullOrEmpty()) {
            for (entry in call.query.split('&')) {
                val eq = entry.indexOf('=').takeIf { it > 0 } ?: continue
                val value = runCatching { URLDecoder.decode(entry.substring(eq + 1), Charsets.UTF_8) }.getOrNull()
                    ?: return json(400, ErrorReply("Malformed query parameter"))
                params[entry.substring(0, eq)] = value
            }
        }
        val raw = params["url"] ?: return json(400, ErrorReply("Missing url parameter"))
        val uri = skinAddress(raw) ?: return json(400, ErrorReply("Only skins on textures.minecraft.net can be fetched"))
        val bytes = runCatching {
            Http.getChecked(uri, Duration.ofSeconds(8), MAX_SKIN) { skinAddress(it.toString()) != null }
        }.getOrNull() ?: return json(404, ErrorReply("The skin could not be fetched"))
        return Reply(status = 200, body = bytes, type = "image/png", cache = "max-age=86400")
    }

    private fun handleCrate(call: Call, caller: Caller, rest: String): Reply {
        val isCheck = rest.endsWith("/check")
        val rawId = decodeSegment(if (isCheck) rest.removeSuffix("/check") else rest)
        val id = files.cleanId(rawId) ?: return json(400, ErrorReply("Invalid crate id '$rawId'"))

        return when {
            call.method == "GET" && !isCheck -> {
                val [crateJson, yaml] = runCatching { files.readCrate(id) }.getOrElse {
                    plugin.logger.warning("Failed to read crate '$id' for editor: ${it.message}")
                    return json(500, ErrorReply("Failed to read crate '$id'"))
                } ?: return json(404, ErrorReply("Crate '$id' does not exist"))
                json(200, CrateDocumentReply(id, crateJson, yaml))
            }

            call.method == "POST" && isCheck -> {
                val req = Wire.read<CrateWriteRequest>(call.body.decodeToString())
                    ?: return json(400, ErrorReply("Malformed JSON request"))
                val crate = runCatching { files.decodeCrate(req.crate, req.yaml) }.getOrElse {
                    return json(422, ErrorReply(it.message ?: "Could not parse crate"))
                }
                json(200, ProblemsReply(files.validateCrate(id, crate).map { it.toDto() }))
            }

            call.method == "PUT" && !isCheck -> {
                val [decision, matched] = evaluateAccess(caller)
                if (decision == SaveDecision.ReadOnly) return json(403, ErrorReply("This link is read-only"))
                if (decision == SaveDecision.PermissionRevoked) {
                    return json(403, ErrorReply("${caller.owner} no longer has permission to save crates"))
                }
                val req = Wire.read<CrateWriteRequest>(call.body.decodeToString())
                    ?: return json(400, ErrorReply("Malformed JSON request"))
                val crate = runCatching { files.decodeCrate(req.crate, req.yaml) }.getOrElse {
                    return json(422, ErrorReply(it.message ?: "Could not parse crate"))
                }
                val problems = files.validateCrate(id, crate)
                val dtos = problems.map { it.toDto() }
                problems.firstOrNull { it.severity == Severity.ERROR }?.let {
                    return json(422, ErrorReply("${it.path}: ${it.message}"))
                }
                if (decision is SaveDecision.Hold) {
                    val scan = EditorGuard.scanPrivilegedCommands(crate)
                    val edit = pending.addCrate(
                        from = matched?.name ?: caller.from,
                        name = id,
                        crate = crate,
                        problems = problems.map { "${it.path}: ${it.message}" },
                        clientIp = caller.clientIp,
                        reason = decision.reason,
                        privileged = scan.items,
                        privilegedTotal = scan.total,
                        sourceKey = caller.clientIp ?: caller.owner,
                    )
                    notifyPending(edit)
                    return json(202, HeldReply(dtos, held = true, id = edit.id, reason = decision.reason))
                }
                files.saveCrate(id, crate)
                if (caller.autoReload) {
                    plugin.runTask {
                        plugin.reload()
                        notifySaved("crate", id, "reloaded")
                    }
                } else {
                    plugin.runTask { notifySaved("crate", id, "run /xcrates reload to apply") }
                }
                json(200, SavedReply(dtos, reloaded = caller.autoReload))
            }

            call.method == "DELETE" && !isCheck -> {
                val [decision, _] = evaluateAccess(caller)
                if (decision != SaveDecision.Allow) return json(403, ErrorReply("Deleting files requires a verified admin session"))
                if (!files.deleteCrate(id)) return json(404, ErrorReply("Crate '$id' does not exist"))
                if (caller.autoReload) plugin.runTask { plugin.reload() }
                json(200, SavedReply([], reloaded = caller.autoReload))
            }

            else -> json(405, ErrorReply("Method not allowed"))
        }
    }

    private fun handleAnimation(call: Call, caller: Caller, rest: String): Reply {
        val isCheck = rest.endsWith("/check")
        val rawId = decodeSegment(if (isCheck) rest.removeSuffix("/check") else rest)
        val id = files.cleanId(rawId) ?: return json(400, ErrorReply("Invalid animation id '$rawId'"))

        return when {
            call.method == "GET" && !isCheck -> {
                val [animJson, yaml] = runCatching { files.readAnimation(id) }.getOrElse {
                    plugin.logger.warning("Failed to read animation '$id' for editor: ${it.message}")
                    return json(500, ErrorReply("Failed to read animation '$id'"))
                } ?: return json(404, ErrorReply("Animation '$id' does not exist"))
                json(200, AnimationDocumentReply(id, animJson, yaml))
            }

            call.method == "POST" && isCheck -> {
                val req = Wire.read<AnimationWriteRequest>(call.body.decodeToString())
                    ?: return json(400, ErrorReply("Malformed JSON request"))
                val anim = runCatching { files.decodeAnimation(req.animation, req.yaml) }.getOrElse {
                    return json(422, ErrorReply(it.message ?: "Could not parse animation"))
                }
                json(200, ProblemsReply(files.validateAnimation(id, anim).map { it.toDto() }))
            }

            call.method == "PUT" && !isCheck -> {
                val [decision, matched] = evaluateAccess(caller)
                if (decision == SaveDecision.ReadOnly) return json(403, ErrorReply("This link is read-only"))
                if (decision == SaveDecision.PermissionRevoked) {
                    return json(403, ErrorReply("${caller.owner} no longer has permission to save animations"))
                }
                val req = Wire.read<AnimationWriteRequest>(call.body.decodeToString())
                    ?: return json(400, ErrorReply("Malformed JSON request"))
                val anim = runCatching { files.decodeAnimation(req.animation, req.yaml) }.getOrElse {
                    return json(422, ErrorReply(it.message ?: "Could not parse animation"))
                }
                val problems = files.validateAnimation(id, anim)
                val dtos = problems.map { it.toDto() }
                problems.firstOrNull { it.severity == Severity.ERROR }?.let {
                    return json(422, ErrorReply("${it.path}: ${it.message}"))
                }
                if (decision is SaveDecision.Hold) {
                    val edit = pending.addAnimation(
                        from = matched?.name ?: caller.from,
                        name = id,
                        animation = anim,
                        problems = problems.map { "${it.path}: ${it.message}" },
                        clientIp = caller.clientIp,
                        reason = decision.reason,
                        sourceKey = caller.clientIp ?: caller.owner,
                    )
                    notifyPending(edit)
                    return json(202, HeldReply(dtos, held = true, id = edit.id, reason = decision.reason))
                }
                files.saveAnimation(id, anim)
                if (caller.autoReload) {
                    plugin.runTask {
                        plugin.reload()
                        notifySaved("animation", id, "reloaded")
                    }
                } else {
                    plugin.runTask { notifySaved("animation", id, "run /xcrates reload to apply") }
                }
                json(200, SavedReply(dtos, reloaded = caller.autoReload))
            }

            call.method == "DELETE" && !isCheck -> {
                val [decision, _] = evaluateAccess(caller)
                if (decision != SaveDecision.Allow) return json(403, ErrorReply("Deleting files requires a verified admin session"))
                if (!files.deleteAnimation(id)) return json(404, ErrorReply("Animation '$id' does not exist"))
                if (caller.autoReload) plugin.runTask { plugin.reload() }
                json(200, SavedReply([], reloaded = caller.autoReload))
            }

            else -> json(405, ErrorReply("Method not allowed"))
        }
    }

    private fun notifyPending(edit: PendingEdits.Edit) {
        val label = "${edit.kind.name.lowercase()}/${edit.name}"
        val privSuffix = if (edit.privilegedTotal > 0) " &c[${edit.privilegedTotal} privileged cmd(s) — run /xcrates edits inspect ${edit.id}]" else ""
        val msg = plugin.messageConfig.data.editor.pendingHeld(plugin.filler, edit.id, label, edit.from) + privSuffix
        for (player in Bukkit.getOnlinePlayers()) {
            player.runTask(plugin) { if (player.hasPermission(Permissions.ADMIN_EDIT)) player.send(msg) }
        }
        plugin.runTask { Bukkit.getConsoleSender().info(msg) }
    }

    private fun notifySaved(kind: String, id: String, note: String) {
        val msg = plugin.messageConfig.data.editor.webSaved(plugin.filler, kind, id, note)
        for (player in Bukkit.getOnlinePlayers()) {
            player.runTask(plugin) { if (player.hasPermission(Permissions.ADMIN_EDIT)) player.send(msg) }
        }
    }

    private fun ConfigProblem.toDto(): ProblemDto = ProblemDto(path, message, severity.name)

    private inline fun <reified T> json(status: Int, payload: T, cache: String? = "no-store"): Reply =
        Reply(status, Wire.write(payload).toByteArray(Charsets.UTF_8), JSON, cache)

    private fun decodeSegment(segment: String): String =
        runCatching { URLDecoder.decode(segment, Charsets.UTF_8) }.getOrDefault(segment)

    companion object {
        const val MAX_BODY = 2 * 1024 * 1024
        const val MAX_PART = 4 * 1024 * 1024
        private const val MAX_SKIN = 256 * 1024
        private const val JSON = "application/json; charset=utf-8"
        private val SKIN_PATH = Regex("/texture/[0-9a-f]{16,128}")
        private val BYTE_RANGE = Regex("bytes=(\\d+)-(\\d*)")

        /** Parses `Range: bytes=<first>-<last>` capped to [MAX_PART] and [size]. */
        fun byteRange(header: String, size: Long): LongRange? {
            val match = BYTE_RANGE.matchEntire(header.trim()) ?: return null
            val first = match.groupValues[1].toLongOrNull() ?: return null
            val last = match.groupValues[2].toLongOrNull() ?: (size - 1)
            if (first >= size || last < first) return null
            return first..minOf(last, size - 1, first + MAX_PART - 1)
        }

        /** Allowlists only `https://textures.minecraft.net/texture/<hex>` (prevents SSRF). */
        fun skinAddress(text: String): URI? {
            val uri = runCatching { URI(text.replaceFirst("http://", "https://")) }.getOrNull() ?: return null
            if (uri.scheme != "https" || uri.host != "textures.minecraft.net" || uri.port != -1 || uri.userInfo != null) return null
            if (uri.rawQuery != null || uri.rawFragment != null || !SKIN_PATH.matches(uri.rawPath)) return null
            return uri
        }
    }
}
