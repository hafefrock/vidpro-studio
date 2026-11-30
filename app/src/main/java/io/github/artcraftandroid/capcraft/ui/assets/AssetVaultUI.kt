package io.github.artcraftandroid.capcraft.ui.assets

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.ai.CharacterLockerStore
import io.github.artcraftandroid.capcraft.core.AssetKind
import io.github.artcraftandroid.capcraft.core.CharacterRig
import io.github.artcraftandroid.capcraft.core.CharacterSpec
import io.github.artcraftandroid.capcraft.core.CharacterStore
import io.github.artcraftandroid.capcraft.core.FrameAnimEngine
import io.github.artcraftandroid.capcraft.core.UserAssetItem
import io.github.artcraftandroid.capcraft.core.UserAssetStore
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import io.github.artcraftandroid.capcraft.ui.editor.panels.PanelFrame
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AssetFilterTab(val label: String) {
    ALL("Semua"),
    FAVORITE("Favorit"),
    CHARACTER("Karakter"),
    STICKER("Stiker"),
    AUDIO("Audio"),
    VIDEO("Video"),
}

private class VaultPalette(
    val bg: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val ink: Color,
    val muted: Color,
    val hairline: Color,
)

@Composable
private fun rememberVaultPalette(darkTheme: Boolean): VaultPalette = remember(darkTheme) {
    if (darkTheme) {
        VaultPalette(
            bg = Palette.Black,
            surface = Palette.Card,
            surfaceAlt = Palette.CardPressed,
            ink = Palette.Text,
            muted = Palette.TextSecondary,
            hairline = Palette.Divider,
        )
    } else {
        VaultPalette(
            bg = Color.White,
            surface = Color(0xFFF3F4F7),
            surfaceAlt = Color(0xFFE7E9EF),
            ink = Color(0xFF161823),
            muted = Color(0xFF7B7E88),
            hairline = Color(0xFFE9EAEE),
        )
    }
}

private val BUILT_IN_FOLDERS = setOf(
    UserAssetStore.DEFAULT_FOLDER,
    UserAssetStore.FOLDER_STUDIO,
    UserAssetStore.FOLDER_EXPORTS,
    UserAssetStore.FOLDER_AI,
    UserAssetStore.FOLDER_CODE_STUDIO,
)

