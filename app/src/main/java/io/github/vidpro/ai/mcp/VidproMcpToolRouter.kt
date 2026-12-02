package io.github.vidpro.ai.mcp

import android.content.Context
import io.github.vidpro.ai.CharacterLockerStore
import io.github.vidpro.ai.ParsedDirectorBlueprint
import io.github.vidpro.ai.SceneBlueprintBuilder
import io.github.vidpro.core.AnimCanvasRatio
import io.github.vidpro.core.CodeProjectSpec
import io.github.vidpro.core.CodeStudioStore
import io.github.vidpro.core.GameplayStore
import io.github.vidpro.core.MobileSession
import io.github.vidpro.core.TranscriptLine
import io.github.vidpro.core.UserAssetStore
import io.github.vidpro.core.createProject
import io.github.vidpro.core.listProjects
import kotlin.math.roundToLong
import org.json.JSONArray
import org.json.JSONObject

data class McpToolSpec(
    val name: String,
    val description: String,
    val inputSchema: JSONObject,
)

data class McpResourceSpec(
    val uri: String,
    val name: String,
    val description: String,
    val mimeType: String = "application/json",
)

data class McpRpcResult(
    val responseJson: String?, // null for JSON-RPC notifications (no id)
    val methodLabel: String,
    val isError: Boolean = false,
)

/**
 * Studio backend abstraction so protocol routing is 100% unit-testable on JVM
 * while Android runtime executes directly against Vidpro Studio's real stores.
 */
interface McpStudioDelegate {
    fun getStudioInfo(): JSONObject
    fun listProjects(): JSONArray
    fun createVideoProject(name: String, ratioId: String, fps: Int, bgColor: String): JSONObject
    fun addTextToProject(projectPath: String, text: String, startSec: Double, durationSec: Double): JSONObject
    fun addCaptionsToProject(projectPath: String, captions: JSONArray, replaceExisting: Boolean): JSONObject
    fun createStoryboardVideo(storyboardJson: String): JSONObject
    fun createAnimationDraft(blueprintJson: String): JSONObject
    fun listCharacterLocker(): JSONArray
    fun pushCodeAnimation(name: String, htmlCode: String, ratioId: String, durationSec: Float, fps: Int): JSONObject
    fun listCodeProjects(): JSONArray
    fun deployHtmlGame(name: String, htmlCode: String, ratioId: String, fps: Int): JSONObject
    fun listGames(): JSONArray
    fun listAssets(limit: Int): JSONArray
}

class AndroidMcpStudioDelegate(private val context: Context) : McpStudioDelegate {
    private val appCtx = context.applicationContext

    override fun getStudioInfo(): JSONObject = JSONObject()
        .put("app", "Vidpro studio")
        .put("protocol", "MCP Streamable HTTP + SSE")
        .put("localMode", true)
        .put("requiresRegistration", false)
        .put("counts", JSONObject()
            .put("videoProjects", io.github.vidpro.core.listProjects().size)
            .put("codeProjects", CodeStudioStore.loadAll(appCtx).size)
            .put("games", GameplayStore.loadAll(appCtx).size)
            .put("characterLocker", CharacterLockerStore.loadAll(appCtx).size)
            .put("assets", UserAssetStore.loadAll(appCtx).size))

    override fun listProjects(): JSONArray {
        val arr = JSONArray()
        io.github.vidpro.core.listProjects().forEach { p ->
            arr.put(
                JSONObject()
                    .put("name", p.name)
                    .put("path", p.path)
                    .put("width", p.width.toInt())
                    .put("height", p.height.toInt())
                    .put("durationSec", p.durationUs / 1_000_000.0)
                    .put("modifiedMs", p.modifiedMs),
            )
        }
        return arr
    }

