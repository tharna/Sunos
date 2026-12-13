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
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import fi.arcticloon.sunosonos.capture.SunoApp
import fi.arcticloon.sunosonos.ui.MainScreen
import fi.arcticloon.sunosonos.ui.MainViewModel
import fi.arcticloon.sunosonos.ui.UiEvent
import fi.arcticloon.sunosonos.ui.segoy.SegoyTheme
import fi.arcticloon.sunosonos.ui.segoy.Sg
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    /** Step 2 of consent: Android's "start recording or casting" dialog. */
    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == RESULT_OK && data != null) vm.onCaptureGranted(r.resultCode, data)
        else vm.onCaptureDenied("permission to record the Suno app's sound")
    }

    /** Step 1 of consent: playback capture runs on the record-audio permission. */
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

    private fun openSunoApp() {
        val pkg = SunoApp.find(this)?.packageName ?: return
        packageManager.getLaunchIntentForPackage(pkg)?.let { runCatching { startActivity(it) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.events.collect { e ->
                    when (e) {
                        UiEvent.RequestCapture -> requestCapture()
                        UiEvent.OpenSunoApp -> openSunoApp()
                    }
                }
            }
        }
        // "Share → Cast to Sonos" from the Suno app starts casting.
        if (savedInstanceState == null && intent?.action == Intent.ACTION_SEND) vm.startCasting()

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
                MainScreen(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_SEND) vm.startCasting()
    }
}
