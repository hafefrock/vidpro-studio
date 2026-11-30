package io.github.artcraftandroid.capcraft.ui.common

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type

/** What a pick may hold. */
enum class MediaKinds { VIDEO, IMAGE, BOTH }

/**
 * An open request for media: what it may hold, one or many, and where the choice goes. With
 * [onCollage], an option to pick 2 to 9 items as a Collage is offered alongside standard media selection.
 */
class MediaRequest(
    val kinds: MediaKinds,
    val multiple: Boolean,
    val onCancel: () -> Unit,
    val onPicked: (List<Uri>) -> Unit,
    val onCollage: ((List<Uri>) -> Unit)? = null,
)

/**
 * Privacy-first Android Photo Picker coordinator (Google Play Policy compliant — zero broad storage
 * or READ_MEDIA_* permissions required).
 */
object MediaPick {
    var request by mutableStateOf<MediaRequest?>(null)

    /** The project open in the editor, if any. */
    var project: String? = null

    fun open(
        kinds: MediaKinds,
        multiple: Boolean,
        onCancel: () -> Unit = {},
        onCollage: ((List<Uri>) -> Unit)? = null,
        onPicked: (List<Uri>) -> Unit,
    ) {
        request = MediaRequest(kinds, multiple, onCancel, onPicked, onCollage)
    }
}

/** Hosts the zero-permission Android Photo Picker flow at the root of the app. */
@Composable
fun MediaPickerHost() {
    val req = MediaPick.request ?: return
    var forCollage by remember(req) { mutableStateOf(false) }

    fun finish(uris: List<Uri>) {
        MediaPick.request = null
        if (uris.isEmpty()) req.onCancel() else req.onPicked(uris)
    }

    fun finishCollage(uris: List<Uri>) {
        MediaPick.request = null
        if (uris.size < 2) {
            if (uris.isEmpty()) req.onCancel() else req.onPicked(uris)
        } else {
            req.onCollage?.invoke(uris.take(9))
        }
    }

    val many = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (forCollage) finishCollage(uris) else finish(uris)
    }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        finish(listOfNotNull(uri))
    }

    val launchPicker: (Boolean) -> Unit = { collageMode ->
        forCollage = collageMode
        val type = when (req.kinds) {
            MediaKinds.VIDEO -> ActivityResultContracts.PickVisualMedia.VideoOnly
            MediaKinds.IMAGE -> ActivityResultContracts.PickVisualMedia.ImageOnly
            MediaKinds.BOTH -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
        }
        if (req.multiple || collageMode) {
            many.launch(PickVisualMediaRequest(type))
        } else {
            one.launch(PickVisualMediaRequest(type))
        }
    }

    if (req.onCollage == null) {
        LaunchedEffect(req) {
            launchPicker(false)
        }
        return
    }

    BackHandler {
        MediaPick.request = null
        req.onCancel()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                MediaPick.request = null
                req.onCancel()
            },
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Color(0xFF1A1A1A))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Add media", style = Type.BodyStrong.copy(color = Color.White, fontSize = 17.sp), modifier = Modifier.weight(1f))
                Box(
                    Modifier
                        .size(48.dp)
                        .testTag("close_media_choice_button")
                        .clickable {
                            MediaPick.request = null
                            req.onCancel()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.X, Color.White, size = 22.dp, description = "Close")
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Palette.Accent)
                    .testTag("pick_project_media_button")
                    .clickable { launchPicker(false) }
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(LucideIcons.Clapperboard, Palette.OnAccent, size = 22.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("New project", style = Type.BodyStrong.copy(color = Palette.OnAccent, fontSize = 15.sp))
                    Text("Select videos or photos from your library", style = Type.Small.copy(color = Color(0xCC000000)))
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF282828))
                    .testTag("pick_collage_media_button")
                    .clickable { launchPicker(true) }
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(LucideIcons.Grid3x3, Color.White, size = 22.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Collage (2–9 items)", style = Type.BodyStrong.copy(color = Color.White, fontSize = 15.sp))
                    Text("Arrange photos or videos in a grid layout", style = Type.Small.copy(color = Palette.TextSecondary))
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