/**
 * Shared Asset Vault UI used by Home Dashboard ("Assets" tab) and Video Editor (`Panel.Assets`).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AssetVaultContent(
    inEditorMode: Boolean,
    darkTheme: Boolean = if (inEditorMode) true else isSystemInDarkTheme(),
    modifier: Modifier = Modifier,
    onUseInVideo: ((item: UserAssetItem, asOverlay: Boolean) -> Unit)? = null,
    onCreateVideoFromAsset: ((UserAssetItem) -> Unit)? = null,
    onOpenCharacterStudio: ((String?) -> Unit)? = null,
    onOpenCodeStudio: ((String?) -> Unit)? = null,
    onToast: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = rememberVaultPalette(darkTheme)
    val audioPreview = remember { AssetAudioPreviewController() }
    DisposableEffect(Unit) { onDispose { audioPreview.stop() } }

    LaunchedEffect(CharacterStore.version.intValue) {
        withContext(Threads.commands) {
            runCatching { UserAssetStore.syncStudioCharacters(context) }
        }
    }

    val vaultVer = UserAssetStore.version.intValue
    val charVer = CharacterStore.version.intValue
    val allItems = remember(vaultVer, charVer) { UserAssetStore.loadAll(context) }
    val folders = remember(vaultVer) { UserAssetStore.loadFolders(context) }

    var activeFilter by remember { mutableStateOf(AssetFilterTab.ALL) }
    var activeFolder by remember { mutableStateOf<String?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    // Modals & action dialogs
    var showAddMenu by remember { mutableStateOf(false) }
    var showPackMenu by remember { mutableStateOf(false) }
    var pendingImageUri by remember { mutableStateOf<Uri?>(null) }
    var quickDrawOpen by remember { mutableStateOf(false) }
    var recordingOpen by remember { mutableStateOf(false) }
    var previewItem by remember { mutableStateOf<UserAssetItem?>(null) }
    var editingMetaItem by remember { mutableStateOf<UserAssetItem?>(null) }
    var creatingFolder by remember { mutableStateOf(false) }
    var deletingFolder by remember { mutableStateOf<String?>(null) }
    var busyLabel by remember { mutableStateOf<String?>(null) }

    val hasAnyModal = previewItem != null || showAddMenu || showPackMenu ||
        pendingImageUri != null || quickDrawOpen || recordingOpen ||
        editingMetaItem != null || creatingFolder || deletingFolder != null

    BackHandler(enabled = hasAnyModal || searchOpen) {
        when {
            pendingImageUri != null -> pendingImageUri = null
            quickDrawOpen -> quickDrawOpen = false
            recordingOpen -> recordingOpen = false
            editingMetaItem != null -> editingMetaItem = null
            creatingFolder -> creatingFolder = false
            deletingFolder != null -> deletingFolder = null
            previewItem != null -> {
                audioPreview.stop()
                previewItem = null
            }
            showAddMenu -> showAddMenu = false
            showPackMenu -> showPackMenu = false
            searchOpen -> {
                searchOpen = false
                searchQuery = ""
            }
        }
    }

    // System file / media pickers (Play-compliant Photo Picker & SAF)
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) pendingImageUri = uri
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                busyLabel = "Mengimpor video..."
                runCatching {
                    withContext(Threads.commands) {
                        UserAssetStore.importVideoFromUri(
                            context = context,
                            uri = uri,
                            folder = activeFolder ?: UserAssetStore.DEFAULT_FOLDER,
                        )
                    }
                }.onSuccess { imported ->
                    onToast("Video \"${imported.title}\" disimpan ke My Assets")
                }.onFailure {
                    onToast(it.message ?: "Gagal mengimpor video.")
                }
                busyLabel = null
            }
        }
    }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                busyLabel = "Mengimpor audio..."
                runCatching {
                    withContext(Threads.commands) {
                        UserAssetStore.importAudioFromUri(
                            context = context,
                            uri = uri,
                            folder = activeFolder ?: UserAssetStore.DEFAULT_FOLDER,
                        )
                    }
                }.onSuccess { imported ->
                    onToast("Audio \"${imported.title}\" disimpan ke My Assets")
                }.onFailure {
                    onToast(it.message ?: "Gagal mengimpor audio.")
                }
                busyLabel = null
            }
        }
    }
    val pickHtml = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                busyLabel = "Mengimpor file HTML..."
                runCatching {
                    withContext(Threads.commands) {
                        io.github.artcraftandroid.capcraft.core.CodeStudioStore.importHtmlFromUri(context, uri)
                    }
                }.onSuccess { imported ->
                    onOpenCodeStudio?.invoke(imported.id)
                }.onFailure {
                    onToast(it.message ?: "Gagal membaca file HTML.")
                }
                busyLabel = null
            }
        }
    }
    val exportZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            scope.launch {
                busyLabel = "Mengekspor paket ZIP..."
                runCatching {
                    withContext(Threads.commands) {
                        UserAssetStore.exportPackToUri(context, uri, folderFilter = activeFolder)
                    }
                }.onSuccess { count ->
                    onToast("Paket berisi $count aset berhasil diekspor")
                }.onFailure {
                    onToast(it.message ?: "Ekspor ZIP gagal.")
                }
                busyLabel = null
            }
        }
    }
    val importZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                busyLabel = "Mengimpor paket ZIP..."
                runCatching {
                    withContext(Threads.commands) { UserAssetStore.importPackFromUri(context, uri) }
                }.onSuccess { count ->
                    onToast("$count aset dari paket ZIP berhasil diimpor")
                }.onFailure {
                    onToast(it.message ?: "Impor ZIP gagal.")
                }
                busyLabel = null
            }
        }
    }

    val filtered = remember(allItems, activeFilter, activeFolder, searchQuery) {
        val q = searchQuery.trim().lowercase()
        allItems.filter { item ->
            val kindOk = when (activeFilter) {
                AssetFilterTab.ALL -> true
                AssetFilterTab.FAVORITE -> item.favorite
                AssetFilterTab.CHARACTER -> item.kind == AssetKind.CHARACTER_ANIM
                AssetFilterTab.STICKER -> item.kind == AssetKind.IMAGE_STICKER
                AssetFilterTab.AUDIO -> item.kind == AssetKind.AUDIO_SFX
                AssetFilterTab.VIDEO -> item.kind == AssetKind.VIDEO_BG
            }
            val folderOk = activeFolder == null || item.folder.equals(activeFolder, ignoreCase = true)
            val queryOk = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.folder.lowercase().contains(q) ||
                item.sourceLabel.lowercase().contains(q) ||
                item.kind.label.lowercase().contains(q)
            kindOk && folderOk && queryOk
        }
    }

    Box(modifier.fillMaxSize().background(colors.bg)) {
        Column(Modifier.fillMaxSize()) {
            // Top bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = if (inEditorMode) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!inEditorMode) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "My Assets",
                            style = Type.Title.copy(color = colors.ink, fontSize = 21.sp, fontWeight = FontWeight.Bold),
                        )
                        Text(
                            "${allItems.size} aset • ${folders.size} folder pack",
                            style = Type.Tiny.copy(color = colors.muted),
                        )
                    }
                } else {
                    Text(
                        "${filtered.size} aset tersedia",
                        style = Type.Tiny.copy(color = colors.muted),
                        modifier = Modifier.weight(1f),
                    )
                }

                // Search button
                VaultIconBtn(
                    icon = LucideIcons.Search,
                    tint = if (searchOpen) Palette.Accent else colors.ink,
                    bg = colors.surface,
                    desc = "Cari aset",
                    tag = "asset_search_toggle_btn",
                ) {
                    searchOpen = !searchOpen
                    if (!searchOpen) searchQuery = ""
                }
                Spacer(Modifier.width(6.dp))

                // New Folder button
                VaultIconBtn(
                    icon = LucideIcons.FolderOpen,
                    tint = colors.ink,
                    bg = colors.surface,
                    desc = "Buat folder",
                    tag = "asset_create_folder_btn",
                ) { creatingFolder = true }
                Spacer(Modifier.width(6.dp))

                // Export / Import ZIP Pack button
                VaultIconBtn(
                    icon = LucideIcons.Download,
                    tint = colors.ink,
                    bg = colors.surface,
                    desc = "Paket ZIP",
                    tag = "asset_pack_menu_btn",
                ) { showPackMenu = true }
                Spacer(Modifier.width(8.dp))

                // Primary "+ Tambah" CTA
                Row(
                    Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Palette.Accent)
                        .clickable { showAddMenu = true }
                        .padding(horizontal = 12.dp)
                        .testTag("asset_add_btn"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Glyph(LucideIcons.Plus, Palette.OnAccent, size = 15.dp)
                    Text(
                        "Tambah",
                        style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp),
                    )
                }
            }

            // Expandable Search bar
            if (searchOpen) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(colors.surface)
                        .border(1.dp, colors.hairline, RoundedCornerShape(11.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(LucideIcons.Search, colors.muted, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text("Cari stiker, karakter, audio, folder...", style = Type.Small.copy(color = colors.muted))
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = Type.Small.copy(color = colors.ink),
                            cursorBrush = SolidColor(Palette.Accent),
                            modifier = Modifier.fillMaxWidth().testTag("asset_search_input"),
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Glyph(
                            LucideIcons.X,
                            colors.muted,
                            size = 16.dp,
                            description = "Hapus pencarian",
                            modifier = Modifier.clickable { searchQuery = "" },
                        )
                    }
                }
            }

            // Category Filter Tabs
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AssetFilterTab.entries.forEach { tab ->
                    val selected = tab == activeFilter
                    val count = when (tab) {
                        AssetFilterTab.ALL -> allItems.size
                        AssetFilterTab.FAVORITE -> allItems.count { it.favorite }
                        AssetFilterTab.CHARACTER -> allItems.count { it.kind == AssetKind.CHARACTER_ANIM }
                        AssetFilterTab.STICKER -> allItems.count { it.kind == AssetKind.IMAGE_STICKER }
                        AssetFilterTab.AUDIO -> allItems.count { it.kind == AssetKind.AUDIO_SFX }
                        AssetFilterTab.VIDEO -> allItems.count { it.kind == AssetKind.VIDEO_BG }
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Palette.Accent else colors.surface)
                            .clickable { activeFilter = tab }
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (tab == AssetFilterTab.FAVORITE) {
                            Glyph(
                                LucideIcons.Star,
                                if (selected) Palette.OnAccent else Color(0xFFFFC83D),
                                size = 12.dp,
                            )
                        }
                        Text(
                            "${tab.label} ($count)",
                            style = Type.Tiny.copy(
                                color = if (selected) Palette.OnAccent else colors.ink,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 11.sp,
                            ),
                        )
                    }
                }
            }

            // Folder Pack Filter Row
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FolderChip(
                    label = "Semua Folder",
                    selected = activeFolder == null,
                    colors = colors,
                    onClick = { activeFolder = null },
                )
                folders.forEach { folder ->
                    val isCustom = folder !in BUILT_IN_FOLDERS
                    FolderChip(
                        label = folder,
                        selected = activeFolder == folder,
                        colors = colors,
                        onClick = { activeFolder = if (activeFolder == folder) null else folder },
                        onLongClick = if (isCustom) {
                            { deletingFolder = folder }
                        } else {
                            null
                        },
                    )
                }
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairline))

            // Grid Content or Empty State
            if (filtered.isEmpty()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(colors.surface),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(LucideIcons.Shapes, Palette.Accent, size = 26.dp)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (allItems.isEmpty()) "Brankas Asset Masih Kosong" else "Tidak Ada Aset yang Cocok",
                        style = Type.Body.copy(color = colors.ink, fontWeight = FontWeight.SemiBold),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (allItems.isEmpty()) {
                            "Tambahkan stiker PNG, video, rekaman audio, atau buat karakter & animasi dari Studio."
                        } else {
                            "Ubah filter kategori, folder pack, atau kata kunci pencarian."
                        },
                        style = Type.Tiny.copy(color = colors.muted),
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Palette.Accent)
                            .clickable { showAddMenu = true }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Glyph(LucideIcons.Plus, Palette.OnAccent, size = 15.dp)
                        Text("Tambah Asset Pertama", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold))
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(if (inEditorMode) 3 else 2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filtered, key = { it.id }) { item ->
                        AssetGridCard(
                            item = item,
                            colors = colors,
                            compact = inEditorMode,
                            playingAudio = audioPreview.playingAssetId == item.id,
                            onTap = { previewItem = item },
                            onToggleFav = { UserAssetStore.toggleFavorite(context, item.id) },
                            onToggleAudio = {
                                audioPreview.togglePlay(item, onError = onToast)
                            },
                            onQuickApply = {
                                if (inEditorMode) {
                                    onUseInVideo?.invoke(item, item.kind != AssetKind.VIDEO_BG)
                                } else {
                                    previewItem = item
                                }
                            },
                        )
                    }
                }
            }
        }

        // Loading indicator overlay
        busyLabel?.let { label ->
            Box(
                Modifier.fillMaxSize().background(Color(0x99000000)),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Palette.Panel)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(color = Palette.Accent, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(label, style = Type.Small.copy(color = Palette.Text))
                }
            }
        }

        // 1. Add Asset Choice Sheet
        if (showAddMenu) {
            VaultBottomSheet(
                title = "Tambah Asset Sendiri",
                onDismiss = { showAddMenu = false },
            ) {
                VaultActionOption(
                    icon = LucideIcons.ImagePlus,
                    title = "Pilih Gambar / Stiker",
                    subtitle = "Import foto/PNG dengan auto-crop & hapus latar sederhana",
                ) {
                    showAddMenu = false
                    pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                VaultActionOption(
                    icon = LucideIcons.Paintbrush,
                    title = "Gambar Stiker Baru",
                    subtitle = "Lukis stiker transparan langsung di kanvas",
                ) {
                    showAddMenu = false
                    quickDrawOpen = true
                }
                VaultActionOption(
                    icon = LucideIcons.Mic,
                    title = "Rekam Suara / SFX",
                    subtitle = "Rekam voiceover atau efek suara langsung dari mikrofon",
                ) {
                    showAddMenu = false
                    recordingOpen = true
                }
                VaultActionOption(
                    icon = LucideIcons.Music2,
                    title = "Pilih File Audio / Musik",
                    subtitle = "Tambahkan MP3, WAV, atau M4A dari perangkat",
                ) {
                    showAddMenu = false
                    pickAudio.launch(arrayOf("audio/*"))
                }
                VaultActionOption(
                    icon = LucideIcons.Film,
                    title = "Pilih Video / Background",
                    subtitle = "Tambahkan klip overlay atau latar video dari Galeri",
                ) {
                    showAddMenu = false
                    pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }
                if (onOpenCharacterStudio != null) {
                    VaultActionOption(
                        icon = LucideIcons.Sparkles,
                        title = "Buat Karakter / Animasi Baru",
                        subtitle = "Buka Studio Animasi & Rig lalu simpan otomatis ke My Assets",
                    ) {
                        showAddMenu = false
                        onOpenCharacterStudio(null)
                    }
                }
                if (onOpenCodeStudio != null) {
                    VaultActionOption(
                        icon = LucideIcons.Download,
                        title = "Impor File .HTML (Code Studio)",
                        subtitle = "Buka file .html dari perangkat untuk diedit, dipratinjau, & dijadikan video/overlay",
                    ) {
                        showAddMenu = false
                        pickHtml.launch(arrayOf("text/html", "application/xhtml+xml", "text/plain", "*/*"))
                    }
                    VaultActionOption(
                        icon = LucideIcons.SquarePlay,
                        title = "Buat Aset / Video dengan Kode (Code Studio)",
                        subtitle = "Tulis atau impor HTML/CSS/JS lalu render ke My Assets & Timeline",
                    ) {
                        showAddMenu = false
                        onOpenCodeStudio(null)
                    }
                }
            }
        }

        // 2. ZIP Pack Backup & Restore Sheet
        if (showPackMenu) {
            VaultBottomSheet(
                title = "Backup & Bagikan Pack (.zip)",
                onDismiss = { showPackMenu = false },
            ) {
                VaultActionOption(
                    icon = LucideIcons.Upload,
                    title = if (activeFolder != null) "Ekspor Folder \"$activeFolder\" (.zip)" else "Ekspor Semua Aset (.zip)",
                    subtitle = "Kemas gambar, audio, video, dan karakter ke satu file ZIP",
                ) {
                    showPackMenu = false
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                    val prefix = activeFolder?.replace(Regex("[^a-zA-Z0-9_-]"), "_") ?: "AllAssets"
                    exportZip.launch("CapCraft_${prefix}_$stamp.zip")
                }
                VaultActionOption(
                    icon = LucideIcons.Download,
                    title = "Impor Paket Asset (.zip)",
                    subtitle = "Pulihkan atau tambahkan pack aset CapCraft dari file ZIP",
                ) {
                    showPackMenu = false
                    importZip.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                }
            }
        }

        // 3. Image Import + Crop + BG Removal Dialog
        pendingImageUri?.let { uri ->
            ImageImportStudioDialog(
                uri = uri,
                folders = folders,
                defaultFolder = activeFolder ?: UserAssetStore.DEFAULT_FOLDER,
                onDismiss = { pendingImageUri = null },
                onImported = { imported ->
                    pendingImageUri = null
                    onToast("Gambar \"${imported.title}\" disimpan")
                },
                onError = { err ->
                    pendingImageUri = null
                    onToast(err)
                },
            )
        }

        // 4. Quick-Draw Sticker Canvas
        if (quickDrawOpen) {
            QuickDrawStickerDialog(
                folders = folders,
                defaultFolder = activeFolder ?: UserAssetStore.DEFAULT_FOLDER,
                onDismiss = { quickDrawOpen = false },
                onSaved = { saved ->
                    quickDrawOpen = false
                    onToast("Stiker \"${saved.title}\" disimpan")
                },
            )
        }

        // 5. Audio Recorder Dialog
        if (recordingOpen) {
            RecordAudioAssetDialog(
                folders = folders,
                defaultFolder = activeFolder ?: UserAssetStore.DEFAULT_FOLDER,
                onDismiss = { recordingOpen = false },
                onSaved = { saved ->
                    recordingOpen = false
                    onToast("Rekaman \"${saved.title}\" disimpan")
                },
                onError = { onToast(it) },
            )
        }

        // 6. Preview + 1-Tap Use Sheet
        previewItem?.let { item ->
            AssetPreviewSheet(
                item = item,
                inEditorMode = inEditorMode,
                isPlayingAudio = audioPreview.playingAssetId == item.id,
                onToggleAudio = { audioPreview.togglePlay(item, onError = onToast) },
                onDismiss = {
                    audioPreview.stop()
                    previewItem = null
                },
                onUseInVideo = { asOverlay ->
                    audioPreview.stop()
                    previewItem = null
                    if (inEditorMode) {
                        onUseInVideo?.invoke(item, asOverlay)
                    } else {
                        onCreateVideoFromAsset?.invoke(item)
                    }
                },
                onEditInStudio = { charId ->
                    audioPreview.stop()
                    previewItem = null
                    onOpenCharacterStudio?.invoke(charId)
                },
                onPinToLocker = { charId ->
                    scope.launch {
                        val pinned = withContext(Threads.commands) {
                            val spec = CharacterStore.findById(context, charId) ?: return@withContext false
                            val profile = CharacterLockerStore.createFromCharacterSpec(spec)
                            CharacterLockerStore.upsert(context, profile)
                            true
                        }
                        onToast(if (pinned) "Karakter disematkan ke AI Locker" else "Karakter tidak ditemukan")
                    }
                },
                onToggleFavorite = {
                    UserAssetStore.toggleFavorite(context, item.id)
                    previewItem = item.copy(favorite = !item.favorite)
                },
                onRenameMove = {
                    editingMetaItem = item
                },
                onDelete = {
                    audioPreview.stop()
                    previewItem = null
                    UserAssetStore.delete(context, item.id)
                    onToast("\"${item.title}\" dihapus")
                },
            )
        }

        // 7. Rename & Move Folder Dialog
        editingMetaItem?.let { item ->
            RenameMoveAssetDialog(
                item = item,
                folders = folders,
                onDismiss = { editingMetaItem = null },
                onSave = { newTitle, newFolder ->
                    UserAssetStore.renameAndMove(context, item.id, newTitle, newFolder)
                    if (previewItem?.id == item.id) {
                        previewItem = item.copy(title = newTitle.ifBlank { item.title }, folder = newFolder)
                    }
                    editingMetaItem = null
                    onToast("Aset diperbarui")
                },
            )
        }

        // 8. Create Folder Dialog
        if (creatingFolder) {
            CreateFolderDialog(
                onDismiss = { creatingFolder = false },
                onCreate = { name ->
                    UserAssetStore.createFolder(context, name)
                    activeFolder = name.trim().take(28)
                    creatingFolder = false
                    onToast("Folder \"$name\" dibuat")
                },
            )
        }

        // 9. Delete Custom Folder Confirm
        deletingFolder?.let { folderName ->
            VaultBottomSheet(title = "Hapus Folder \"$folderName\"?", onDismiss = { deletingFolder = null }) {
                Text(
                    "Semua aset di dalam folder ini akan dipindahkan ke folder \"${UserAssetStore.DEFAULT_FOLDER}\".",
                    style = Type.Small.copy(color = Palette.TextSecondary),
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Card)
                            .clickable { deletingFolder = null },
                        contentAlignment = Alignment.Center,
                    ) { Text("Batal", style = Type.Small.copy(color = Palette.Text)) }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF3E1F24))
                            .clickable {
                                UserAssetStore.deleteFolder(context, folderName)
                                if (activeFolder == folderName) activeFolder = null
                                deletingFolder = null
                                onToast("Folder dihapus")
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text("Hapus Folder", style = Type.Small.copy(color = Color(0xFFFF7A88), fontWeight = FontWeight.Bold)) }
                }
            }
        }
    }
}

