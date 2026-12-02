package io.github.vidpro

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import io.github.vidpro.core.FrameAnimEngine
import io.github.vidpro.core.MobileSession
import io.github.vidpro.core.createProject
import io.github.vidpro.core.listProjects
import io.github.vidpro.engine.Threads
import io.github.vidpro.engine.userMessage
import io.github.vidpro.ui.CapCraftTheme
import io.github.vidpro.ui.Palette
import io.github.vidpro.ui.Type
import io.github.vidpro.ui.ai.AiDirectorScreen
import io.github.vidpro.ui.character.CharacterStudioScreen
import io.github.vidpro.ui.common.MediaKinds
import io.github.vidpro.ui.common.MediaPick
import io.github.vidpro.ui.editor.EditorScreen
import io.github.vidpro.ui.home.HomeScreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Where the app is. */
sealed interface Screen {
    data object Home : Screen
    data object AiDirector : Screen
    data class Gameplay(val initialGameId: String? = null) : Screen
    data class CodeStudio(val initialProjectId: String? = null) : Screen
    data class CharacterStudio(val initialCharId: String? = null) : Screen
    /** The editor on a project; [incoming] are files to add to its main track first. */
    data class Editor(val path: String, val incoming: List<Uri> = emptyList(), val then: String? = null) : Screen
}

