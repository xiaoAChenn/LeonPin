package com.leonpin.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.leonpin.app.cutout.OnnxCutoutEngine
import com.leonpin.app.export.MediaExporter
import com.leonpin.app.media.AssetStore
import com.leonpin.app.media.MediaImportService
import com.leonpin.app.render.CanvasCompositor
import com.leonpin.app.ui.EditorScreen
import com.leonpin.app.ui.EditorViewModel
import com.leonpin.app.ui.theme.LeonPinTheme

class MainActivity : ComponentActivity() {

    private lateinit var assetStore: AssetStore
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

        setContent {
            LeonPinTheme {
                EditorScreen(
                    state = editorState,
                    compositor = compositor,
                    assetStore = assetStore,
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::cutoutEngine.isInitialized) {
            cutoutEngine.close()
        }
        if (isFinishing && ::assetStore.isInitialized) {
            assetStore.clearAll()
        }
    }
}