    override fun createVideoProject(
        name: String,
        ratioId: String,
        fps: Int,
        bgColor: String,
    ): JSONObject {
        val ratio = AnimCanvasRatio.fromId(ratioId)
        val (w, h) = when (ratio) {
            AnimCanvasRatio.PORTRAIT -> 1080u to 1920u
            AnimCanvasRatio.LANDSCAPE -> 1920u to 1080u
            AnimCanvasRatio.SQUARE -> 1080u to 1080u
        }
        val cleanFps = fps.coerceIn(15, 60).toUInt()
        val created = createProject(name.trim().ifBlank { "Proyek MCP" }, w, h, cleanFps)
        val safeBg = bgColor.trim().takeIf { it.startsWith("#") } ?: "#141824"
        val session = MobileSession.open(created.path)
        try {
            session.setBackground(JSONObject().put("kind", "color").put("color", safeBg).toString())
            session.save()
        } finally {
            session.close()
        }
        return JSONObject()
            .put("name", created.name)
            .put("projectPath", created.path)
            .put("ratioId", ratio.id)
            .put("width", w.toInt())
            .put("height", h.toInt())
            .put("fps", cleanFps.toInt())
    }

    override fun addTextToProject(
        projectPath: String,
        text: String,
        startSec: Double,
        durationSec: Double,
    ): JSONObject {
        require(projectPath.isNotBlank()) { "projectPath wajib diisi." }
        val cleanText = text.trim().ifBlank { "Vidpro Text" }
        val startUs = (startSec.coerceAtLeast(0.0) * 1_000_000.0).roundToLong()
        val durUs = (durationSec.coerceIn(0.25, 60.0) * 1_000_000.0).roundToLong()
        val session = MobileSession.open(projectPath)
        try {
            val style = JSONObject().put("content", cleanText).toString()
            val view = session.addText(startUs, durUs, style)
            session.save()
            return JSONObject()
                .put("projectPath", projectPath)
                .put("addedText", cleanText)
                .put("totalDurationSec", view.durationUs / 1_000_000.0)
        } finally {
            session.close()
        }
    }

    override fun addCaptionsToProject(
        projectPath: String,
        captions: JSONArray,
        replaceExisting: Boolean,
    ): JSONObject {
        require(projectPath.isNotBlank()) { "projectPath wajib diisi." }
        val lines = mutableListOf<TranscriptLine>()
        for (i in 0 until captions.length()) {
            val o = captions.optJSONObject(i) ?: continue
            val txt = o.optString("text").trim()
            if (txt.isEmpty()) continue
            val sUs = (o.optDouble("startSec", i * 2.0).coerceAtLeast(0.0) * 1_000_000.0).roundToLong()
            val eUs = (o.optDouble("endSec", (i * 2.0) + 1.8).coerceAtLeast((sUs / 1_000_000.0) + 0.3) * 1_000_000.0).roundToLong()
            lines.add(TranscriptLine(sUs, eUs, txt))
        }
        require(lines.isNotEmpty()) { "Minimal 1 item caption valid diperlukan." }
        val session = MobileSession.open(projectPath)
        try {
            session.addTimedCaptions(lines, replaceExisting = replaceExisting)
            session.save()
        } finally {
            session.close()
        }
        return JSONObject()
            .put("projectPath", projectPath)
            .put("captionsAdded", lines.size)
    }

    override fun createStoryboardVideo(storyboardJson: String): JSONObject {
        val wrapped = if (storyboardJson.contains("```")) storyboardJson else "```json\n$storyboardJson\n```"
        val bp = SceneBlueprintBuilder.parseBlueprintsFromMessage(wrapped).firstOrNull()
            ?: throw IllegalArgumentException("JSON storyboard tidak valid atau belum memiliki array 'scenes'.")
        val res = SceneBlueprintBuilder.buildStoryboardVideoProject(appCtx, bp)
        return JSONObject()
            .put("projectPath", res.projectPath)
            .put("sceneCount", res.sceneCount)
            .put("totalDurationSec", res.totalDurationSec.toDouble())
            .put("dubbingCount", res.dubbingCount)
            .put("sfxCount", res.sfxCount)
            .put("transitionCount", res.transitionCount)
    }