/** Video Editor bottom sheet panel for browsing & inserting My Assets in 1 tap. */
@Composable
fun AssetsEditorPanel(vm: EditorViewModel) {
    PanelFrame("My Assets", vm, towering = true, titleOnTop = true) {
        AssetVaultContent(
            inEditorMode = true,
            darkTheme = true,
            modifier = Modifier.fillMaxSize(),
            onUseInVideo = { item, asOverlay ->
                vm.addAssetToTimeline(item, asOverlay = asOverlay)
                vm.panel = null
            },
            onToast = { vm.message = it },
        )
    }
}

/** Compact picker modal used by Character Studio -> Parts tab ("Dari Asset") to apply a sticker image to a bone part. */
@Composable
fun AssetStickerPickerDialog(
    onPick: (UserAssetItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val items = remember(UserAssetStore.version.intValue) {
        UserAssetStore.loadAll(context).filter { it.kind == AssetKind.IMAGE_STICKER }
    }
    BackHandler { onDismiss() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xB8000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(420.dp)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Glyph(LucideIcons.Shapes, Palette.Accent, size = 18.dp)
                    Text("Pilih Gambar dari My Assets", style = Type.Title.copy(fontSize = 15.sp))
                }
                Box(Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Tutup")
                }
            }
            if (items.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "Belum ada stiker/gambar di My Assets. Tambahkan dulu lewat tab Assets.",
                        style = Type.Small.copy(color = Palette.TextSecondary),
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items, key = { it.id }) { item ->
                        val bmp = rememberAssetThumbnail(item)
                        Column(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Palette.Card)
                                .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                                .clickable { onPick(item) }
                                .padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(7.dp)).background(Color(0xFF1A1E29)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (bmp != null) {
                                    Image(bmp.asImageBitmap(), contentDescription = item.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                } else {
                                    Glyph(LucideIcons.Image, Palette.TextSecondary, size = 24.dp)
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(item.title, style = Type.Tiny.copy(color = Palette.Text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultIconBtn(
    icon: ImageVector,
    tint: Color,
    bg: Color,
    desc: String,
    tag: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(icon, tint, size = 17.dp, description = desc)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderChip(
    label: String,
    selected: Boolean,
    colors: VaultPalette,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Color(0xFF1A3A44) else colors.surface)
            .border(1.dp, if (selected) Palette.Accent else colors.hairline, RoundedCornerShape(8.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Glyph(LucideIcons.Folder, if (selected) Palette.Accent else colors.muted, size = 11.dp)
        Text(
            label,
            style = Type.Tiny.copy(
                color = if (selected) Palette.Accent else colors.muted,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                fontSize = 10.sp,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun rememberAssetThumbnail(item: UserAssetItem): Bitmap? {
    val context = LocalContext.current
    val thumb by produceState<Bitmap?>(initialValue = null, item.id, item.filePath, item.characterId) {
        value = withContext(Threads.thumbnails) {
            runCatching {
                when (item.kind) {
                    AssetKind.IMAGE_STICKER -> {
                        val f = File(item.filePath)
                        if (!f.isFile) return@runCatching null
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(f.absolutePath, bounds)
                        val maxSide = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                        var sample = 1
                        while (maxSide / sample > 280) sample *= 2
                        BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                    }
                    AssetKind.CHARACTER_ANIM -> {
                        val spec = item.characterId?.let { CharacterStore.findById(context, it) } ?: return@runCatching null
                        val fa = spec.frameAnim
                        if (fa != null && fa.frames.isNotEmpty()) {
                            val first = FrameAnimEngine.compositeFile(context, fa.animDirId, fa.frames.first().id)
                            if (first.isFile) {
                                return@runCatching BitmapFactory.decodeFile(
                                    first.absolutePath,
                                    BitmapFactory.Options().apply { inSampleSize = 2 },
                                )
                            }
                        }
                        val bmp = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
                        CharacterRig.drawCharacter(AndroidCanvas(bmp), spec, 192f, 192f, 0.0, poseOverride = spec.basePose)
                        bmp
                    }
                    AssetKind.VIDEO_BG -> {
                        val f = File(item.filePath)
                        if (!f.isFile) return@runCatching null
                        val mmr = MediaMetadataRetriever()
                        try {
                            mmr.setDataSource(f.absolutePath)
                            mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        } finally {
                            runCatching { mmr.release() }
                        }
                    }
                    AssetKind.AUDIO_SFX -> null
                }
            }.getOrNull()
        }
    }
    return thumb
}

@Composable
private fun AssetGridCard(
    item: UserAssetItem,
    colors: VaultPalette,
    compact: Boolean,
    playingAudio: Boolean,
    onTap: () -> Unit,
    onToggleFav: () -> Unit,
    onToggleAudio: () -> Unit,
    onQuickApply: () -> Unit,
) {
    val thumb = rememberAssetThumbnail(item)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
            .clickable(onClick = onTap)
            .padding(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(if (compact) 1.15f else 1.25f)
                .clip(RoundedCornerShape(9.dp))
                .background(if (item.kind == AssetKind.AUDIO_SFX) Color(0xFF1D2434) else Color(0xFF181C26)),
            contentAlignment = Alignment.Center,
        ) {
            if (item.kind == AssetKind.IMAGE_STICKER || item.kind == AssetKind.CHARACTER_ANIM) {
                Canvas(Modifier.fillMaxSize()) {
                    val cell = 10.dp.toPx()
                    val cols = (size.width / cell).toInt() + 1
                    val rows = (size.height / cell).toInt() + 1
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            drawRect(
                                color = if ((r + c) % 2 == 0) Color(0xFF242937) else Color(0xFF1B1F2B),
                                topLeft = Offset(c * cell, r * cell),
                                size = Size(cell, cell),
                            )
                        }
                    }
                }
            }

            if (item.kind == AssetKind.AUDIO_SFX) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (playingAudio) Palette.Accent else Color(0x33FFFFFF))
                            .clickable(onClick = onToggleAudio),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(
                            if (playingAudio) LucideIcons.Pause else LucideIcons.Play,
                            if (playingAudio) Palette.OnAccent else Color.White,
                            size = 18.dp,
                            description = if (playingAudio) "Jeda audio" else "Putar audio",
                        )
                    }
                    Text(
                        if (item.durationMs > 0L) formatAssetDuration(item.durationMs) else "Audio",
                        style = Type.Tiny.copy(color = Color(0xFFB5C4DB), fontSize = 10.sp),
                    )
                }
            } else if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = item.title,
                    contentScale = if (item.kind == AssetKind.VIDEO_BG) ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(if (item.kind == AssetKind.VIDEO_BG) 0.dp else 4.dp),
                )
            } else {
                Glyph(kindIcon(item.kind), colors.muted, size = 26.dp)
            }

            // Type badge (top-left)
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xAA0D1018))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Glyph(kindIcon(item.kind), Palette.Accent, size = 10.dp)
                if (item.durationMs > 0L && item.kind != AssetKind.AUDIO_SFX) {
                    Text(formatAssetDuration(item.durationMs), style = Type.Tiny.copy(color = Color.White, fontSize = 9.sp))
                }
            }

            // Favorite star (top-right)
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(0x990D1018))
                    .clickable(onClick = onToggleFav),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(
                    LucideIcons.Star,
                    if (item.favorite) Color(0xFFFFC83D) else Color(0xAAFFFFFF),
                    size = 13.dp,
                    description = "Favorit",
                )
            }

            // 1-Tap Use pill when inside Editor
            if (compact) {
                Row(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Palette.Accent)
                        .clickable(onClick = onQuickApply)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Glyph(LucideIcons.Plus, Palette.OnAccent, size = 10.dp)
                    Text("Pakai", style = Type.Tiny.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold, fontSize = 9.sp))
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            item.title,
            style = Type.Small.copy(color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = if (compact) 11.sp else 13.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${item.folder} • ${item.sourceLabel}",
            style = Type.Tiny.copy(color = colors.muted, fontSize = 10.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AssetPreviewSheet(
    item: UserAssetItem,
    inEditorMode: Boolean,
    isPlayingAudio: Boolean,
    onToggleAudio: () -> Unit,
    onDismiss: () -> Unit,
    onUseInVideo: (asOverlay: Boolean) -> Unit,
    onEditInStudio: (String) -> Unit,
    onPinToLocker: (String) -> Unit,
    onToggleFavorite: () -> Unit,
    onRenameMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val thumb = rememberAssetThumbnail(item)
    VaultBottomSheet(title = item.title, onDismiss = onDismiss) {
        // Preview Canvas
        Box(
            Modifier
                .fillMaxWidth()
                .height(170.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF171B24))
                .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (item.kind == AssetKind.AUDIO_SFX) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Palette.Accent)
                            .clickable(onClick = onToggleAudio),
                        contentAlignment = Alignment.Center,
                    ) {
                        Glyph(
                            if (isPlayingAudio) LucideIcons.Pause else LucideIcons.Play,
                            Palette.OnAccent,
                            size = 24.dp,
                            description = if (isPlayingAudio) "Jeda" else "Putar",
                        )
                    }
                    Text(
                        if (isPlayingAudio) "Sedang memutar audio..." else "Ketuk Play untuk pratinjau audio (${formatAssetDuration(item.durationMs)})",
                        style = Type.Small.copy(color = Palette.TextSecondary),
                    )
                }
            } else if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = item.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                )
            } else {
                Glyph(kindIcon(item.kind), Palette.TextSecondary, size = 40.dp)
            }
        }

        val info = buildString {
            append(item.kind.label)
            append(" • Folder: ${item.folder}")
            if (item.width > 0 && item.height > 0) append(" • ${item.width}x${item.height}")
            if (item.durationMs > 0L) append(" • ${formatAssetDuration(item.durationMs)}")
        }
        Text(info, style = Type.Tiny.copy(color = Palette.TextSecondary))

        // 1-Tap Use Actions
        when (item.kind) {
            AssetKind.CHARACTER_ANIM -> {
                SheetPrimaryBtn(
                    icon = LucideIcons.Film,
                    label = if (inEditorMode) "Tambahkan ke Timeline" else "Buat Video dengan Aset Ini",
                ) { onUseInVideo(true) }
                item.characterId?.let { cid ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SheetSecondaryBtn(LucideIcons.Paintbrush, "Edit di Studio", Modifier.weight(1f)) {
                            onEditInStudio(cid)
                        }
                        SheetSecondaryBtn(LucideIcons.Bookmark, "AI Locker", Modifier.weight(1f)) {
                            onPinToLocker(cid)
                        }
                    }
                }
            }
            AssetKind.IMAGE_STICKER -> {
                if (inEditorMode) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SheetPrimaryBtn(LucideIcons.Sticker, "Pakai sbg Stiker", Modifier.weight(1f)) { onUseInVideo(false) }
                        SheetSecondaryBtn(LucideIcons.Layers, "Pakai sbg Overlay", Modifier.weight(1f)) { onUseInVideo(true) }
                    }
                } else {
                    SheetPrimaryBtn(LucideIcons.Film, "Buat Video dari Gambar Ini") { onUseInVideo(false) }
                }
            }
            AssetKind.AUDIO_SFX -> {
                SheetPrimaryBtn(
                    icon = LucideIcons.Music2,
                    label = if (inEditorMode) "Masukkan Audio ke Timeline" else "Buat Video dengan Audio Ini",
                ) { onUseInVideo(true) }
            }
            AssetKind.VIDEO_BG -> {
                if (inEditorMode) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SheetPrimaryBtn(LucideIcons.Layers, "Tambah sbg Overlay", Modifier.weight(1f)) { onUseInVideo(true) }
                        SheetSecondaryBtn(LucideIcons.Film, "Klip Utama", Modifier.weight(1f)) { onUseInVideo(false) }
                    }
                } else {
                    SheetPrimaryBtn(LucideIcons.Film, "Mulai Proyek Video Baru") { onUseInVideo(false) }
                }
            }
        }

        // Organization & management bar
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetSecondaryBtn(
                icon = LucideIcons.Star,
                label = if (item.favorite) "Di Favorit" else "Favorit",
                modifier = Modifier.weight(1f),
                tint = if (item.favorite) Color(0xFFFFC83D) else Palette.Text,
            ) { onToggleFavorite() }
            SheetSecondaryBtn(
                icon = LucideIcons.Pencil,
                label = "Ubah/Folder",
                modifier = Modifier.weight(1f),
            ) { onRenameMove() }
            SheetSecondaryBtn(
                icon = LucideIcons.Trash2,
                label = "Hapus",
                modifier = Modifier.weight(1f),
                tint = Color(0xFFFF7A88),
            ) { onDelete() }
        }
    }
}

