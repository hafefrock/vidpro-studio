package io.github.vidpro.ui.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.vidpro.ai.mcp.McpConfigStore
import io.github.vidpro.ai.mcp.VidproMcpServerRuntime
import io.github.vidpro.ai.mcp.VidproMcpService
import io.github.vidpro.ai.mcp.VidproMcpToolRouter
import io.github.vidpro.ui.Glyph
import io.github.vidpro.ui.LucideIcons
import io.github.vidpro.ui.Palette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun McpServerSheet(
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
    sheetBg: Color = Palette.Panel,
    fieldBg: Color = Palette.Card,
    inkColor: Color = Palette.Text,
    mutedColor: Color = Palette.TextSecondary,
    dividerColor: Color = Palette.Divider,
) {
    BackHandler(onBack = onDismiss)
    val context = LocalContext.current
    val snapshot by VidproMcpServerRuntime.state(context).collectAsStateWithLifecycle()

    var portInput by remember { mutableStateOf(McpConfigStore.getPort(context).toString()) }
    var token by remember { mutableStateOf(McpConfigStore.getOrCreateToken(context)) }
    var revealToken by remember { mutableStateOf(false) }
    var requireAuth by remember { mutableStateOf(McpConfigStore.isAuthRequired(context)) }
    var lanIps by remember(snapshot.isRunning) { mutableStateOf(McpConfigStore.resolveLocalLanIps()) }
    var showTools by remember { mutableStateOf(false) }

    fun copyText(label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
        onToast("$label disalin")
    }

    val activePort = if (snapshot.isRunning) snapshot.port else McpConfigStore.getPort(context)
    val primaryLanIp = lanIps.firstOrNull()
    val preferredClientUrl = if (primaryLanIp != null) {
        "http://$primaryLanIp:$activePort/mcp"
    } else {
        "http://127.0.0.1:$activePort/mcp"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x73000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 700.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(sheetBg)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .testTag("mcp_server_sheet"),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(36.dp, 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(dividerColor),
            )
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "MCP Server Lokal",
                        color = inkColor,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Kontrol Vidpro dari Claude, Cursor, Antigravity PC, atau Termux • Tanpa daftar akun",
                        color = mutedColor,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(onClick = onDismiss)
                        .testTag("mcp_sheet_close"),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.X, inkColor, size = 20.dp, description = "Tutup")
                }
            }

            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Status + On/Off Card
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (snapshot.isRunning) Color(0x1628D17C) else fieldBg,
                        )
                        .border(
                            1.dp,
                            if (snapshot.isRunning) Color(0x6628D17C) else dividerColor,
                            RoundedCornerShape(14.dp),
                        )
                        .clickable {
                            if (snapshot.isRunning) {
                                VidproMcpService.stop(context)
                                onToast("MCP Server dimatikan")
                            } else {
                                val parsedPort = portInput.toIntOrNull() ?: McpConfigStore.DEFAULT_PORT
                                val savedPort = McpConfigStore.savePort(context, parsedPort)
                                portInput = savedPort.toString()
                                val res = VidproMcpService.start(context)
                                lanIps = McpConfigStore.resolveLocalLanIps()
                                res.fold(
                                    onSuccess = { p -> onToast("MCP Server aktif di port $p") },
                                    onFailure = { err -> onToast(err.localizedMessage ?: "Gagal menyalakan server") },
                                )
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("mcp_server_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (snapshot.isRunning) Color(0xFF28D17C) else mutedColor.copy(alpha = 0.45f)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (snapshot.isRunning) "Server Aktif (Port ${snapshot.port})" else "Server Nonaktif",
                            color = inkColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (snapshot.isRunning) {
                                "Siap menerima perintah MCP (${snapshot.activeSseClients} klien SSE)"
                            } else {
                                "Ketuk untuk menyalakan server HTTP & SSE lokal"
                            },
                            color = mutedColor,
                            fontSize = 11.5.sp,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(48.dp)
                            .height(28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (snapshot.isRunning) Color(0xFF28D17C) else dividerColor)
                            .padding(3.dp),
                        contentAlignment = if (snapshot.isRunning) Alignment.CenterEnd else Alignment.CenterStart,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                        )
                    }
                }

                if (!snapshot.lastError.isNullOrBlank()) {
                    Text(
                        text = snapshot.lastError!!,
                        color = Palette.Danger,
                        fontSize = 12.sp,
                    )
                }

                // Port configuration
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Port",
                        color = inkColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(fieldBg)
                            .border(1.dp, dividerColor, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicTextField(
                            value = portInput,
                            onValueChange = { raw ->
                                portInput = raw.filter { it.isDigit() }.take(5)
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = TextStyle(
                                color = inkColor,
                                fontSize = 13.5.sp,
                                fontFamily = FontFamily.Monospace,
                            ),
                            cursorBrush = SolidColor(Palette.Accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("mcp_port_input"),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(fieldBg)
                            .border(1.dp, Palette.Accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .clickable {
                                val parsed = portInput.toIntOrNull() ?: McpConfigStore.DEFAULT_PORT
                                val saved = McpConfigStore.savePort(context, parsed)
                                portInput = saved.toString()
                                if (snapshot.isRunning) {
                                    VidproMcpService.stop(context)
                                    VidproMcpService.start(context)
                                    onToast("Port diperbarui & server restart di $saved")
                                } else {
                                    onToast("Port $saved disimpan")
                                }
                            }
                            .padding(horizontal = 14.dp)
                            .testTag("mcp_port_apply"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Terapkan",
                            color = Palette.Accent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Endpoint URLs
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(fieldBg)
                        .border(1.dp, dividerColor, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Alamat Endpoint MCP",
                        color = inkColor,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )

                    EndpointRow(
                        label = "USB (adb forward) / Termux",
                        url = "http://127.0.0.1:$activePort/mcp",
                        inkColor = inkColor,
                        mutedColor = mutedColor,
                        dividerColor = dividerColor,
                        tag = "mcp_copy_local_url",
                        onCopy = { copyText("URL Lokal", "http://127.0.0.1:$activePort/mcp") },
                    )

                    if (lanIps.isEmpty()) {
                        Text(
                            text = "Wi-Fi / LAN tidak terdeteksi. Hubungkan HP & PC ke Wi-Fi yang sama untuk memakai IP lokal.",
                            color = mutedColor,
                            fontSize = 11.5.sp,
                        )
                    } else {
                        lanIps.forEachIndexed { idx, ip ->
                            EndpointRow(
                                label = "Wi-Fi / LAN (untuk PC / Laptop)",
                                url = "http://$ip:$activePort/mcp",
                                inkColor = inkColor,
                                mutedColor = mutedColor,
                                dividerColor = dividerColor,
                                tag = "mcp_copy_lan_url_$idx",
                                onCopy = { copyText("URL Wi-Fi", "http://$ip:$activePort/mcp") },
                            )
                        }
                    }

                    Text(
                        text = "Mendukung Streamable HTTP (POST /mcp) dan Legacy SSE (GET /sse). Jalur USB PC: adb forward tcp:$activePort tcp:$activePort",
                        color = mutedColor,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }

                // Auth & Bearer Token
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(fieldBg)
                        .border(1.dp, dividerColor, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                requireAuth = !requireAuth
                                McpConfigStore.setAuthRequired(context, requireAuth)
                                VidproMcpServerRuntime.refreshSecurity(context)
                            }
                            .testTag("mcp_auth_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Wajib Token Bearer",
                                color = inkColor,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Lindungi server Wi-Fi agar hanya klien ber-token yang bisa akses.",
                                color = mutedColor,
                                fontSize = 11.5.sp,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .width(44.dp)
                                .height(26.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(if (requireAuth) Palette.Accent else dividerColor)
                                .padding(3.dp),
                            contentAlignment = if (requireAuth) Alignment.CenterEnd else Alignment.CenterStart,
                        ) {
                            Box(Modifier.size(20.dp).clip(CircleShape).background(Color.White))
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(sheetBg)
                            .border(1.dp, dividerColor, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (revealToken) token else McpConfigStore.maskedToken(token),
                            color = inkColor,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable { revealToken = !revealToken }
                                .testTag("mcp_reveal_token"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(
                                if (revealToken) LucideIcons.EyeOff else LucideIcons.Eye,
                                mutedColor,
                                size = 16.dp,
                                description = "Tampilkan/sembunyikan token",
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable { copyText("Bearer Token", token) }
                                .testTag("mcp_copy_token"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(LucideIcons.Copy, Palette.Accent, size = 16.dp, description = "Salin token")
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable {
                                    token = McpConfigStore.regenerateToken(context)
                                    VidproMcpServerRuntime.refreshSecurity(context)
                                    onToast("Token baru dibuat")
                                }
                                .testTag("mcp_regen_token"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Glyph(LucideIcons.RotateCcw, mutedColor, size = 16.dp, description = "Acak ulang token")
                        }
                    }
                }

                // Ready-to-paste client configs
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Accent)
                            .clickable {
                                val json = McpConfigStore.buildDirectHttpConfigJson(preferredClientUrl, token, requireAuth)
                                copyText("Config MCP HTTP", json)
                            }
                            .padding(horizontal = 10.dp)
                            .testTag("mcp_copy_http_config"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Glyph(LucideIcons.Copy, Palette.OnAccent, size = 14.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Config HTTP",
                            color = Palette.OnAccent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(fieldBg)
                            .border(1.dp, Palette.Accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .clickable {
                                val json = McpConfigStore.buildClaudeDesktopBridgeConfigJson(preferredClientUrl, token, requireAuth)
                                copyText("Config Claude Desktop", json)
                            }
                            .padding(horizontal = 10.dp)
                            .testTag("mcp_copy_claude_config"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Glyph(LucideIcons.Copy, Palette.Accent, size = 14.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Config Claude PC",
                            color = inkColor,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Supported Tools accordion
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(fieldBg)
                        .border(1.dp, dividerColor, RoundedCornerShape(12.dp))
                        .clickable { showTools = !showTools }
                        .padding(12.dp),
                ) {
                    val tools = remember { VidproMcpToolRouter.supportedTools() }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Tools MCP Tersedia (${tools.size})",
                            color = inkColor,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Glyph(
                            if (showTools) LucideIcons.ChevronDown else LucideIcons.ChevronRight,
                            mutedColor,
                            size = 16.dp,
                        )
                    }
                    if (showTools) {
                        Spacer(Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            tools.forEach { t ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(sheetBg)
                                        .border(0.8.dp, dividerColor, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = t.name,
                                        color = Palette.Accent,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }
                        }
                    }
                }

                // Live incoming command logs
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(fieldBg)
                        .border(1.dp, dividerColor, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Log Permintaan Masuk",
                            color = inkColor,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        if (snapshot.logs.isNotEmpty()) {
                            Text(
                                text = "Bersihkan",
                                color = Palette.Accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable { VidproMcpServerRuntime.clearLogs() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("mcp_clear_logs"),
                            )
                        }
                    }
                    if (snapshot.logs.isEmpty()) {
                        Text(
                            text = "Belum ada permintaan masuk dari AI luar.",
                            color = mutedColor,
                            fontSize = 12.sp,
                        )
                    } else {
                        snapshot.logs.take(10).forEach { log ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (log.ok) Color(0xFF28D17C) else Palette.Danger),
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = "${log.timeLabel} • ${log.method}",
                                    color = inkColor,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = log.clientIp,
                                    color = mutedColor,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EndpointRow(
    label: String,
    url: String,
    inkColor: Color,
    mutedColor: Color,
    dividerColor: Color,
    tag: String,
    onCopy: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(0.8.dp, dividerColor, RoundedCornerShape(8.dp))
            .clickable(onClick = onCopy)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, color = mutedColor, fontSize = 10.5.sp)
            Text(
                text = url,
                color = inkColor,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Glyph(LucideIcons.Copy, Palette.Accent, size = 15.dp, description = "Salin endpoint")
    }
}
