package io.github.vidpro.ai.mcp

import android.content.Context
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

data class McpLogEntry(
    val id: String = UUID.randomUUID().toString().take(8),
    val timeLabel: String,
    val clientIp: String,
    val method: String,
    val ok: Boolean,
)

data class McpServerSnapshot(
    val isRunning: Boolean = false,
    val port: Int = McpConfigStore.DEFAULT_PORT,
    val activeSseClients: Int = 0,
    val lastError: String? = null,
    val logs: List<McpLogEntry> = emptyList(),
)

/**
 * Pure-Kotlin HTTP/1.1 + Streamable HTTP + Legacy SSE server implementing
 * the Model Context Protocol (MCP) locally on the device without external server deps.
 */
class VidproMcpHttpServer(
    private val router: VidproMcpToolRouter,
) {
    private companion object {
        const val MAX_BODY_BYTES = 4 * 1024 * 1024
        const val MAX_LOGS = 40
    }

    private class SseClient(
        val id: String,
        val socket: Socket,
        val out: OutputStream,
    ) {
        private val writeLock = Any()

        fun sendEvent(eventName: String?, data: String): Boolean = synchronized(writeLock) {
            return runCatching {
                val sb = StringBuilder()
                if (!eventName.isNullOrBlank()) sb.append("event: ").append(eventName).append("\n")
                data.lineSequence().forEach { line ->
                    sb.append("data: ").append(line).append("\n")
                }
                sb.append("\n")
                out.write(sb.toString().toByteArray(StandardCharsets.UTF_8))
                out.flush()
                true
            }.getOrDefault(false)
        }

        fun sendComment(comment: String): Boolean = synchronized(writeLock) {
            return runCatching {
                out.write(": $comment\n\n".toByteArray(StandardCharsets.UTF_8))
                out.flush()
                true
            }.getOrDefault(false)
        }

        fun closeQuietly() {
            runCatching { socket.close() }
        }
    }

    private val _state = MutableStateFlow(McpServerSnapshot())
    val state: StateFlow<McpServerSnapshot> = _state.asStateFlow()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptScope: CoroutineScope? = null
    @Volatile private var acceptJob: Job? = null
    @Volatile private var authToken: String = ""
    @Volatile private var requireAuth: Boolean = true

    private val sseClients = ConcurrentHashMap<String, SseClient>()
    private val streamableSessions = ConcurrentHashMap<String, Long>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun start(
        port: Int = McpConfigStore.DEFAULT_PORT,
        bearerToken: String,
        requireAuth: Boolean = true,
    ): Result<Int> {
        if (_state.value.isRunning && serverSocket != null && !serverSocket!!.isClosed) {
            updateSecurity(bearerToken, requireAuth)
            return Result.success(_state.value.port)
        }
        stop()
        this.authToken = bearerToken.trim()
        this.requireAuth = requireAuth

        return runCatching {
            val requestedPort = if (port == 0) 0 else port.coerceIn(1024, 65535)
            val ss = ServerSocket(requestedPort, 32, InetAddress.getByName("0.0.0.0")).apply {
                reuseAddress = true
            }
            val actualPort = ss.localPort
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            serverSocket = ss
            acceptScope = scope

            _state.update {
                it.copy(
                    isRunning = true,
                    port = actualPort,
                    activeSseClients = 0,
                    lastError = null,
                )
            }

            acceptJob = scope.launch {
                while (isActive && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: IOException) {
                        break
                    }
                    launch { handleConnection(client) }
                }
            }
            actualPort
        }.onFailure { err ->
            _state.update {
                it.copy(
                    isRunning = false,
                    lastError = err.localizedMessage ?: "Gagal membuka port $port.",
                )
            }
        }
    }

    fun updateSecurity(bearerToken: String, requireAuth: Boolean) {
        this.authToken = bearerToken.trim()
        this.requireAuth = requireAuth
    }

    @Synchronized
    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        runCatching { acceptScope?.cancel() }
        acceptScope = null
        sseClients.values.forEach { it.closeQuietly() }
        sseClients.clear()
        streamableSessions.clear()
        _state.update {
            it.copy(
                isRunning = false,
                activeSseClients = 0,
            )
        }
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList()) }
    }

    private suspend fun handleConnection(socket: Socket) {
        val clientIp = socket.inetAddress?.hostAddress.orEmpty().ifBlank { "local" }
        var keepOpenForSse = false
        try {
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream())
            val out = socket.getOutputStream()

            val req = readHttpRequest(input) ?: run {
                socket.close()
                return
            }

            if (req.method == "OPTIONS") {
                writeHttpResponse(out, 204, "No Content", "text/plain; charset=utf-8", ByteArray(0))
                return
            }

            if (req.path == "/health" && req.method == "GET") {
                val health = JSONObject()
                    .put("ok", true)
                    .put("name", VidproMcpToolRouter.SERVER_NAME)
                    .put("version", VidproMcpToolRouter.SERVER_VERSION)
                    .put("port", _state.value.port)
                    .toString()
                writeJsonResponse(out, 200, "OK", health)
                return
            }

            if (!isAuthorized(req)) {
                appendLog(clientIp, "${req.method} ${req.path} (401 Unauthorized)", ok = false)
                val errJson = JSONObject()
                    .put("error", "Unauthorized")
                    .put("message", "Bearer token tidak cocok atau belum diisi.")
                    .toString()
                writeJsonResponse(
                    out = out,
                    code = 401,
                    reason = "Unauthorized",
                    jsonBody = errJson,
                    extraHeaders = mapOf("WWW-Authenticate" to "Bearer"),
                )
                return
            }

            when {
                req.path == "/mcp" && req.method == "POST" -> {
                    val sessionId = req.headers["mcp-session-id"]?.takeIf { it.isNotBlank() }
                        ?: UUID.randomUUID().toString()
                    streamableSessions[sessionId] = System.currentTimeMillis()

                    val rpc = router.handleJsonRpcPayload(req.bodyText)
                    appendLog(clientIp, rpc.methodLabel, ok = !rpc.isError)

                    val headers = mapOf("Mcp-Session-Id" to sessionId)
                    if (rpc.responseJson == null) {
                        writeHttpResponse(out, 202, "Accepted", "application/json; charset=utf-8", ByteArray(0), headers)
                    } else {
                        writeJsonResponse(out, 200, "OK", rpc.responseJson, headers)
                    }
                }

                req.path == "/mcp" && req.method == "DELETE" -> {
                    val sessionId = req.headers["mcp-session-id"].orEmpty()
                    if (sessionId.isNotBlank()) streamableSessions.remove(sessionId)
                    writeJsonResponse(out, 200, "OK", JSONObject().put("closed", true).toString())
                }

                (req.path == "/sse" || req.path == "/mcp") && req.method == "GET" -> {
                    keepOpenForSse = true
                    socket.soTimeout = 0
                    val sessionId = UUID.randomUUID().toString().take(12)
                    val sseHeaders = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: text/event-stream; charset=utf-8\r\n")
                        append("Cache-Control: no-cache\r\n")
                        append("Connection: keep-alive\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Access-Control-Allow-Headers: Authorization, Content-Type, Accept, Mcp-Session-Id\r\n")
                        append("\r\n")
                    }
                    out.write(sseHeaders.toByteArray(StandardCharsets.UTF_8))
                    out.flush()

                    val sseClient = SseClient(sessionId, socket, out)
                    sseClients[sessionId] = sseClient
                    _state.update { it.copy(activeSseClients = sseClients.size) }
                    appendLog(clientIp, "SSE Connected ($sessionId)", ok = true)

                    val tokenSuffix = if (requireAuth && authToken.isNotBlank() && req.queryParams["token"] == authToken) {
                        "&token=$authToken"
                    } else {
                        ""
                    }
                    sseClient.sendEvent("endpoint", "/messages?sessionId=$sessionId$tokenSuffix")

                    try {
                        while (!socket.isClosed && _state.value.isRunning) {
                            delay(12_000L)
                            if (!sseClient.sendComment("keepalive")) break
                        }
                    } finally {
                        sseClients.remove(sessionId)
                        _state.update { it.copy(activeSseClients = sseClients.size) }
                        sseClient.closeQuietly()
                    }
                }

                req.path == "/messages" && req.method == "POST" -> {
                    val sessionId = req.queryParams["sessionId"].orEmpty()
                    val rpc = router.handleJsonRpcPayload(req.bodyText)
                    appendLog(clientIp, rpc.methodLabel, ok = !rpc.isError)
                    val targetSse = if (sessionId.isNotBlank()) sseClients[sessionId] else null
                    if (targetSse != null) {
                        if (rpc.responseJson != null) {
                            targetSse.sendEvent("message", rpc.responseJson)
                        }
                        writeHttpResponse(out, 202, "Accepted", "text/plain; charset=utf-8", "Accepted".toByteArray())
                    } else {
                        if (rpc.responseJson == null) {
                            writeHttpResponse(out, 202, "Accepted", "application/json; charset=utf-8", ByteArray(0))
                        } else {
                            writeJsonResponse(out, 200, "OK", rpc.responseJson)
                        }
                    }
                }

                else -> {
                    val notFound = JSONObject()
                        .put("error", "Not Found")
                        .put("hint", "Gunakan POST /mcp (Streamable HTTP) atau GET /sse (SSE)")
                        .toString()
                    writeJsonResponse(out, 404, "Not Found", notFound)
                }
            }
        } catch (_: Throwable) {
            // Client disconnected or malformed request
        } finally {
            if (!keepOpenForSse) {
                runCatching { socket.close() }
            }
        }
    }

    private fun isAuthorized(req: ParsedHttpRequest): Boolean {
        if (!requireAuth || authToken.isBlank()) return true
        val headerAuth = req.headers["authorization"].orEmpty().trim()
        val bearer = if (headerAuth.startsWith("Bearer ", ignoreCase = true)) {
            headerAuth.substring(7).trim()
        } else {
            ""
        }
        val queryToken = req.queryParams["token"].orEmpty().trim()
        return bearer == authToken || queryToken == authToken
    }

    private fun appendLog(clientIp: String, method: String, ok: Boolean) {
        val entry = McpLogEntry(
            timeLabel = timeFmt.format(Date()),
            clientIp = clientIp,
            method = method,
            ok = ok,
        )
        _state.update { cur ->
            cur.copy(logs = (listOf(entry) + cur.logs).take(MAX_LOGS))
        }
    }

    private data class ParsedHttpRequest(
        val method: String,
        val path: String,
        val queryParams: Map<String, String>,
        val headers: Map<String, String>,
        val bodyText: String,
    )

    private fun readHttpRequest(input: BufferedInputStream): ParsedHttpRequest? {
        val requestLine = readAsciiLine(input) ?: return null
        if (requestLine.isBlank()) return null
        val parts = requestLine.split(" ")
        if (parts.size < 2) return null

        val method = parts[0].uppercase(Locale.US)
        val rawTarget = parts[1]
        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val queryStr = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""
        val queryParams = parseQueryParams(queryStr)

        val headers = HashMap<String, String>()
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase(Locale.US)
                val value = line.substring(colon + 1).trim()
                headers[key] = value
            }
        }

        val transferEncoding = headers["transfer-encoding"].orEmpty().lowercase(Locale.US)
        val bodyBytes = when {
            transferEncoding.contains("chunked") -> readChunkedBody(input)
            else -> {
                val len = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY_BYTES) ?: 0
                if (len > 0) readExactBytes(input, len) else ByteArray(0)
            }
        }

        return ParsedHttpRequest(
            method = method,
            path = path,
            queryParams = queryParams,
            headers = headers,
            bodyText = String(bodyBytes, StandardCharsets.UTF_8),
        )
    }

    private fun readAsciiLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else String(out.toByteArray(), StandardCharsets.ISO_8859_1).trimEnd('\r')
            }
            if (b == '\n'.code) {
                val raw = out.toByteArray()
                val len = if (prev == '\r'.code && raw.isNotEmpty()) raw.size - 1 else raw.size
                return String(raw, 0, len, StandardCharsets.ISO_8859_1)
            }
            out.write(b)
            prev = b
            if (out.size() > 32 * 1024) break
        }
        return String(out.toByteArray(), StandardCharsets.ISO_8859_1)
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buf, offset, count - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == count) buf else buf.copyOf(offset)
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input) ?: break
            val hex = sizeLine.substringBefore(';').trim()
            val chunkSize = hex.toIntOrNull(16) ?: break
            if (chunkSize <= 0) {
                // consume trailing CRLF / trailer headers until blank line
                while (true) {
                    val trailer = readAsciiLine(input)
                    if (trailer.isNullOrEmpty()) break
                }
                break
            }
            if (out.size() + chunkSize > MAX_BODY_BYTES) break
            out.write(readExactBytes(input, chunkSize))
            readAsciiLine(input) // trailing CRLF after chunk
        }
        return out.toByteArray()
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val out = HashMap<String, String>()
        query.split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrDefault(pair.substring(0, eq))
                val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault(pair.substring(eq + 1))
                out[k] = v
            }
        }
        return out
    }

    private fun writeJsonResponse(
        out: OutputStream,
        code: Int,
        reason: String,
        jsonBody: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        writeHttpResponse(
            out = out,
            code = code,
            reason = reason,
            contentType = "application/json; charset=utf-8",
            bodyBytes = jsonBody.toByteArray(StandardCharsets.UTF_8),
            extraHeaders = extraHeaders,
        )
    }

    private fun writeHttpResponse(
        out: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        bodyBytes: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val headerStr = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Connection: close\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Authorization, Content-Type, Accept, Mcp-Session-Id\r\n")
            append("Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n")
            extraHeaders.forEach { (k, v) ->
                append(k).append(": ").append(v).append("\r\n")
            }
            append("\r\n")
        }
        out.write(headerStr.toByteArray(StandardCharsets.ISO_8859_1))
        if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
        out.flush()
    }
}