@Composable
private fun RenameMoveAssetDialog(
    item: UserAssetItem,
    folders: List<String>,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var title by remember(item.id) { mutableStateOf(item.title) }
    var folder by remember(item.id) { mutableStateOf(item.folder) }
    VaultBottomSheet(title = "Ubah Nama & Folder", onDismiss = onDismiss) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Card)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            BasicTextField(
                value = title,
                onValueChange = { title = it.take(40) },
                singleLine = true,
                textStyle = Type.Body.copy(color = Palette.Text),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text("Pilih Folder Pack", style = Type.Tiny.copy(color = Palette.TextSecondary))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            folders.forEach { f ->
                val active = f == folder
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) Palette.Accent else Palette.Card)
                        .clickable { folder = f }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(f, style = Type.Tiny.copy(color = if (active) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.Medium))
                }
            }
        }
        SheetPrimaryBtn(LucideIcons.Check, "Simpan Perubahan") {
            onSave(title, folder)
        }
    }
}

@Composable
private fun CreateFolderDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    VaultBottomSheet(title = "Buat Folder Pack Baru", onDismiss = onDismiss) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Card)
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            if (name.isEmpty()) Text("Misal: Stiker Komedi, Intro Pack...", style = Type.Small.copy(color = Palette.TextSecondary))
            BasicTextField(
                value = name,
                onValueChange = { name = it.take(28) },
                singleLine = true,
                textStyle = Type.Body.copy(color = Palette.Text),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.fillMaxWidth().testTag("create_folder_input"),
            )
        }
        SheetPrimaryBtn(LucideIcons.Folder, "Buat Folder") {
            if (name.isNotBlank()) onCreate(name)
        }
    }
}