    override fun createAnimationDraft(blueprintJson: String): JSONObject {
        val wrapped = if (blueprintJson.contains("```")) blueprintJson else "```json\n$blueprintJson\n```"
        val bp: ParsedDirectorBlueprint = SceneBlueprintBuilder.parseBlueprintsFromMessage(wrapped).firstOrNull()
            ?: throw IllegalArgumentException("JSON blueprint animation/rig tidak valid.")
        val spec = SceneBlueprintBuilder.buildDraftCharacterSpec(appCtx, bp)
        return JSONObject()
            .put("characterId", spec.id)
            .put("name", spec.name)
            .put("mode", spec.mode)
            .put("kind", bp.kind.label)
    }

    override fun listCharacterLocker(): JSONArray {
        val arr = JSONArray()
        CharacterLockerStore.loadAll(appCtx).forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("archetype", p.appearance.archetype)
                    .put("notes", p.notes),
            )
        }
        return arr
    }

    override fun pushCodeAnimation(
        name: String,
        htmlCode: String,
        ratioId: String,
        durationSec: Float,
        fps: Int,
    ): JSONObject {
        require(htmlCode.isNotBlank()) { "htmlCode tidak boleh kosong." }
        val saved = CodeStudioStore.save(
            appCtx,
            CodeProjectSpec(
                name = name.ifBlank { "MCP Code Animation" },
                htmlCode = htmlCode,
                ratioId = AnimCanvasRatio.fromId(ratioId).id,
                durationSec = durationSec.coerceIn(1f, 15f),
                fps = fps.coerceIn(10, 30),
            ),
        )
        return JSONObject()
            .put("projectId", saved.id)
            .put("name", saved.name)
            .put("ratioId", saved.ratioId)
            .put("durationSec", saved.durationSec.toDouble())
            .put("fps", saved.fps)
    }

    override fun listCodeProjects(): JSONArray {
        val arr = JSONArray()
        CodeStudioStore.loadAll(appCtx).forEach { c ->
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("ratioId", c.ratioId)
                    .put("durationSec", c.durationSec.toDouble())
                    .put("fps", c.fps),
            )
        }
        return arr
    }

    override fun deployHtmlGame(
        name: String,
        htmlCode: String,
        ratioId: String,
        fps: Int,
    ): JSONObject {
        require(htmlCode.isNotBlank()) { "htmlCode tidak boleh kosong." }
        val saved = GameplayStore.importFromHtmlContent(
            context = appCtx,
            name = name.ifBlank { "MCP HTML5 Game" },
            htmlCode = htmlCode,
            ratioId = ratioId,
            fps = fps,
        )
        return JSONObject()
            .put("gameId", saved.id)
            .put("name", saved.name)
            .put("ratioId", saved.ratioId)
            .put("fps", saved.fps)
            .put("entryPath", saved.entryPath)
    }

    override fun listGames(): JSONArray {
        val arr = JSONArray()
        GameplayStore.loadAll(appCtx).forEach { g ->
            arr.put(
                JSONObject()
                    .put("id", g.id)
                    .put("name", g.name)
                    .put("sourceKind", g.sourceKind.name)
                    .put("ratioId", g.ratioId)
                    .put("entryPath", g.entryPath),
            )
        }
        return arr
    }

    override fun listAssets(limit: Int): JSONArray {
        val arr = JSONArray()
        UserAssetStore.loadAll(appCtx).take(limit.coerceIn(1, 100)).forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("kind", item.kind.name)
                    .put("folder", item.folder)
                    .put("sourceLabel", item.sourceLabel),
            )
        }
        return arr
    }
}

/**
 * Pure JSON-RPC 2.0 / Model Context Protocol (MCP) router exposing Vidpro Studio
 * Video Editor, Storyboard/Animation, Code Studio, Gameplay Studio, and Assets tools.
 */
