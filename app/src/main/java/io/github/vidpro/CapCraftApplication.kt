package io.github.vidpro

import android.app.Application
import android.content.ComponentCallbacks2
import io.github.vidpro.core.SpeechEngine
import io.github.vidpro.core.init
import io.github.vidpro.core.trimMemory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class CapCraftApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The engine, started once per process on a background thread. */
    val engine: Deferred<Result<Unit>> by lazy {
        scope.async {
            runCatching {
                File(cacheDir, "exports").mkdirs()
                io.github.vidpro.core.DeviceProfile.init(this@CapCraftApplication)
                SpeechEngine.setContext(this@CapCraftApplication)
                init(filesDir.absolutePath, cacheDir.absolutePath)
                engineLoaded = true
            }
        }
    }

    @Volatile
    private var engineLoaded = false

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && engineLoaded) {
            scope.launch { runCatching { trimMemory() } }
        }
    }
}
