package mc.xalitoria.crates.paper.editor

import mc.xalitoria.crates.paper.XaliCrates
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.net.http.WebSocketHandshakeException
import java.nio.file.Files
import java.time.Duration
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * Connects the XaliCrates web editor through an outbound relay (compatible with `menu/relay`).
 * Uses a 12-char base64url code in the URL fragment (`#<code>`), expanding to an opaque 22-char session ID and
 * 256-bit AES-GCM key via [RelayCrypto.derive].
 */
internal class EditorRelay(
    private val plugin: XaliCrates,
    private val api: EditorApi,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Active encrypted relay tunnel session bridging browser edits to this server. */
    class Share(
        val owner: String,
        val id: String,
        val secret: String,
        val key: SecretKeySpec,
        val expires: Long,
        val readOnly: Boolean = false,
        val shared: Boolean = true,
        val autoReload: Boolean = false,
        val initialCrate: String? = null,
        val ownerIp: String? = null,
        val ownerUuid: UUID? = null,
        val relayUrl: String = "",
    ) {
        @Volatile var running = true
        @Volatile var ws: WebSocket? = null
        @Volatile var workerThread: Thread? = null
        @Volatile var startError: String? = null
        val wsSendLock = Any()
        val readySignal = CountDownLatch(1)
        val stopSignal = CountDownLatch(1)
        val seen: MutableMap<String, Long> = java.util.Collections.synchronizedMap(LinkedHashMap())
    }

    /** Result of opening a relay share session. */
    sealed interface Started {
        /** Relay connected; [link] opens the hosted web editor for [share]. */
        data class Ok(val link: String, val share: Share) : Started

        /** Relay failed to connect with [reason]. */
        data class Failed(val reason: String) : Started
    }

    private val shares = ConcurrentHashMap<String, Share>()
    // Dedicated pools so long-lived WebSocket/poll loops never starve incoming call handling.
    private val sessionWorkers = ThreadPoolExecutor(
        MAX_SHARES,
        MAX_SHARES + 4,
        60L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        { task -> Thread(task, "XaliCrates-relay-session").also { it.isDaemon = true } },
    ).apply { allowCoreThreadTimeOut(true) }
    private val callWorkers = ThreadPoolExecutor(
        8,
        32,
        60L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(256),
        { task -> Thread(task, "XaliCrates-relay-call").also { it.isDaemon = true } },
    ).apply { allowCoreThreadTimeOut(true) }

    fun active(): List<Share> = shares.values.filter { it.running }

    fun start(
        owner: String,
        crate: String?,
        readOnly: Boolean = false,
        shared: Boolean = true,
        autoReload: Boolean = false,
        ownerIp: String? = null,
        ownerUuid: UUID? = null,
    ): Started {
        val settings = plugin.config.data.editor
        val relay = settings.relay.url.trim().trimEnd('/')
        if (relay.isEmpty()) return Started.Failed("editor.relay.url is not set in config.yml")
        val relayUri = runCatching { URI(relay) }.getOrNull()
        if (relayUri == null || (relayUri.scheme != "https" && relayUri.scheme != "http") || relayUri.host.isNullOrBlank()) {
            return Started.Failed("editor.relay.url must be an http:// or https:// address")
        }
        val current = now()
        shares.values.filter { !it.running || it.expires <= current }.forEach { end(it, tell = false) }
        if (shares.size >= MAX_SHARES) {
            return Started.Failed("Too many active relay sessions ($MAX_SHARES); run /xcrates web stop or /xcrates share stop")
        }
        val minutes = settings.sessionMinutes.coerceAtLeast(1)
        var lastError = "Could not open a relay session"

        for (attempt in 1..2) {
            val code = RelayCrypto.newCode()
            val derived = RelayCrypto.derive(code)
            val created = try {
                val payload = Wire.write(RelayCreateRequest(ttl = minutes * 60, id = derived.sessionId))
                val req = HttpRequest.newBuilder(URI("$relay/s"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .also { if (settings.relay.token.isNotBlank()) it.header("Authorization", "Bearer ${settings.relay.token}") }
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build()
                val res = Http.send(req, HttpResponse.BodyHandlers.ofInputStream())
                val status = res.statusCode()
                val rawBody = res.body().use { readBounded(it, MAX_CREATE_BODY) }
                    ?: return Started.Failed("Relay returned an oversized response")
                val bodyText = rawBody.decodeToString()
                if (status == 409 && attempt == 1) continue
                if (status != 201) {
                    return Started.Failed("Relay answered $status: ${bodyText.take(120)}")
                }
                Wire.read<RelaySession>(bodyText) ?: return Started.Failed("Relay returned an invalid session response")
            } catch (e: Exception) {
                lastError = e.message ?: e::class.simpleName.orEmpty()
                return Started.Failed(lastError)
            }

            val effectiveSeconds = created.ttl?.takeIf { it > 0L }?.coerceAtMost(minutes * 60L) ?: (minutes * 60L)
            val share = Share(
                owner = owner,
                id = created.id,
                secret = created.secret,
                key = derived.key,
                expires = now() + effectiveSeconds * 1_000L,
                readOnly = readOnly,
                shared = shared,
                autoReload = autoReload,
                initialCrate = crate,
                ownerIp = EditorGuard.normalizeIp(ownerIp),
                ownerUuid = ownerUuid,
                relayUrl = relay,
            )
            shares[share.id] = share
            val submitted = runCatching {
                if (created.ws) {
                    sessionWorkers.execute { runWebSocket(relay, share) }
                } else {
                    share.readySignal.countDown()
                    sessionWorkers.execute { poll(relay, share) }
                }
            }.isSuccess
            if (!submitted) {
                end(share, tell = true)
                return Started.Failed("Relay worker pool is busy; try again shortly")
            }
            if (created.ws) {
                share.readySignal.await(5, TimeUnit.SECONDS)
                val err = share.startError
                if (err != null) {
                    end(share, tell = false)
                    return Started.Failed(err)
                }
            }
            return Started.Ok(shortLink(settings.site, relay, code), share)
        }
        return Started.Failed(lastError)
    }

    fun stop(owner: String? = null, shared: Boolean? = null): Int {
        val ending = shares.values.filter { (owner == null || it.owner == owner) && (shared == null || it.shared == shared) }
        for (share in ending) end(share, tell = true)
        return ending.size
    }

    fun close() {
        val active = shares.values.toList()
        val futures = active.map { share ->
            CompletableFuture.runAsync({ end(share, tell = true) }, callWorkers)
        }
        runCatching { CompletableFuture.allOf(*futures.toTypedArray()).get(5, TimeUnit.SECONDS) }
        for (share in active) end(share, tell = false)
        sessionWorkers.shutdownNow()
        callWorkers.shutdownNow()
    }

    private fun end(share: Share, tell: Boolean) {
        share.running = false
        share.readySignal.countDown()
        share.stopSignal.countDown()
        shares.remove(share.id)
        share.ws?.let { socket ->
            share.ws = null
            runCatching { synchronized(share.wsSendLock) { socket.sendClose(WebSocket.NORMAL_CLOSURE, "ended").get(2, TimeUnit.SECONDS) } }
        }
        share.workerThread?.takeIf { it !== Thread.currentThread() }?.interrupt()
        if (!tell) return
        val relay = share.relayUrl.ifBlank { plugin.config.data.editor.relay.url.trim().trimEnd('/') }
        if (relay.isBlank()) return
        runCatching {
            Http.send(
                HttpRequest.newBuilder(URI("$relay/s/${share.id}"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer ${share.secret}")
                    .DELETE()
                    .build(),
                HttpResponse.BodyHandlers.discarding(),
            )
        }
    }

    private fun runWebSocket(relay: String, share: Share) {
        val endpoint = wsUri(relay, share.id)
        val failures = AtomicInteger(0)
        share.workerThread = Thread.currentThread()
        try {
            while (share.running && now() < share.expires) {
                val closed = CountDownLatch(1)
                val listener = object : WebSocket.Listener {
                    private val buffer = StringBuilder()
                    private var oversized = false

                    override fun onOpen(webSocket: WebSocket) {
                        failures.set(0)
                        share.readySignal.countDown()
                        webSocket.request(1)
                    }

                    override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                        if (!oversized) {
                            if (buffer.length + data.length > MAX_WS_FRAME) {
                                oversized = true
                                buffer.setLength(0)
                            } else {
                                buffer.append(data)
                            }
                        }
                        if (last) {
                            val drop = oversized
                            oversized = false
                            val text = if (drop) "" else buffer.toString()
                            buffer.setLength(0)
                            if (!drop && text != "pong") {
                                Wire.read<RelayCall>(text)?.let { call ->
                                    val id = call.id?.takeIf { CALL_ID.matches(it) }
                                    if (id != null) {
                                        runCatching { callWorkers.execute { dispatchWsCall(relay, share, id, call, webSocket) } }
                                    }
                                }
                            }
                        }
                        webSocket.request(1)
                        return null
                    }

                    override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String?): CompletionStage<*> {
                        closed.countDown()
                        return CompletableFuture.completedFuture(null)
                    }

                    override fun onError(webSocket: WebSocket, error: Throwable) {
                        closed.countDown()
                    }
                }

                val pendingSocket = Http.newWebSocket()
                    .header("Authorization", "Bearer ${share.secret}")
                    .buildAsync(endpoint, listener)
                val socket = try {
                    pendingSocket.get(15, TimeUnit.SECONDS)
                } catch (e: Exception) {
                    pendingSocket.whenComplete { late, _ -> runCatching { late?.abort() } }
                    val handshake = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<WebSocketHandshakeException>().firstOrNull()
                    val status = handshake?.response?.statusCode()
                    if (status == 404 || status == 401) {
                        share.startError = "Relay rejected WebSocket connection (HTTP $status)"
                        share.readySignal.countDown()
                        break
                    }
                    if (status == 426 || status == 501) {
                        share.readySignal.countDown()
                        poll(relay, share)
                        return
                    }
                    val failCount = failures.incrementAndGet()
                    if (failCount == 1) {
                        val cause = generateSequence<Throwable>(e) { it.cause }.last()
                        plugin.logger.warning("Web editor relay WebSocket connect failed ($endpoint): ${cause.message ?: cause::class.simpleName}")
                    }
                    if (failCount >= 10) {
                        share.startError = "Could not connect to relay WebSocket"
                        share.readySignal.countDown()
                        break
                    }
                    val delayMs = minOf(10_000L, 1_000L shl (failCount - 1).coerceAtMost(3))
                    val stopped = try { share.stopSignal.await(delayMs, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { true }
                    if (stopped) break
                    continue
                }

                if (!share.running || now() >= share.expires) {
                    runCatching { socket.abort() }
                    break
                }
                share.ws = socket
                while (share.running && now() < share.expires) {
                    val isClosed = try { closed.await(WS_PING_SECONDS, TimeUnit.SECONDS) } catch (_: InterruptedException) { true }
                    if (isClosed) break
                    if (!share.running || now() >= share.expires) break
                    val ok = runCatching {
                        synchronized(share.wsSendLock) { socket.sendText("ping", true).get(10, TimeUnit.SECONDS) }
                    }.isSuccess
                    if (!ok) break
                }
                if (share.ws === socket) share.ws = null
                runCatching { socket.abort() }
                if (share.running && now() < share.expires) {
                    val failCount = failures.incrementAndGet()
                    if (failCount >= 10) break
                    val stopped = try { share.stopSignal.await(minOf(10_000L, 1_000L * failCount), TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { true }
                    if (stopped) break
                }
            }
        } finally {
            share.readySignal.countDown()
            if (share.workerThread === Thread.currentThread()) share.workerThread = null
            if (shares[share.id] === share) end(share, tell = share.running)
            share.running = false
        }
    }

    private fun dispatchWsCall(relay: String, share: Share, callId: String, call: RelayCall, ws: WebSocket) {
        if (!CALL_ID.matches(callId)) return
        var rawIp = call.ip
        val data = if (call.fetch) {
            runCatching {
                val req = HttpRequest.newBuilder(URI("$relay/s/${share.id}/call/$callId"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer ${share.secret}")
                    .GET()
                    .build()
                val res = Http.send(req, HttpResponse.BodyHandlers.ofInputStream())
                res.body().use { stream ->
                    if (res.statusCode() != 200) return@runCatching null
                    if (rawIp.isNullOrBlank()) rawIp = res.headers().firstValue("x-relay-client-ip").orElse(null)
                    readBounded(stream, MAX_RELAY_BODY)
                }
            }.getOrNull() ?: return
        } else {
            decodeCallData(call.data) ?: return
        }
        val clientIp = if (plugin.config.data.editor.relay.trustIp) trustedRelayIp(relay, rawIp) else null
        answer(relay, share, callId, data, ws, clientIp)
    }

    private fun poll(relay: String, share: Share) {
        var failures = 0
        while (share.running && now() < share.expires) {
            try {
                val req = HttpRequest.newBuilder(URI("$relay/s/${share.id}/poll?wait=25"))
                    .timeout(Duration.ofSeconds(40))
                    .header("Authorization", "Bearer ${share.secret}")
                    .GET()
                    .build()
                val res = Http.send(req, HttpResponse.BodyHandlers.ofInputStream())
                val status = res.statusCode()
                val body = res.body().use { stream ->
                    if (status == 200) readBounded(stream, MAX_POLL_BODY) else null
                }
                when (status) {
                    200 -> {
                        failures = 0
                        if (body == null) {
                            plugin.logger.warning("Dropped oversized polling response from relay (exceeded $MAX_POLL_BODY bytes)")
                            continue
                        }
                        for (call in Wire.read<List<RelayCall>>(body.decodeToString()).orEmpty()) {
                            val id = call.id?.takeIf { CALL_ID.matches(it) } ?: continue
                            val data = decodeCallData(call.data) ?: continue
                            val clientIp = if (plugin.config.data.editor.relay.trustIp) trustedRelayIp(relay, call.ip) else null
                            runCatching { callWorkers.execute { answer(relay, share, id, data, null, clientIp) } }
                        }
                    }
                    204 -> failures = 0
                    404 -> break
                    else -> {
                        failures++
                        if (share.stopSignal.await(3000, TimeUnit.MILLISECONDS)) break
                    }
                }
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
                if (++failures >= 20) break
                if (share.stopSignal.await(3000, TimeUnit.MILLISECONDS)) break
            }
        }
        if (shares[share.id] === share) end(share, tell = false)
        share.running = false
    }

    private fun answer(relay: String, share: Share, callId: String, data: ByteArray, ws: WebSocket?, clientIp: String? = null) {
        if (!CALL_ID.matches(callId)) return
        val reply = handle(share, data, clientIp) ?: return
        val sealed = RelayCrypto.seal(share.key, share.id, "a", Wire.write(reply).toByteArray(Charsets.UTF_8))
        if (ws != null && sealed.size <= WS_ANSWER_MAX) {
            val frame = Wire.write(RelayWsAnswer(callId, Base64.getUrlEncoder().withoutPadding().encodeToString(sealed)))
            val sent = runCatching {
                synchronized(share.wsSendLock) { ws.sendText(frame, true).get(15, TimeUnit.SECONDS) }
            }.isSuccess
            if (sent) return
        }
        runCatching {
            val req = HttpRequest.newBuilder(URI("$relay/s/${share.id}/answer/$callId"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer ${share.secret}")
                .POST(HttpRequest.BodyPublishers.ofByteArray(sealed))
                .build()
            Http.send(req, HttpResponse.BodyHandlers.discarding())
        }
    }

    internal fun handle(share: Share, data: ByteArray, clientIp: String? = null): RelayReply? {
        if (data.size > MAX_RELAY_BODY) return null
        val plain = RelayCrypto.open(share.key, share.id, "q", data) ?: return null
        val request = Wire.read<RelayRequest>(plain.decodeToString()) ?: return null
        val rid = request.rid?.takeIf { it.length in 1..64 } ?: return null
        val time = request.t ?: return null
        val current = now()
        if (abs(current - time) > FRESH) {
            plugin.logger.warning("Rejected web editor relay request due to clock skew (${abs(current - time) / 1000}s > ${FRESH / 1000}s)")
            return failure(rid, 400, "Clock skew between browser and server exceeds 2 minutes; check your system clock")
        }
        synchronized(share.seen) {
            val iter = share.seen.entries.iterator()
            while (iter.hasNext()) {
                if (current - iter.next().value > FRESH) iter.remove() else break
            }
            if (share.seen.containsKey(rid)) return null
            share.seen[rid] = current
            while (share.seen.size > MAX_SEEN) share.seen.remove(share.seen.keys.first())
        }
        val method = request.method
        val path = request.path
        if (method !in METHODS || path == null || !path.startsWith("/")) return failure(rid, 400, "Bad request")
        val bodyBytes = request.body.orEmpty().toByteArray(Charsets.UTF_8)
        if (bodyBytes.size > EditorApi.MAX_BODY) return failure(rid, 413, "Request body too large")
        val from = if (share.shared) clean(request.from) else share.owner
        val query = path.substringAfter('?', "").ifEmpty { null }
        val call = EditorApi.Call(method!!, path.substringBefore('?'), query, bodyBytes, request.range)
        val reply = try {
            api.handle(
                call,
                EditorApi.Caller(
                    owner = share.owner,
                    shared = share.shared,
                    from = from,
                    readOnly = share.readOnly,
                    autoReload = share.autoReload,
                    initialCrate = share.initialCrate,
                    ownerIp = share.ownerIp,
                    ownerUuid = share.ownerUuid,
                    clientIp = EditorGuard.normalizeIp(clientIp),
                    viaRelay = true,
                ),
            )
        } catch (e: Exception) {
            plugin.logger.warning("Web editor failed on relay request $path: ${e.message}")
            return failure(rid, 500, "The server could not answer")
        }
        val bytes = reply.file?.let { if (Files.size(it) <= MAX_ANSWER) Files.readAllBytes(it) else null }
        val tooBig = (reply.file != null && bytes == null) || reply.body.size > MAX_ANSWER
        if (tooBig) return failure(rid, 413, "Response exceeds relay limit; request a byte Range")
        return RelayReply(rid, reply.status, reply.type, Base64.getEncoder().encodeToString(bytes ?: reply.body))
    }

    private fun failure(rid: String, status: Int, message: String) = RelayReply(
        rid = rid,
        status = status,
        type = JSON,
        body = Base64.getEncoder().encodeToString(Wire.write(ErrorReply(message)).toByteArray(Charsets.UTF_8)),
    )

    companion object {
        private const val FRESH = 2 * 60_000L
        private const val MAX_SEEN = 4096
        private const val MAX_SHARES = 20
        private const val MAX_WS_FRAME = 1024 * 1024
        private const val MAX_CREATE_BODY = 64 * 1024
        internal const val MAX_RELAY_BODY = EditorApi.MAX_BODY + 256 * 1024
        internal const val MAX_POLL_BODY = 4 * 1024 * 1024
        private const val MAX_ENCODED_RELAY_BODY = ((MAX_RELAY_BODY + 2) / 3) * 4
        private const val MAX_ANSWER = 5 * 1024 * 1024
        private const val WS_ANSWER_MAX = 512 * 1024
        private const val WS_PING_SECONDS = 55L
        private const val JSON = "application/json; charset=utf-8"
        private val METHODS = setOf("GET", "PUT", "POST", "DELETE")
        val CALL_ID = Regex("[A-Za-z0-9_-]{1,64}")

        internal fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
            val bytes = stream.readNBytes(maxBytes + 1)
            return bytes.takeIf { it.size <= maxBytes }
        }

        internal fun decodeCallData(encoded: String?): ByteArray? {
            if (encoded == null || encoded.length > MAX_ENCODED_RELAY_BODY) return null
            val bytes = runCatching { Base64.getUrlDecoder().decode(encoded) }.getOrNull() ?: return null
            return bytes.takeIf { it.size <= MAX_RELAY_BODY }
        }

        internal fun trustedRelayIp(relayUrl: String, rawIp: String?): String? {
            if (rawIp.isNullOrBlank()) return null
            val uri = runCatching { URI(relayUrl) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            val safeTransport = uri.scheme == "https" || (uri.scheme == "http" && (host.equals("localhost", ignoreCase = true) || EditorGuard.isLoopback(host)))
            if (!safeTransport) return null
            return EditorGuard.normalizeIp(rawIp)
        }

        fun wsUri(relay: String, sessionId: String): URI {
            val base = relay.trimEnd('/')
            val wsBase = when {
                base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
                base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
                else -> base
            }
            return URI("$wsBase/s/$sessionId/ws")
        }

        fun clean(name: String?): String = name.orEmpty()
            .filter { !it.isISOControl() && it != '§' && it != '&' && it != '<' && it != '>' }
            .trim()
            .take(32)
            .ifEmpty { "guest" }

        fun shortLink(site: String, relay: String, code: String): String {
            val cleanSite = site.trimEnd('/')
            val cleanRelay = relay.trimEnd('/')
            return if (cleanRelay == "$cleanSite/relay") {
                "$cleanSite/#$code"
            } else {
                "$cleanSite/#$code&relay=${URLEncoder.encode(cleanRelay, Charsets.UTF_8)}"
            }
        }
    }
}