@Composable
private fun VaultBottomSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = Type.Title.copy(fontSize = 16.sp, color = Palette.Text), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box(Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Tutup")
                }
            }
            content()
        }
    }
}

@Composable
private fun VaultActionOption(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1A363E)),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(icon, Palette.Accent, size = 18.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = Type.Tiny.copy(color = Palette.TextSecondary))
        }
        Glyph(LucideIcons.ChevronRight, Palette.TextSecondary, size = 16.dp)
    }
}

@Composable
private fun SheetPrimaryBtn(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(Palette.Accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, Palette.OnAccent, size = 15.dp)
        Spacer(Modifier.width(6.dp))
        Text(label, style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SheetSecondaryBtn(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = Palette.Text,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .height(42.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(Palette.Card)
            .border(1.dp, Palette.Divider, RoundedCornerShape(11.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, tint, size = 14.dp)
        Spacer(Modifier.width(5.dp))
        Text(label, style = Type.Tiny.copy(color = tint, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun kindIcon(kind: AssetKind): ImageVector = when (kind) {
    AssetKind.CHARACTER_ANIM -> LucideIcons.Sparkles
    AssetKind.IMAGE_STICKER -> LucideIcons.Sticker
    AssetKind.AUDIO_SFX -> LucideIcons.Music2
    AssetKind.VIDEO_BG -> LucideIcons.Film
}

private fun formatAssetDuration(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = (ms / 1000L).coerceAtLeast(1L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%d:%02d".format(Locale.US, mins, secs)
}
