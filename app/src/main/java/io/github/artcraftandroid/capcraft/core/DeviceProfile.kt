package io.github.artcraftandroid.capcraft.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * Runtime hardware/memory tier classification so budget phones (e.g. 3-4 GB RAM, MediaTek Helio G-series)
 * automatically use tighter bitmap caches, lower thumbnail concurrency, and 360p CPU fallback sizing
 * while keeping GPU direct preview smooth and full-resolution export untouched.
 */
internal object DeviceProfile {
    @Volatile
    var isConstrainedDevice: Boolean = false
        private set

    @Volatile
    var totalRamMb: Int = 4096
        private set

    fun init(context: Context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        val hasMem = runCatching {
            am?.getMemoryInfo(info)
            info.totalMem > 0L
        }.getOrDefault(false)
        val ramMb = if (hasMem) (info.totalMem / (1024L * 1024L)).toInt() else 4096
        val lowRam = am?.isLowRamDevice == true
        totalRamMb = ramMb
        isConstrainedDevice = lowRam || ramMb in 1..4600 || isEntryLevelSoc()
    }

    private fun isEntryLevelSoc(): Boolean {
        val soc = buildString {
            if (Build.VERSION.SDK_INT >= 31) {
                append(Build.SOC_MODEL).append(' ')
            }
            append(Build.HARDWARE).append(' ').append(Build.BOARD)
        }.lowercase()
        val slowTokens = arrayOf(
            "mt6761", "mt6762", "mt6765", "mt6768", "mt6739", "mt6580",
            "helio a", "helio p22", "helio p35", "helio g25", "helio g35", "helio g36", "helio g37",
            "sc9863", "unisoc", "t606", "sdm4", "qm215", "exynos850",
        )
        return slowTokens.any { it in soc }
    }

    val frameCacheBytes: Int
        get() = if (isConstrainedDevice) 20 * 1024 * 1024 else 48 * 1024 * 1024

    val stripCacheBytes: Int
        get() = if (isConstrainedDevice) 24 * 1024 * 1024 else 64 * 1024 * 1024

    val mmrPoolSize: Int
        get() = if (isConstrainedDevice) 2 else 4

    val thumbnailParallelism: Int
        get() = if (isConstrainedDevice) 1 else 2

    val tileCacheBytes: Int
        get() = if (isConstrainedDevice) 12 * 1024 * 1024 else 32 * 1024 * 1024

    val previewTileSide: Int
        get() = if (isConstrainedDevice) 144 else 216

    val audioWindowUs: Long
        get() = if (isConstrainedDevice) 5_000_000L else 12_000_000L

    val uiPlayheadTickMs: Long
        get() = if (isConstrainedDevice) 42L else 33L

    val previewPlaybackMaxFps: Long
        get() = if (isConstrainedDevice) 24L else 30L

    val proxyTargetFps: Int
        get() = if (isConstrainedDevice) 24 else 30

    val proxyBitrate: Int
        get() = if (isConstrainedDevice) 650_000 else 850_000

    fun previewMaxShortSide(playing: Boolean): Float =
        if (playing && isConstrainedDevice) 360f else 480f
}
