package fi.arcticloon.sunosonos

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import fi.arcticloon.sunosonos.capture.CapturePlayer
import fi.arcticloon.sunosonos.ui.MainScreen
import fi.arcticloon.sunosonos.ui.MainViewModel
import fi.arcticloon.sunosonos.ui.UiEvent
import fi.arcticloon.sunosonos.ui.segoy.Hairline
import fi.arcticloon.sunosonos.ui.segoy.SegoyTheme
import fi.arcticloon.sunosonos.ui.segoy.Sg
import fi.arcticloon.sunosonos.ui.segoy.SgButton
import fi.arcticloon.sunosonos.ui.segoy.SgButtonKind
import fi.arcticloon.sunosonos.ui.segoy.SgText
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    /** Step 2 of capture consent: Android's "start recording or casting" dialog. */
    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == RESULT_OK && data != null) vm.onCaptureGranted(r.resultCode, data)
        else vm.onCaptureDenied("permission to record this app's sound")
    }

    /** Step 1 of capture consent: playback capture runs on the record-audio permission. */
    private val micLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) askProjection() else vm.onCaptureDenied("the record-audio permission")
    }

    private fun askProjection() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun requestCapture() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            askProjection()
        } else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        if (savedInstanceState == null) handleIntent(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.events.collect { e ->
                    when (e) {
                        UiEvent.RequestCapture -> requestCapture()
                        is UiEvent.OpenInSunoApp -> openInSunoApp(e.url)
                    }
                }
            }
        }

        val settings = (application as App).settings
        setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            SegoyTheme(state.theme) {
                val dark = Sg.colors.isDark
                DisposableEffect(dark) {
                    val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                    else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                    onDispose { }
                }
                Box(Modifier.fillMaxSize()) {
                    MainScreen(vm, settings)

                    // Suno's web player. Normally a hidden 1-dp view (it must be attached to play);
                    // full screen while the user signs in to suno.com.
                    if (state.webOpen) {
                        BackHandler { vm.closeSunoWeb() }
                        Column(Modifier.fillMaxSize().background(Sg.colors.bg).statusBarsPadding()) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                SgButton("‹ done", { vm.closeSunoWeb() }, kind = SgButtonKind.Ghost)
                                SgText("suno.com sign-in", style = Sg.title, color = Sg.colors.fgStrong)
                            }
                            Hairline()
                            AndroidView(
                                factory = { ctx -> CapturePlayer.view(ctx) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    } else {
                        AndroidView(
                            factory = { ctx -> CapturePlayer.view(ctx) },
                            modifier = Modifier.size(1.dp).alpha(0.01f),
                        )
                    }
                }
            }
        }
    }

    /** Hand a suno.com link to the Suno app (or a browser), never back to Sunos. */
    private fun openInSunoApp(url: String) {
        val view = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        val chooser = Intent.createChooser(view, "Open in Suno").apply {
            putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(this@MainActivity, MainActivity::class.java)))
        }
        // Prefer the Suno app directly when it's installed and handles the link.
        val handlers = packageManager.queryIntentActivities(view, 0).filter { it.activityInfo.packageName != packageName }
        val suno = handlers.firstOrNull { it.activityInfo.packageName.contains("suno", ignoreCase = true) }
        runCatching {
            if (suno != null) startActivity(view.setPackage(suno.activityInfo.packageName)) else startActivity(chooser)
        }.onFailure { startActivity(chooser) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** "Share → Play on Sonos" from the Suno app, or a tapped suno.com song link. */
    private fun handleIntent(intent: Intent?) {
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString?.takeUnless { it.startsWith("sunos:") } // sign-in return link
            else -> null
        } ?: return
        vm.playShared(text)
    }
}
