package fi.arcticloon.sunosonos.capture

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import fi.arcticloon.sunosonos.suno.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * Plays songs in Suno's own web player (suno.com song pages) inside a WebView, so the
 * sound can be captured and sent to the speaker. It only presses play/pause on the page's
 * player and loads the next song when one ends; it never reads or downloads the audio file.
 *
 * Private songs need a suno.com sign-in inside this WebView (settings → playback).
 */
object CapturePlayer {

    data class State(
        val queue: List<Song> = emptyList(),
        val index: Int = -1,
        val playing: Boolean = false,
        val position: Double = 0.0,
        val duration: Double = 0.0,
        val status: String? = null,
    ) {
        val current: Song? get() = queue.getOrNull(index)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val main = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var context: MutableContextWrapper? = null
    private var polling = false
    private var loadTries = 0
    private var wantPlaying = true

    /** The WebView, created once with the application context and re-hosted by the activity. */
    @SuppressLint("SetJavaScriptEnabled")
    fun view(ctx: Context): WebView {
        webView?.let { wv ->
            context?.baseContext = ctx
            (wv.parent as? ViewGroup)?.removeView(wv)
            return wv
        }
        val wrapper = MutableContextWrapper(ctx)
        context = wrapper
        return WebView(wrapper).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    if (url.contains("/song/")) { loadTries = 0; startPolling() }
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false
            }
            webView = this
        }
    }

    // --- queue control -------------------------------------------------------------
    fun play(songs: List<Song>, start: Int = 0) = main.post {
        _state.value = State(queue = songs, index = start.coerceIn(0, maxOf(0, songs.lastIndex)), status = "loading…")
        wantPlaying = true
        loadCurrent()
    }

    fun enqueue(song: Song) = main.post { _state.update { it.copy(queue = it.queue + song) } }

    fun next() = main.post { jump(+1) }
    fun previous() = main.post {
        // Like most players: back to the start if we're a few seconds in, otherwise the previous song.
        if (_state.value.position > 5) js("(function(){var a=document.querySelector('audio');if(a){a.currentTime=0;}})()")
        else jump(-1)
    }

    fun pause() = main.post { wantPlaying = false; js(PAUSE_JS) }
    fun resume() = main.post { wantPlaying = true; js(PLAY_JS) }

    fun stop() = main.post {
        wantPlaying = false
        polling = false
        js(PAUSE_JS)
        webView?.loadUrl("about:blank")
        _state.value = State()
    }

    /** Open suno.com in the WebView so the user can sign in (cookies persist). */
    fun openSignIn() = main.post {
        polling = false
        webView?.loadUrl("https://suno.com/")
    }

    private fun jump(delta: Int) {
        val s = _state.value
        val target = s.index + delta
        if (target !in s.queue.indices) {
            if (delta > 0) { js(PAUSE_JS); _state.update { it.copy(playing = false, status = "end of queue") } }
            return
        }
        _state.update { it.copy(index = target, position = 0.0, duration = 0.0, status = "loading…") }
        wantPlaying = true
        loadCurrent()
    }

    private fun loadCurrent() {
        val song = _state.value.current ?: return
        LiveStream.title = "${song.artist} - ${song.title}"
        webView?.loadUrl("https://suno.com/song/${song.id}")
    }

    // --- page polling ----------------------------------------------------------------
    private fun startPolling() {
        if (polling) return
        polling = true
        main.post(object : Runnable {
            override fun run() {
                if (!polling) return
                poll()
                main.postDelayed(this, 1000)
            }
        })
    }

    private fun poll() {
        val wv = webView ?: return
        wv.evaluateJavascript(if (wantPlaying) STATE_AND_PLAY_JS else STATE_JS) { raw ->
            val json = runCatching { JSONObject(org.json.JSONTokener(raw).nextValue() as String) }.getOrNull()
            if (json == null || !json.optBoolean("audio")) {
                loadTries++
                _state.update { it.copy(status = if (loadTries > 15) "no player on the page; sign in to suno.com in settings → playback?" else "waiting for suno's player…") }
                return@evaluateJavascript
            }
            val ended = json.optBoolean("ended")
            _state.update {
                it.copy(
                    playing = !json.optBoolean("paused") && !ended,
                    position = json.optDouble("t", 0.0),
                    duration = json.optDouble("d", 0.0).takeUnless { d -> d.isNaN() || d.isInfinite() } ?: 0.0,
                    status = null,
                )
            }
            if (ended) jump(+1)
        }
    }

    private fun js(code: String) {
        webView?.evaluateJavascript(code, null)
    }

    private const val PAUSE_JS = "(function(){document.querySelectorAll('audio').forEach(function(a){a.pause();});})()"
    private const val PLAY_JS = "(function(){var a=document.querySelector('audio');if(a&&a.paused&&!a.ended){a.play().catch(function(){});}})()"

    /** Reports the page player's state; stops it at the end so the page doesn't auto-advance. */
    private const val STATE_JS = """
        (function(){
          var a=document.querySelector('audio');
          if(!a){return JSON.stringify({audio:false});}
          if(!a.__sunos){a.__sunos=true;a.addEventListener('ended',function(){a.__sunosEnded=true;a.pause();});}
          return JSON.stringify({audio:true,paused:a.paused,ended:!!(a.ended||a.__sunosEnded),t:a.currentTime,d:a.duration});
        })()"""

    /** As STATE_JS, and presses play when the page's player isn't playing yet. */
    private const val STATE_AND_PLAY_JS = """
        (function(){
          var a=document.querySelector('audio');
          if(!a){
            var b=document.querySelector('button[aria-label*="play" i],button[title*="play" i],[data-testid*="play" i]');
            if(b){b.click();}
            return JSON.stringify({audio:false});
          }
          if(!a.__sunos){a.__sunos=true;a.addEventListener('ended',function(){a.__sunosEnded=true;a.pause();});}
          if(a.paused&&!a.ended&&!a.__sunosEnded){
            a.play().catch(function(){
              var b=document.querySelector('button[aria-label*="play" i],button[title*="play" i],[data-testid*="play" i]');
              if(b){b.click();}
            });
          }
          return JSON.stringify({audio:true,paused:a.paused,ended:!!(a.ended||a.__sunosEnded),t:a.currentTime,d:a.duration});
        })()"""
}