/**
 * Process-wide singleton holding the active Vidpro MCP Server instance.
 */
object VidproMcpServerRuntime {
    @Volatile
    private var serverInstance: VidproMcpHttpServer? = null

    private fun ensureServer(context: Context): VidproMcpHttpServer {
        val existing = serverInstance
        if (existing != null) return existing
        return synchronized(this) {
            serverInstance ?: VidproMcpHttpServer(
                VidproMcpToolRouter(AndroidMcpStudioDelegate(context.applicationContext)),
            ).also { serverInstance = it }
        }
    }

    fun state(context: Context): StateFlow<McpServerSnapshot> = ensureServer(context).state

    fun startDirect(context: Context): Result<Int> {
        val appCtx = context.applicationContext
        val port = McpConfigStore.getPort(appCtx)
        val token = McpConfigStore.getOrCreateToken(appCtx)
        val reqAuth = McpConfigStore.isAuthRequired(appCtx)
        return ensureServer(appCtx).start(port = port, bearerToken = token, requireAuth = reqAuth)
    }

    fun stopDirect(context: Context) {
        serverInstance?.stop()
    }

    fun refreshSecurity(context: Context) {
        val appCtx = context.applicationContext
        val token = McpConfigStore.getOrCreateToken(appCtx)
        val reqAuth = McpConfigStore.isAuthRequired(appCtx)
        serverInstance?.updateSecurity(token, reqAuth)
    }

    fun clearLogs() {
        serverInstance?.clearLogs()
    }
}