class MainActivity : ComponentActivity() {
    /** Files shared to the app while it runs, for the home screen to turn into a project. */
    private val shared = mutableStateOf<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
        super.onCreate(savedInstanceState)
        FrameAnimEngine.init(applicationContext)
        shared.value = sharedUris(intent)
        val app = application as CapCraftApplication
        setContent {
            CapCraftTheme {
                var ready by remember { mutableStateOf<Result<Unit>?>(null) }
                LaunchedEffect(Unit) { ready = app.engine.await() }
                when (val r = ready) {
                    null -> Loading()
                    else -> r.fold(
                        onSuccess = { App(shared.value) { shared.value = emptyList() } },
                        onFailure = { Failed(it.userMessage) },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shared.value = sharedUris(intent)
    }

    private fun sharedUris(intent: Intent?): List<Uri> {
        intent ?: return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
    }
}

private fun nextCharDraftName(baseName: String): String {
    val day = SimpleDateFormat("MMdd", Locale.US).format(Date())
    val existing = runCatching { listProjects() }.getOrDefault(emptyList())
    val clean = baseName.trim().take(12).ifBlank { "Char" }
    val count = existing.count { it.name.startsWith(day) } + 1
    return "%s-%s-%02d".format(Locale.US, day, clean, count)
}

@Composable
private fun App(shared: List<Uri>, consumeShared: () -> Unit) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    Box(Modifier.fillMaxSize()) {
        when (val s = screen) {
            Screen.Home -> HomeScreen(
                shared = shared,
                consumeShared = consumeShared,
                open = { path, incoming, then -> screen = Screen.Editor(path, incoming, then) },
                onOpenCharacterStudio = { charId -> screen = Screen.CharacterStudio(initialCharId = charId) },
                onOpenAiDirector = { screen = Screen.AiDirector },
                onOpenGameplay = { screen = Screen.Gameplay() },
                onOpenCodeStudio = { projectId -> screen = Screen.CodeStudio(initialProjectId = projectId) },
                onUseAssetInNewVideo = { asset ->
                    scope.launch {
                        val proj = withContext(Threads.commands) {
                            val p = createProject(nextCharDraftName(asset.title), 1080u, 1920u, 30u)
                            val session = MobileSession.open(p.path)
                            try {
                                when (asset.kind) {
                                    io.github.vidpro.core.AssetKind.CHARACTER_ANIM -> {
                                        val spec = asset.characterId?.let {
                                            io.github.vidpro.core.CharacterStore.findById(context.applicationContext, it)
                                        }
                                        session.setBackground(JSONObject().put("kind", "color").put("color", "#141824").toString())
                                        if (spec != null) {
                                            val durUs = (asset.durationMs * 1000L).coerceIn(1_500_000L, 6_000_000L)
                                            session.addCharacter(0L, durUs, spec.toJson().toString(), spec.name)
                                        }
                                    }
                                    io.github.vidpro.core.AssetKind.IMAGE_STICKER,
                                    io.github.vidpro.core.AssetKind.VIDEO_BG -> {
                                        val src = java.io.File(asset.filePath)
                                        if (src.isFile) {
                                            val mediaDir = session.projectMediaDir().apply { mkdirs() }
                                            val dst = io.github.vidpro.engine.Media.uniqueFile(mediaDir, src.name)
                                            src.copyTo(dst, overwrite = true)
                                            val imported = session.import(dst.absolutePath)
                                            session.addToMain(listOf(imported.id), 0L)
                                        }
                                    }
                                    io.github.vidpro.core.AssetKind.AUDIO_SFX -> {
                                        session.setBackground(JSONObject().put("kind", "color").put("color", "#141824").toString())
                                        val src = java.io.File(asset.filePath)
                                        if (src.isFile) {
                                            val mediaDir = session.projectMediaDir().apply { mkdirs() }
                                            val dst = io.github.vidpro.engine.Media.uniqueFile(mediaDir, src.name)
                                            src.copyTo(dst, overwrite = true)
                                            val imported = session.importSound(dst.absolutePath)
                                            session.addAudio(imported.id, 0L)
                                        }
                                    }
                                }
                                session.save()
                            } finally {
                                session.close()
                            }
                            p
                        }
                        screen = Screen.Editor(proj.path, emptyList(), then = null)
                    }
                },
            )
            Screen.AiDirector -> AiDirectorScreen(
                onBack = { screen = Screen.Home },
                onOpenAnimationDraft = { charId -> screen = Screen.CharacterStudio(initialCharId = charId) },
                onOpenVideoProject = { projectPath -> screen = Screen.Editor(projectPath, emptyList(), then = null) },
                onOpenCodeStudio = { projectId -> screen = Screen.CodeStudio(initialProjectId = projectId) },
                onOpenGameplay = { gameId -> screen = Screen.Gameplay(initialGameId = gameId) },
            )
            is Screen.Gameplay -> io.github.vidpro.ui.gameplay.GameplayScreen(
                initialGameId = s.initialGameId,
                onBack = { screen = Screen.Home },
                onOpenInVideoEditor = { mp4File, title, ratio, editorMode, highlightMomentsMs ->
                    scope.launch {
                        val proj = withContext(Threads.commands) {
                            val (pw, ph) = if (editorMode == io.github.vidpro.ui.gameplay.GameplayEditorMode.SHORTS_BLUR_9_16) {
                                1080u to 1920u
                            } else {
                                when (ratio) {
                                    io.github.vidpro.core.AnimCanvasRatio.PORTRAIT -> 1080u to 1920u
                                    io.github.vidpro.core.AnimCanvasRatio.LANDSCAPE -> 1920u to 1080u
                                    io.github.vidpro.core.AnimCanvasRatio.SQUARE -> 1080u to 1080u
                                }
                            }
                            val p = createProject(nextCharDraftName(title), pw, ph, 30u)
                            val session = MobileSession.open(p.path)
                            try {
                                if (editorMode == io.github.vidpro.ui.gameplay.GameplayEditorMode.SHORTS_BLUR_9_16) {
                                    session.setBackground(
                                        JSONObject().put("kind", "blur").put("blur", 65.0).toString(),
                                    )
                                }
                                if (mp4File.isFile) {
                                    val mediaDir = session.projectMediaDir().apply { mkdirs() }
                                    val dst = io.github.vidpro.engine.Media.uniqueFile(mediaDir, mp4File.name)
                                    mp4File.copyTo(dst, overwrite = true)
                                    val imported = session.import(dst.absolutePath)
                                    session.addToMain(listOf(imported.id), 0L)

                                    if (highlightMomentsMs.isNotEmpty()) {
                                        val sortedMarksUs = highlightMomentsMs
                                            .map { it * 1000L }
                                            .filter { it > 400_000L }
                                            .sorted()
                                        var lastSplitUs = 0L
                                        for (markUs in sortedMarksUs) {
                                            if (markUs - lastSplitUs < 400_000L) continue
                                            val currentMainClips = session.view().rows
                                                .firstOrNull { it.kind == io.github.vidpro.core.RowKind.MAIN }
                                                ?.clips
                                                .orEmpty()
                                            val targetClip = currentMainClips.firstOrNull { clip ->
                                                val endUs = clip.startUs + clip.durationUs
                                                markUs >= clip.startUs + 400_000L && markUs <= endUs - 400_000L
                                            }
                                            if (targetClip != null) {
                                                session.split(listOf(targetClip.id), markUs)
                                                lastSplitUs = markUs
                                            }
                                        }
                                    }
                                }
                                session.save()
                            } finally {
                                session.close()
                                runCatching { mp4File.delete() }
                            }
                            p
                        }
                        screen = Screen.Editor(proj.path, emptyList(), then = null)
                    }
                },
            )
            is Screen.CodeStudio -> io.github.vidpro.ui.code.CodeStudioScreen(
                initialProjectId = s.initialProjectId,
                onBack = { screen = Screen.Home },
                onOpenInVideoEditor = { spec ->
                    scope.launch {
                        val proj = withContext(Threads.commands) {
                            val ratio = spec.frameAnim?.canvasRatio ?: io.github.vidpro.core.AnimCanvasRatio.PORTRAIT
                            val (pw, ph) = when (ratio) {
                                io.github.vidpro.core.AnimCanvasRatio.PORTRAIT -> 1080u to 1920u
                                io.github.vidpro.core.AnimCanvasRatio.LANDSCAPE -> 1920u to 1080u
                                io.github.vidpro.core.AnimCanvasRatio.SQUARE -> 1080u to 1080u
                            }
                            val p = createProject(nextCharDraftName(spec.name), pw, ph, 30u)
                            val session = MobileSession.open(p.path)
                            try {
                                session.setBackground(JSONObject().put("kind", "color").put("color", "#0D1018").toString())
                                val durUs = ((spec.frameAnim?.totalDurationSec() ?: 4.0f) * 1_000_000f)
                                    .toLong().coerceIn(1_000_000L, 15_000_000L)
                                session.addCharacter(0L, durUs, spec.toJson().toString(), spec.name)
                                session.save()
                            } finally {
                                session.close()
                            }
                            p
                        }
                        screen = Screen.Editor(proj.path, emptyList(), then = null)
                    }
                },
                onOpenInGameplay = { codeProject ->
                    scope.launch {
                        val saved = withContext(Threads.commands) {
                            io.github.vidpro.core.GameplayStore.importFromHtmlContent(
                                context = context.applicationContext,
                                name = codeProject.name,
                                htmlCode = codeProject.htmlCode,
                                ratioId = codeProject.ratioId,
                                fps = codeProject.fps,
                            )
                        }
                        screen = Screen.Gameplay(initialGameId = saved.id)
                    }
                },
            )
            is Screen.CharacterStudio -> CharacterStudioScreen(
                initialCharId = s.initialCharId,
                onBack = { screen = Screen.Home },
                onUseOnMedia = { spec ->
                    MediaPick.open(MediaKinds.BOTH, multiple = true) { uris ->
                        if (uris.isNotEmpty()) {
                            scope.launch {
                                val proj = withContext(Threads.commands) {
                                    createProject(nextCharDraftName(spec.name), 1080u, 1920u, 30u)
                                }
                                screen = Screen.Editor(proj.path, uris, then = "char:${spec.id}")
                            }
                        }
                    }
                },
                onUseOnBlankVideo = { spec ->
                    scope.launch {
                        val proj = withContext(Threads.commands) {
                            val p = createProject(nextCharDraftName(spec.name), 1080u, 1920u, 30u)
                            val session = MobileSession.open(p.path)
                            try {
                                session.setBackground(JSONObject().put("kind", "color").put("color", "#141824").toString())
                                session.addCharacter(0L, 5_000_000L, spec.toJson().toString(), spec.name)
                                session.save()
                            } finally {
                                session.close()
                            }
                            p
                        }
                        screen = Screen.Editor(proj.path, emptyList(), then = null)
                    }
                },
            )
            is Screen.Editor -> EditorScreen(
                path = s.path,
                incoming = s.incoming,
                then = s.then,
                close = { screen = Screen.Home },
            )
        }
        io.github.vidpro.ui.common.MediaPickerHost()
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxSize().background(Palette.Black), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Palette.Accent)
    }
}

@Composable
private fun Failed(message: String) {
    Box(Modifier.fillMaxSize().background(Palette.Black), contentAlignment = Alignment.Center) {
        Text("The editor could not start: $message", style = Type.Body)
    }
}
