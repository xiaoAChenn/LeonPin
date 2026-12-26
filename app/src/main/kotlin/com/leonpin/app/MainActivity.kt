package com.leonpin.app

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.leonpin.app.cutout.OnnxCutoutEngine
import com.leonpin.app.export.MediaExporter
import com.leonpin.app.media.AssetStore
import com.leonpin.app.media.LocalGalleryRepository
import com.leonpin.app.media.MediaImportService
import com.leonpin.app.render.CanvasCompositor
import com.leonpin.app.ui.EditorScreen
import com.leonpin.app.ui.EditorViewModel
import com.leonpin.app.ui.theme.LeonPinTheme
import com.leonpin.core.layout.MAX_BATCH_SLOTS

class MainActivity : ComponentActivity() {

    private lateinit var assetStore: AssetStore
    private lateinit var galleryRepository: LocalGalleryRepository
    private lateinit var cutoutEngine: OnnxCutoutEngine
    private lateinit var mediaImportService: MediaImportService
    private lateinit var compositor: CanvasCompositor
    private lateinit var exporter: MediaExporter
    private lateinit var editorState: EditorViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        val appContext = applicationContext
        assetStore = AssetStore(appContext)
        galleryRepository = LocalGalleryRepository(appContext)
        cutoutEngine = OnnxCutoutEngine(appContext)
        mediaImportService = MediaImportService(appContext, assetStore, cutoutEngine)
        compositor = CanvasCompositor(appContext)
        exporter = MediaExporter(appContext, compositor)
        editorState = EditorViewModel(
            scope = lifecycleScope,
            assetStore = assetStore,
            mediaImportService = mediaImportService,
            exporter = exporter,
        )

        handleShareIntent(intent)

        setContent {
            LeonPinTheme {
                EditorScreen(
                    state = editorState,
                    compositor = compositor,
                    assetStore = assetStore,
                    galleryRepository = galleryRepository,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::editorState.isInitialized) {
            handleShareIntent(intent)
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
            editorState.onExternalSharedMedia(sharedList)
            // Clear action so configuration changes do not re-import the same share intent.
            intent.action = Intent.ACTION_MAIN
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::cutoutEngine.isInitialized) {
            cutoutEngine.close()
        }
        if (::galleryRepository.isInitialized) {
            galleryRepository.clearThumbnails()
        }
        if (isFinishing && ::assetStore.isInitialized) {
            assetStore.clearAll()
        }
    }
}
