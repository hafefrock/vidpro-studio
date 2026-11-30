package io.github.artcraftandroid.capcraft.core

import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Global runtime configuration and active session reference shared across the pure-Kotlin engine.
 */
internal object EngineState {
    @Volatile
    private var filesRoot: File = File("/tmp/capcraft/files")

    @Volatile
    private var cacheRoot: File = File("/tmp/capcraft/cache")

    @Volatile
    var linkageEnabled: Boolean = true

    @Volatile
    var playbackMuted: Boolean = false

    @Volatile
    var prioritizePlayback: Boolean = false

    @Volatile
    var activeSession: MobileSession? = null

    fun configure(filesDir: String, cacheDir: String) {
        filesRoot = File(filesDir).apply { mkdirs() }
        cacheRoot = File(cacheDir).apply { mkdirs() }
        File(filesRoot, "projects").mkdirs()
        File(filesRoot, "trash").mkdirs()
        File(filesRoot, "looks").mkdirs()
        File(filesRoot, "speech_models").mkdirs()
        File(cacheRoot, "exports").mkdirs()
    }

    fun filesDir(): File = filesRoot
    fun cacheDir(): File = cacheRoot
    fun projectsDir(): File = File(filesRoot, "projects").apply { mkdirs() }
    fun trashDir(): File = File(filesRoot, "trash").apply { mkdirs() }
    fun exportsDir(): File = File(cacheRoot, "exports").apply { mkdirs() }
    fun speechModelsDir(): File = File(filesRoot, "speech_models").apply { mkdirs() }
}

private const val TRASH_RETENTION_MS = 30L * 24L * 60L * 60L * 1000L

fun init(filesDir: String, cacheDir: String) {
    EngineState.configure(filesDir, cacheDir)
    purgeExpiredTrash()
    VideoProxyManager.scheduleGlobalPrune(EngineState.projectsDir(), EngineState.activeSession?.projectPath)
}

fun trimMemory() {
    MediaAnalyzer.trimMemory()
    Compositor.trimMemory()
}

fun setLinkage(on: Boolean) {
    EngineState.linkageEnabled = on
}

fun setPlaybackPriority(prioritize: Boolean) {
    EngineState.prioritizePlayback = prioritize
    VideoProxyManager.setUserInteracting(prioritize)
}

fun notifyUserActivity() {
    VideoProxyManager.noteUserActivity()
}

fun isPlaybackPrioritized(): Boolean = EngineState.prioritizePlayback

fun previewMaxShortSide(playing: Boolean): Float = DeviceProfile.previewMaxShortSide(playing)

fun previewMaxFilmstripCount(): Int = if (DeviceProfile.isConstrainedDevice) 16 else 60

fun previewStripCacheBytes(): Int = DeviceProfile.stripCacheBytes

fun previewThumbnailParallelism(): Int = DeviceProfile.thumbnailParallelism

fun previewTileCacheBytes(): Int = DeviceProfile.tileCacheBytes

fun previewTileSide(): Int = DeviceProfile.previewTileSide

fun previewUiTickIntervalMs(): Long = DeviceProfile.uiPlayheadTickMs

fun previewPlaybackMaxFps(): Long = DeviceProfile.previewPlaybackMaxFps

fun exportPath(name: String): String {
    val clean = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "CapCraft_export.mp4" }
    return File(EngineState.exportsDir(), clean).absolutePath
}

fun mediaFolder(projectPath: String): String =
    File(projectPath, "media").apply { mkdirs() }.absolutePath

private fun purgeExpiredTrash() {
    val now = System.currentTimeMillis()
    EngineState.trashDir().listFiles().orEmpty().filter { it.isDirectory }.forEach { dir ->
        val metaFile = File(dir, "trash.json")
        val trashedAt = runCatching {
            if (metaFile.isFile) JSONObject(metaFile.readText()).optLong("trashedMs", dir.lastModified())
            else dir.lastModified()
        }.getOrDefault(dir.lastModified())
        if (now - trashedAt > TRASH_RETENTION_MS) {
            dir.deleteRecursively()
        }
    }
}

private fun directorySize(file: File): Long {
    if (!file.exists()) return 0L
    if (file.isFile) return file.length()
    var sum = 0L
    file.listFiles().orEmpty().forEach { sum += directorySize(it) }
    return sum
}

internal fun readProjectSummary(dir: File): ProjectSummary? {
    if (!dir.isDirectory) return null
    val docFile = File(dir, "concat.json")
    val doc = runCatching {
        if (docFile.isFile) JSONObject(docFile.readText()) else null
    }.getOrNull() ?: return null
    val name = doc.optString("name", dir.name).ifBlank { "Untitled" }
    val width = doc.optInt("width", 1080).coerceAtLeast(2).toUInt()
    val height = doc.optInt("height", 1920).coerceAtLeast(2).toUInt()
    val durationUs = computeDocumentDurationUs(doc)
    val coverFile = File(dir, "cover.jpg").takeIf { it.isFile && it.length() > 0L }
        ?: File(dir, "cover.png").takeIf { it.isFile && it.length() > 0L }
    val modifiedMs = maxOf(dir.lastModified(), docFile.lastModified())
    return ProjectSummary(
        path = dir.absolutePath,
        name = name,
        width = width,
        height = height,
        durationUs = durationUs,
        modifiedMs = modifiedMs,
        sizeBytes = directorySize(dir),
        cover = coverFile?.absolutePath,
    )
}