class VidproMcpToolRouter(
    private val delegate: McpStudioDelegate,
) {
    companion object {
        const val PROTOCOL_VERSION = "2024-11-05"
        const val SERVER_NAME = "vidpro-studio-mcp"
        const val SERVER_VERSION = "1.0.0"

        fun supportedTools(): List<McpToolSpec> = listOf(
            McpToolSpec(
                name = "vidpro_get_studio_info",
                description = "Get Vidpro Studio status and project/asset counts on this device.",
                inputSchema = schemaObj(emptyMap(), emptyList()),
            ),
            McpToolSpec(
                name = "vidpro_list_projects",
                description = "List all video editor projects stored in Vidpro Studio.",
                inputSchema = schemaObj(emptyMap(), emptyList()),
            ),
            McpToolSpec(
                name = "vidpro_create_video_project",
                description = "Create a new Video Editor project on the phone.",
                inputSchema = schemaObj(
                    mapOf(
                        "name" to prop("string", "Project title"),
                        "ratioId" to prop("string", "Canvas ratio: 9:16, 16:9, or 1:1"),
                        "fps" to prop("integer", "Frame rate (15..60)"),
                        "bgColor" to prop("string", "Background hex color e.g. #141824"),
                    ),
                    listOf("name"),
                ),
            ),
            McpToolSpec(
                name = "vidpro_add_text_to_project",
                description = "Add a text overlay clip onto a Vidpro Video Editor project timeline.",
                inputSchema = schemaObj(
                    mapOf(
                        "projectPath" to prop("string", "Path returned by vidpro_list_projects or vidpro_create_video_project"),
                        "text" to prop("string", "Text content"),
                        "startSec" to prop("number", "Start time in seconds"),
                        "durationSec" to prop("number", "Duration in seconds"),
                    ),
                    listOf("projectPath", "text"),
                ),
            ),
            McpToolSpec(
                name = "vidpro_add_captions_to_project",
                description = "Add timed subtitle captions to an existing Video Editor project.",
                inputSchema = schemaObj(
                    mapOf(
                        "projectPath" to prop("string", "Video project path"),
                        "replaceExisting" to prop("boolean", "Replace existing captions"),
                        "captions" to JSONObject()
                            .put("type", "array")
                            .put("description", "Array of {text, startSec, endSec}"),
                    ),
                    listOf("projectPath", "captions"),
                ),
            ),
            McpToolSpec(
                name = "vidpro_create_storyboard_video",
                description = "Build a multi-scene Video Editor project with automatic TTS dubbing, subtitles, lip-sync, transitions, and SFX from Vidpro storyboard JSON.",
                inputSchema = schemaObj(
                    mapOf("storyboardJson" to prop("string", "Valid Vidpro storyboard JSON (mode='storyboard')")),
                    listOf("storyboardJson"),
                ),
            ),
            McpToolSpec(
                name = "vidpro_create_animation_draft",
                description = "Create a Character Rig 2D or Frame-by-Frame Procedural Scene draft in Animation Studio.",
                inputSchema = schemaObj(
                    mapOf("blueprintJson" to prop("string", "Valid Vidpro frame_anim or rig JSON")),
                    listOf("blueprintJson"),
                ),
            ),
            McpToolSpec(
                name = "vidpro_list_character_locker",
                description = "List saved Character Locker profiles for consistent characters.",
                inputSchema = schemaObj(emptyMap(), emptyList()),
            ),
            McpToolSpec(
                name = "vidpro_push_code_animation",
                description = "Create a runnable HTML5/Canvas/Three.js animation in Code Studio ready for preview & MP4 export.",
                inputSchema = schemaObj(
                    mapOf(
                        "name" to prop("string", "Code project title"),
                        "htmlCode" to prop("string", "Self-contained HTML5/JS code"),
                        "ratioId" to prop("string", "9:16, 16:9, or 1:1"),
                        "durationSec" to prop("number", "Loop duration in seconds (1..15)"),
                        "fps" to prop("integer", "Target FPS (10..30)"),
                    ),
                    listOf("name", "htmlCode"),
                ),
            ),
            McpToolSpec(
                name = "vidpro_list_code_projects",
                description = "List Code Studio animation projects.",
                inputSchema = schemaObj(emptyMap(), emptyList()),
            ),
            McpToolSpec(
                name = "vidpro_deploy_html_game",
                description = "Deploy a playable HTML5 game directly into Gameplay Studio with virtual gamepad & recording support.",
                inputSchema = schemaObj(
                    mapOf(
                        "name" to prop("string", "Game title"),
                        "htmlCode" to prop("string", "Self-contained HTML5 game code"),
                        "ratioId" to prop("string", "9:16, 16:9, or 1:1"),
                        "fps" to prop("integer", "Recording FPS (12..30)"),
                    ),
                    listOf("name", "htmlCode"),
                ),
            ),
            McpToolSpec(
                name = "vidpro_list_games",
                description = "List games currently installed in Gameplay Studio.",
                inputSchema = schemaObj(emptyMap(), emptyList()),
            ),
            McpToolSpec(
                name = "vidpro_list_assets",
                description = "List local items stored in My Assets.",
                inputSchema = schemaObj(
                    mapOf("limit" to prop("integer", "Max items to return (default 40)")),
                    emptyList(),
                ),
            ),
        )

        fun supportedResources(): List<McpResourceSpec> = listOf(
            McpResourceSpec("vidpro://studio/info", "Studio Info", "Overview & counts of Vidpro Studio"),
            McpResourceSpec("vidpro://projects", "Video Projects", "List of Video Editor projects"),
            McpResourceSpec("vidpro://code-studio", "Code Studio Projects", "List of Code Studio HTML5 projects"),
            McpResourceSpec("vidpro://gameplay", "Gameplay Studio", "List of Gameplay Studio games"),
            McpResourceSpec("vidpro://assets", "My Assets", "List of local user assets"),
        )

        private fun prop(type: String, description: String): JSONObject =
            JSONObject().put("type", type).put("description", description)

        private fun schemaObj(props: Map<String, JSONObject>, required: List<String>): JSONObject {
            val pObj = JSONObject()
            props.forEach { (k, v) -> pObj.put(k, v) }
            val reqArr = JSONArray()
            required.forEach { reqArr.put(it) }
            return JSONObject()
                .put("type", "object")
                .put("properties", pObj)
                .put("required", reqArr)
        }
    }

    fun handleJsonRpcPayload(rawBody: String): McpRpcResult {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) {
            return McpRpcResult(
                responseJson = jsonRpcError(JSONObject.NULL, -32700, "Empty JSON-RPC body").toString(),
                methodLabel = "parse_error",
                isError = true,
            )
        }
        return if (trimmed.startsWith("[")) {
            val batch = runCatching { JSONArray(trimmed) }.getOrNull()
                ?: return McpRpcResult(
                    responseJson = jsonRpcError(JSONObject.NULL, -32700, "Invalid JSON batch").toString(),
                    methodLabel = "parse_error",
                    isError = true,
                )
            val responses = JSONArray()
            val methods = mutableListOf<String>()
            var anyErr = false
            for (i in 0 until batch.length()) {
                val item = batch.optJSONObject(i) ?: continue
                val single = handleSingleRequest(item)
                methods.add(single.methodLabel)
                if (single.isError) anyErr = true
                if (single.responseJson != null) {
                    responses.put(JSONObject(single.responseJson))
                }
            }
            McpRpcResult(
                responseJson = if (responses.length() == 0) null else responses.toString(),
                methodLabel = methods.joinToString(",").ifBlank { "batch" },
                isError = anyErr,
            )
        } else {
            val req = runCatching { JSONObject(trimmed) }.getOrNull()
                ?: return McpRpcResult(
                    responseJson = jsonRpcError(JSONObject.NULL, -32700, "Invalid JSON-RPC object").toString(),
                    methodLabel = "parse_error",
                    isError = true,
                )
            handleSingleRequest(req)
        }
    }

    private fun handleSingleRequest(req: JSONObject): McpRpcResult {
        val hasId = req.has("id") && !req.isNull("id")
        val idVal: Any = if (hasId) req.get("id") else JSONObject.NULL
        val method = req.optString("method").trim()
        val params = req.optJSONObject("params") ?: JSONObject()

        if (method.isEmpty()) {
            return McpRpcResult(
                responseJson = if (hasId) jsonRpcError(idVal, -32600, "Missing method").toString() else null,
                methodLabel = "invalid_request",
                isError = true,
            )
        }

        // Notifications (no id)
        if (!hasId) {
            return McpRpcResult(
                responseJson = null,
                methodLabel = method,
                isError = false,
            )
        }

        return when (method) {
            "initialize" -> {
                val clientProto = params.optString("protocolVersion").ifBlank { PROTOCOL_VERSION }
                val res = JSONObject()
                    .put("protocolVersion", clientProto)
                    .put(
                        "capabilities",
                        JSONObject()
                            .put("tools", JSONObject().put("listChanged", false))
                            .put("resources", JSONObject().put("listChanged", false)),
                    )
                    .put(
                        "serverInfo",
                        JSONObject()
                            .put("name", SERVER_NAME)
                            .put("version", SERVER_VERSION),
                    )
                McpRpcResult(jsonRpcResult(idVal, res).toString(), "initialize")
            }

            "ping" -> McpRpcResult(jsonRpcResult(idVal, JSONObject()).toString(), "ping")

            "tools/list" -> {
                val toolsArr = JSONArray()
                supportedTools().forEach { tool ->
                    toolsArr.put(
                        JSONObject()
                            .put("name", tool.name)
                            .put("description", tool.description)
                            .put("inputSchema", tool.inputSchema),
                    )
                }
                McpRpcResult(jsonRpcResult(idVal, JSONObject().put("tools", toolsArr)).toString(), "tools/list")
            }

            "tools/call" -> {
                val toolName = params.optString("name").trim()
                val args = params.optJSONObject("arguments") ?: JSONObject()
                val (textOut, failed) = executeTool(toolName, args)
                val res = JSONObject()
                    .put(
                        "content",
                        JSONArray().put(
                            JSONObject()
                                .put("type", "text")
                                .put("text", textOut),
                        ),
                    )
                    .put("isError", failed)
                McpRpcResult(
                    responseJson = jsonRpcResult(idVal, res).toString(),
                    methodLabel = "tool:$toolName",
                    isError = failed,
                )
            }

            "resources/list" -> {
                val arr = JSONArray()
                supportedResources().forEach { r ->
                    arr.put(
                        JSONObject()
                            .put("uri", r.uri)
                            .put("name", r.name)
                            .put("description", r.description)
                            .put("mimeType", r.mimeType),
                    )
                }
                McpRpcResult(jsonRpcResult(idVal, JSONObject().put("resources", arr)).toString(), "resources/list")
            }

            "resources/read" -> {
                val uri = params.optString("uri").trim()
                val bodyText = readResource(uri)
                if (bodyText == null) {
                    McpRpcResult(
                        responseJson = jsonRpcError(idVal, -32602, "Unknown resource URI: $uri").toString(),
                        methodLabel = "resources/read",
                        isError = true,
                    )
                } else {
                    val res = JSONObject().put(
                        "contents",
                        JSONArray().put(
                            JSONObject()
                                .put("uri", uri)
                                .put("mimeType", "application/json")
                                .put("text", bodyText),
                        ),
                    )
                    McpRpcResult(jsonRpcResult(idVal, res).toString(), "resources/read")
                }
            }

            else -> McpRpcResult(
                responseJson = jsonRpcError(idVal, -32601, "Method not found: $method").toString(),
                methodLabel = method,
                isError = true,
            )
        }
    }

    private fun executeTool(name: String, args: JSONObject): Pair<String, Boolean> {
        return try {
            val jsonStr = when (name) {
                "vidpro_get_studio_info" -> delegate.getStudioInfo().toString(2)
                "vidpro_list_projects" -> JSONObject().put("projects", delegate.listProjects()).toString(2)
                "vidpro_create_video_project" -> delegate.createVideoProject(
                    name = args.optString("name", "Proyek MCP"),
                    ratioId = args.optString("ratioId", "9:16"),
                    fps = args.optInt("fps", 30),
                    bgColor = args.optString("bgColor", "#141824"),
                ).toString(2)
                "vidpro_add_text_to_project" -> delegate.addTextToProject(
                    projectPath = args.optString("projectPath"),
                    text = args.optString("text"),
                    startSec = args.optDouble("startSec", 0.0),
                    durationSec = args.optDouble("durationSec", 3.0),
                ).toString(2)
                "vidpro_add_captions_to_project" -> delegate.addCaptionsToProject(
                    projectPath = args.optString("projectPath"),
                    captions = args.optJSONArray("captions") ?: JSONArray(),
                    replaceExisting = args.optBoolean("replaceExisting", false),
                ).toString(2)
                "vidpro_create_storyboard_video" -> delegate.createStoryboardVideo(
                    storyboardJson = args.optString("storyboardJson"),
                ).toString(2)
                "vidpro_create_animation_draft" -> delegate.createAnimationDraft(
                    blueprintJson = args.optString("blueprintJson"),
                ).toString(2)
                "vidpro_list_character_locker" -> JSONObject().put("characters", delegate.listCharacterLocker()).toString(2)
                "vidpro_push_code_animation" -> delegate.pushCodeAnimation(
                    name = args.optString("name", "MCP Code Animation"),
                    htmlCode = args.optString("htmlCode"),
                    ratioId = args.optString("ratioId", "9:16"),
                    durationSec = args.optDouble("durationSec", 4.0).toFloat(),
                    fps = args.optInt("fps", 24),
                ).toString(2)
                "vidpro_list_code_projects" -> JSONObject().put("codeProjects", delegate.listCodeProjects()).toString(2)
                "vidpro_deploy_html_game" -> delegate.deployHtmlGame(
                    name = args.optString("name", "MCP HTML5 Game"),
                    htmlCode = args.optString("htmlCode"),
                    ratioId = args.optString("ratioId", "9:16"),
                    fps = args.optInt("fps", 30),
                ).toString(2)
                "vidpro_list_games" -> JSONObject().put("games", delegate.listGames()).toString(2)
                "vidpro_list_assets" -> JSONObject().put("assets", delegate.listAssets(args.optInt("limit", 40))).toString(2)
                else -> return "Tool '$name' tidak ditemukan." to true
            }
            jsonStr to false
        } catch (t: Throwable) {
            (t.localizedMessage ?: "Gagal menjalankan tool '$name'.") to true
        }
    }

    private fun readResource(uri: String): String? = runCatching {
        when (uri) {
            "vidpro://studio/info" -> delegate.getStudioInfo().toString(2)
            "vidpro://projects" -> delegate.listProjects().toString(2)
            "vidpro://code-studio" -> delegate.listCodeProjects().toString(2)
            "vidpro://gameplay" -> delegate.listGames().toString(2)
            "vidpro://assets" -> delegate.listAssets(40).toString(2)
            else -> null
        }
    }.getOrNull()

    private fun jsonRpcResult(id: Any, result: JSONObject): JSONObject =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("result", result)

    private fun jsonRpcError(id: Any, code: Int, message: String): JSONObject =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put(
                "error",
                JSONObject()
                    .put("code", code)
                    .put("message", message),
            )
}
