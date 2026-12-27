package com.leonpin.app

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.leonpin.app.cutout.OnnxCutoutEngine
import com.leonpin.app.export.MediaExporter
import com.leonpin.app.media.AssetStore
import com.leonpin.app.media.DraftStore
import com.leonpin.app.media.LocalGalleryRepository
import com.leonpin.app.media.MediaImportService
import com.leonpin.app.render.CanvasCompositor
import com.leonpin.app.ui.EditorScreen
import com.leonpin.app.ui.EditorViewModel
import com.leonpin.app.ui.theme.LeonPinTheme
import com.leonpin.core.layout.MAX_BATCH_SLOTS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class EditorSessionHolder(appContext: Context) : ViewModel() {

    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val assetStore = AssetStore(appContext)
    val galleryRepository = LocalGalleryRepository(appContext)
    val cutoutEngine = OnnxCutoutEngine(appContext)
    val mediaImportService = MediaImportService(appContext, assetStore, cutoutEngine)
    val compositor = CanvasCompositor()
    val exporter = MediaExporter(appContext, compositor)
    val draftStore = DraftStore(appContext)
    val editorState = EditorViewModel(
        scope = sessionScope,
        assetStore = assetStore,
        mediaImportService = mediaImportService,
        exporter = exporter,
        draftStore = draftStore,
    )

    override fun onCleared() {
        super.onCleared()
        sessionScope.cancel()
        cutoutEngine.close()
        galleryRepository.clearThumbnails()
        compositor.invalidateAssetCache()
        // Intentionally keep on-disk draft and asset cache so background kills or restarts restore work.
    }

    class Factory(private val appContext: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(EditorSessionHolder::class.java)) {
                "Unsupported ViewModel class: ${modelClass.name}"
            }
            return EditorSessionHolder(appContext) as T
        }
    }
}

class MainActivity : ComponentActivity() {

    private lateinit var session: EditorSessionHolder

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        session = ViewModelProvider(
            this,
            EditorSessionHolder.Factory(applicationContext),
        )[EditorSessionHolder::class.java]

        handleShareIntent(intent)

        setContent {
            LeonPinTheme {
                EditorScreen(
                    state = session.editorState,
                    compositor = session.compositor,
                    assetStore = session.assetStore,
                    galleryRepository = session.galleryRepository,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::session.isInitialized) {
            handleShareIntent(intent)
        }
    }

    override fun onStop() {
        super.onStop()
        if (::session.isInitialized) {
            session.editorState.flushDraftIfPending()
        }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        val uris = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.let { uris.add(it) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.forEach { uris.add(it) }
            }
            else -> return
        }

        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        }

        if (uris.isNotEmpty()) {
            val sharedList = uris.toList().take(MAX_BATCH_SLOTS)
            session.editorState.onExternalSharedMedia(sharedList)
            // Clear action so configuration changes do not re-import the same share intent.
            intent.action = Intent.ACTION_MAIN
        }
    }
}
