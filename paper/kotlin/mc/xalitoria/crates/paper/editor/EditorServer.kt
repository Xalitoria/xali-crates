package mc.xalitoria.crates.paper.editor

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import mc.xalitoria.crates.paper.XaliCrates
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.io.path.fileSize

/**
 * Direct JDK HTTP endpoint for the web editor when `editor.enabled` is true in `config.yml`.
 */
internal class EditorServer(
    private val plugin: XaliCrates,
    val sessions: EditorSessions,
    val pending: PendingEdits = PendingEdits(),
) {
    val files = EditorFiles(plugin)
    val api = EditorApi(plugin, files, pending)
    private var server: HttpServer? = null
    private var executor: ExecutorService? = null
    private var watchdog: ScheduledExecutorService? = null

    val running: Boolean get() = server != null

    fun start(): String? {
        val settings = plugin.config.data.editor
        return try {
            val http = HttpServer.create(InetSocketAddress(settings.host, settings.port), 0)
            http.createContext("/v1") { exchange -> handle(exchange) }
            val pool = ThreadPoolExecutor(
                4,
                8,
                60L,
                TimeUnit.SECONDS,
                ArrayBlockingQueue(32),
                { task -> Thread(task, "XaliCrates-editor").also { it.isDaemon = true } },
            ).apply { allowCoreThreadTimeOut(true) }
            val wd = Executors.newSingleThreadScheduledExecutor { task ->
                Thread(task, "XaliCrates-editor-watchdog").also { it.isDaemon = true }
            }
            http.executor = pool
            http.start()
            executor = pool
            watchdog = wd
            server = http
            null
        } catch (e: Exception) {
            e.message ?: e::class.simpleName.orEmpty()
        }
    }

    fun stop() {
        server?.stop(0)
        server = null
        executor?.shutdownNow()
        executor = null
        watchdog?.shutdownNow()
        watchdog = null
        sessions.clear()
    }

    private fun handle(exchange: HttpExchange) {
        try {
            val editorCfg = plugin.config.data.editor
            if (!allowedHost(exchange.requestHeaders.getFirst("Host"), editorCfg)) {
                return reply(exchange, 403, Wire.write(ErrorReply("Host header is not allowed")))
            }
            val origin = exchange.requestHeaders.getFirst("Origin")
            exchange.responseHeaders.add("Access-Control-Expose-Headers", "Content-Range")
            if (origin != null && !allowed(origin)) {
                return reply(exchange, 403, Wire.write(ErrorReply("Origin is not allowed to call this editor endpoint")))
            }
            if (origin != null) {
                exchange.responseHeaders.add("Access-Control-Allow-Origin", origin)
                exchange.responseHeaders.add("Vary", "Origin")
            }
            if (exchange.requestMethod == "OPTIONS") {
                exchange.responseHeaders.add("Access-Control-Allow-Methods", "GET, PUT, POST, DELETE, OPTIONS")
                exchange.responseHeaders.add("Access-Control-Allow-Headers", "Authorization, Content-Type, Range, X-Editor-From")
                if (exchange.requestHeaders.getFirst("Access-Control-Request-Private-Network").equals("true", ignoreCase = true)) {
                    exchange.responseHeaders.add("Access-Control-Allow-Private-Network", "true")
                }
                exchange.responseHeaders.add("Access-Control-Max-Age", "600")
                return reply(exchange, 204, null)
            }

            val auth = exchange.requestHeaders.getFirst("Authorization")
            val token = auth?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")?.trim()
            val session = sessions.session(token) ?: return reply(exchange, 401, Wire.write(ErrorReply("The editor link has expired")))
            val contentLength = exchange.requestHeaders.getFirst("Content-Length")?.trim()?.toLongOrNull()
            if (contentLength != null && contentLength > EditorApi.MAX_BODY) {
                return reply(exchange, 413, Wire.write(ErrorReply("Request body too large")))
            }
            val bytes = readBodyWithTimeout(exchange, EditorApi.MAX_BODY, READ_TIMEOUT_MS)
                ?: return reply(exchange, 413, Wire.write(ErrorReply("Request body too large or timed out")))

            val path = exchange.requestURI.path.removePrefix("/v1")
            val from = if (session.shared) EditorRelay.clean(exchange.requestHeaders.getFirst("X-Editor-From") ?: session.owner) else session.owner
            val forwardedFor = exchange.requestHeaders["X-Forwarded-For"]?.joinToString(",")
            val clientIp = EditorGuard.resolveClientIp(
                remoteIp = exchange.remoteAddress?.address?.hostAddress,
                cfConnectingIp = exchange.requestHeaders.getFirst("CF-Connecting-IP"),
                forwardedFor = forwardedFor,
                trustProxy = editorCfg.trustProxy,
                trustCloudflare = editorCfg.trustCloudflare,
            )
            val caller = EditorApi.Caller(
                owner = session.owner,
                shared = session.shared,
                from = from,
                readOnly = session.readOnly,
                autoReload = session.autoReload,
                initialCrate = session.initialCrate,
                ownerIp = session.ownerIp,
                ownerUuid = session.ownerUuid,
                clientIp = clientIp,
            )
            val result = api.handle(
                EditorApi.Call(
                    method = exchange.requestMethod,
                    path = path,
                    query = exchange.requestURI.rawQuery,
                    body = bytes,
                    range = exchange.requestHeaders.getFirst("Range"),
                ),
                caller,
            )
            send(exchange, result)
        } catch (e: Exception) {
            plugin.logger.warning("Web editor HTTP request failed on ${exchange.requestURI}: ${e.message}")
            runCatching { reply(exchange, 500, Wire.write(ErrorReply("The server could not answer"))) }
        } finally {
            exchange.close()
        }
    }

    private fun send(exchange: HttpExchange, result: EditorApi.Reply) {
        exchange.responseHeaders.add("Content-Type", result.type)
        result.cache?.let { exchange.responseHeaders.add("Cache-Control", it) }
        for ([name, value] in result.headers) exchange.responseHeaders.add(name, value)
        if (result.file != null) {
            exchange.sendResponseHeaders(result.status, result.file.fileSize())
            Files.copy(result.file, exchange.responseBody)
        } else if (result.status == 204) {
            exchange.sendResponseHeaders(204, -1)
        } else {
            exchange.sendResponseHeaders(result.status, result.body.size.toLong())
            exchange.responseBody.write(result.body)
        }
    }

    private fun reply(exchange: HttpExchange, status: Int, body: String?) {
        if (body == null) {
            exchange.sendResponseHeaders(status, -1)
            return
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }

    /** Reads up to [maxBytes] from [exchange.requestBody], aborting slow connections after [timeoutMs]. */
    private fun readBodyWithTimeout(exchange: HttpExchange, maxBytes: Int, timeoutMs: Long): ByteArray? {
        val worker = Thread.currentThread()
        val cancel = watchdog?.schedule({
            runCatching { exchange.requestBody.close() }
            worker.interrupt()
        }, timeoutMs, TimeUnit.MILLISECONDS)
        return try {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val read = exchange.requestBody.read(buf)
                if (read < 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } catch (_: Exception) {
            null
        } finally {
            cancel?.cancel(false)
            Thread.interrupted()
        }
    }

    /** Rejects DNS rebinding against loopback listeners when `Host` does not match loopback or the configured public URL. */
    private fun allowedHost(hostHeader: String?, cfg: mc.xalitoria.crates.paper.data.config.MainConfig.EditorSettings): Boolean {
        if (!EditorGuard.isLoopback(cfg.host) || cfg.trustProxy) return true
        val raw = hostHeader?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val hostOnly = if (raw.startsWith("[")) raw.substringBefore("]").removePrefix("[") else raw.substringBefore(":")
        if (EditorGuard.isLoopback(hostOnly)) return true
        val pubHost = runCatching { URI(cfg.publicUrl.trim()).host }.getOrNull()
        return pubHost != null && hostOnly.equals(pubHost, ignoreCase = true)
    }

    /** The configured editor site, plus localhost only when listening on a loopback address. */
    private fun allowed(origin: String): Boolean {
        val uri = runCatching { URI(origin) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return false
        if (scheme != "http" && scheme != "https") return false
        val editorCfg = plugin.config.data.editor
        val site = runCatching { URI(editorCfg.site) }.getOrNull()
        if (site != null && !site.scheme.isNullOrBlank() && !site.host.isNullOrBlank()) {
            if (scheme.equals(site.scheme, ignoreCase = true) &&
                host.equals(site.host, ignoreCase = true) &&
                effectivePort(uri) == effectivePort(site)
            ) {
                return true
            }
        }
        return EditorGuard.isLoopback(editorCfg.host) && scheme == "http" && host.lowercase() in setOf("localhost", "127.0.0.1")
    }

    private fun effectivePort(uri: URI): Int = when {
        uri.port > 0 -> uri.port
        uri.scheme.equals("https", ignoreCase = true) -> 443
        uri.scheme.equals("http", ignoreCase = true) -> 80
        else -> -1
    }

    companion object {
        private const val READ_TIMEOUT_MS = 15_000L
    }
}