fun listProjects(): List<ProjectSummary> =
    EngineState.projectsDir().listFiles().orEmpty()
        .mapNotNull(::readProjectSummary)
        .sortedByDescending { it.modifiedMs }

fun listTrash(): List<ProjectSummary> {
    purgeExpiredTrash()
    return EngineState.trashDir().listFiles().orEmpty()
        .mapNotNull(::readProjectSummary)
        .sortedByDescending { it.modifiedMs }
}

fun createProject(name: String, width: UInt, height: UInt, fps: UInt): ProjectSummary {
    val safeName = name.trim().ifBlank { "New project" }
    val id = UUID.randomUUID().toString().take(8)
    val dir = File(EngineState.projectsDir(), "proj-$id").apply { mkdirs() }
    File(dir, "media").mkdirs()
    File(dir, "cache").mkdirs()
    val doc = newEmptyDocument(safeName, width.toInt().coerceAtLeast(2), height.toInt().coerceAtLeast(2), fps.toLong().coerceAtLeast(1L))
    File(dir, "concat.json").writeText(doc.toString(2))
    return readProjectSummary(dir) ?: throw MobileException("Could not create the project.")
}

fun renameProject(path: String, name: String) {
    val clean = name.trim().ifBlank { return }
    val docFile = File(path, "concat.json")
    if (!docFile.isFile) throw MobileException("Project not found.")
    val doc = JSONObject(docFile.readText())
    doc.put("name", clean)
    docFile.writeText(doc.toString(2))
}

fun duplicateProject(path: String, name: String): ProjectSummary {
    val src = File(path)
    if (!src.isDirectory) throw MobileException("Project not found.")
    val id = UUID.randomUUID().toString().take(8)
    val dst = File(EngineState.projectsDir(), "proj-$id")
    src.copyRecursively(dst, overwrite = true)
    File(dst, "proxies").deleteRecursively()
    val docFile = File(dst, "concat.json")
    if (docFile.isFile) {
        val doc = JSONObject(docFile.readText())
        val baseName = name.trim().ifBlank { doc.optString("name", "Project").ifBlank { "Project" } }
        doc.put("name", "$baseName copy")
        docFile.writeText(doc.toString(2))
    }
    return readProjectSummary(dst) ?: throw MobileException("Could not duplicate the project.")
}

fun trashProject(path: String) {
    val src = File(path)
    if (!src.isDirectory) return
    VideoProxyManager.cancelProject(src.absolutePath)
    File(src, "proxies").deleteRecursively()
    val dst = File(EngineState.trashDir(), src.name)
    if (dst.exists()) dst.deleteRecursively()
    if (!src.renameTo(dst)) {
        src.copyRecursively(dst, overwrite = true)
        src.deleteRecursively()
    }
    File(dst, "trash.json").writeText(
        JSONObject().put("trashedMs", System.currentTimeMillis()).toString(),
    )
}

fun restoreProject(path: String) {
    val src = File(path)
    if (!src.isDirectory) return
    File(src, "trash.json").delete()
    var dst = File(EngineState.projectsDir(), src.name)
    if (dst.exists()) {
        dst = File(EngineState.projectsDir(), "proj-${UUID.randomUUID().toString().take(8)}")
    }
    if (!src.renameTo(dst)) {
        src.copyRecursively(dst, overwrite = true)
        src.deleteRecursively()
    }
}

fun deleteProject(path: String) {
    val dir = File(path)
    if (dir.exists()) {
        VideoProxyManager.cancelProject(dir.absolutePath)
        if (EngineState.activeSession?.projectPath == dir.absolutePath) {
            EngineState.activeSession = null
        }
        dir.deleteRecursively()
    }
}

internal fun newEmptyDocument(
    name: String,
    width: Int = 1080,
    height: Int = 1920,
    fpsNum: Long = 30L,
): JSONObject = JSONObject().apply {
    put("version", 1)
    put("name", name)
    put("width", width)
    put("height", height)
    put("fpsNum", fpsNum)
    put("fpsDen", 1L)
    put("background", JSONObject().put("kind", "color").put("color", "#000000"))
    put("extras", JSONObject())
    put("media", JSONObject())
    put("fonts", JSONArray())
    put(
        "tracks",
        JSONArray().put(
            JSONObject()
                .put("trackId", "main")
                .put("kind", "main")
                .put("muted", false)
                .put("visible", true)
                .put("allVideos", false)
                .put("clips", JSONArray()),
        ),
    )
}

internal fun computeDocumentDurationUs(doc: JSONObject): Long {
    val tracks = doc.optJSONArray("tracks") ?: return 0L
    var maxEnd = 0L
    for (i in 0 until tracks.length()) {
        val clips = tracks.optJSONObject(i)?.optJSONArray("clips") ?: continue
        for (j in 0 until clips.length()) {
            val c = clips.optJSONObject(j) ?: continue
            val end = c.optLong("startUs", 0L) + c.optLong("durationUs", 0L)
            if (end > maxEnd) maxEnd = end
        }
    }
    return maxEnd
}
