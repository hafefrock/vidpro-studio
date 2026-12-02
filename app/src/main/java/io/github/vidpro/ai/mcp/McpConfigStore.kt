package io.github.vidpro.ai.mcp

import android.content.Context
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local settings, bearer token, LAN IP discovery, and MCP client config snippet
 * generators for the built-in Vidpro Studio MCP HTTP/SSE Server.
 * Requires zero cloud accounts or registration.
 */
object McpConfigStore {
    private const val PREFS_NAME = "vidpro_mcp_prefs"
    private const val KEY_PORT = "mcp_port"
    private const val KEY_TOKEN = "mcp_bearer_token"
    private const val KEY_REQUIRE_AUTH = "mcp_require_auth"

    const val DEFAULT_PORT = 8765
    private const val TOKEN_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    fun getPort(context: Context): Int {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_PORT, DEFAULT_PORT)
        return raw.coerceIn(1024, 65535)
    }

    fun savePort(context: Context, port: Int): Int {
        val safe = port.coerceIn(1024, 65535)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_PORT, safe)
            .apply()
        return safe
    }

    fun isAuthRequired(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_REQUIRE_AUTH, true)

    fun setAuthRequired(context: Context, required: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_REQUIRE_AUTH, required)
            .apply()
    }

    fun getOrCreateToken(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_TOKEN, "").orEmpty().trim()
        if (existing.length >= 12) return existing
        val generated = generateRandomToken()
        prefs.edit().putString(KEY_TOKEN, generated).apply()
        return generated
    }

    fun regenerateToken(context: Context): String {
        val generated = generateRandomToken()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TOKEN, generated)
            .apply()
        return generated
    }

    fun generateRandomToken(length: Int = 20): String {
        val rng = SecureRandom()
        val body = CharArray(length) { TOKEN_CHARS[rng.nextInt(TOKEN_CHARS.length)] }.concatToString()
        return "vp_$body"
    }

    fun maskedToken(token: String): String {
        if (token.length <= 8) return "••••••••"
        return "${token.take(5)}••••••••${token.takeLast(4)}"
    }

    fun resolveLocalLanIps(): List<String> = runCatching {
        val ips = mutableListOf<String>()
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        while (ifaces.hasMoreElements()) {
            val iface = ifaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress.orEmpty()
                    if (host.isNotBlank()) ips.add(host)
                }
            }
        }
        ips.distinct()
    }.getOrDefault(emptyList())

    fun buildDirectHttpConfigJson(url: String, token: String, requireAuth: Boolean): String {
        val serverObj = JSONObject()
            .put("type", "http")
            .put("url", url)
        if (requireAuth && token.isNotBlank()) {
            serverObj.put("headers", JSONObject().put("Authorization", "Bearer $token"))
        }
        return JSONObject()
            .put("mcpServers", JSONObject().put("vidpro-studio", serverObj))
            .toString(2)
    }

    fun buildClaudeDesktopBridgeConfigJson(url: String, token: String, requireAuth: Boolean): String {
        val args = JSONArray()
            .put("-y")
            .put("mcp-remote")
            .put(url)
        if (requireAuth && token.isNotBlank()) {
            args.put("--header")
            args.put("Authorization:Bearer $token")
        }
        val serverObj = JSONObject()
            .put("command", "npx")
            .put("args", args)
        return JSONObject()
            .put("mcpServers", JSONObject().put("vidpro-studio", serverObj))
            .toString(2)
    }
}
