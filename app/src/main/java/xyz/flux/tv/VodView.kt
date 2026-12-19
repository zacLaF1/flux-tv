package xyz.flux.tv

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/** Lecteur plein écran pour films, épisodes et enregistrements, avec reprise et épisode suivant. */
class VodView(val act: MainActivity) : FrameLayout(act) {
    private val app = act.app
    private val main = Handler(Looper.getMainLooper())
    private val pv = PlayerView(act).apply {
        useController = true; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        controllerShowTimeoutMs = 4000; resizeMode = act.resizeMode(); setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        setShutterBackgroundColor(Color.BLACK)
    }
    private val title = act.text("", 18f, C.TX, true).apply {
        setPadding(28.dp, 22.dp, 28.dp, 40.dp)
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.argb(200, 0, 0, 0), Color.TRANSPARENT))
    }
    private val nextBtn = act.button("Épisode suivant ▶", true) { next?.let { open(it, false) } }
    private var v: Vod? = null
    private var next: Vod? = null

    private val saver = object : Runnable {
        override fun run() { saveProgress(); main.postDelayed(this, 5000) }
    }

    init {
        setBackgroundColor(Color.BLACK)
        addView(pv, flp(MATCH, MATCH))
        addView(title, flp(MATCH, WRAP, Gravity.TOP))
        nextBtn.visibility = View.GONE
        addView(nextBtn, flp(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { topMargin = 18.dp; rightMargin = 24.dp })
        pv.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { vis ->
            title.visibility = vis; if (next != null) nextBtn.visibility = vis
        })
    }

    fun open(item: Vod, resume: Boolean) {
        v = item
        next = item.series?.let { s ->
            val i = s.episodes.indexOfFirst { it.id == item.episode?.id }
            s.episodes.getOrNull(i + 1)?.let { e -> Vod(e.id, "${s.name} · S${e.season}E${e.episode} ${e.name}", e.url, s, e) }
        }
        title.text = item.title
        nextBtn.visibility = View.GONE
        visibility = View.VISIBLE
        pv.player = act.player.exo
        act.player.onStatus = { s, d -> if (s == "error") act.toast("Lecture impossible : $d") }
        act.player.onEnded = {
            app.store.clearProgress(app.progKey(item.id))
            val n = next
            if (n != null) { act.toast("Épisode suivant…"); open(n, false) } else close(true)
        }
        val start: Long = if (resume) (app.store.getProgress(app.progKey(item.id))?.first ?: 0L) else 0L
        act.player.play(item.url, null, live = false, startPosMs = start)
        item.series?.let { s -> item.episode?.let { e -> app.store.setString(app.progKey("last:${s.id}"), "${e.id}|S${e.season}E${e.episode}") } }
        main.removeCallbacks(saver); main.postDelayed(saver, 5000)
        pv.requestFocus(); pv.showController()
    }

    fun saveProgress() {
        val item = v ?: return
        if (visibility != View.VISIBLE || item.id == "file") return
        val x = act.player.exo
        val d = x.duration; val t = x.currentPosition
        if (d <= 0) return
        if (t > d - 90_000) app.store.clearProgress(app.progKey(item.id))
        else if (t > 30_000) app.store.setProgress(app.progKey(item.id), t, d)
    }

    fun close(notify: Boolean) {
        if (visibility != View.VISIBLE) return
        saveProgress()
        main.removeCallbacks(saver)
        act.player.onEnded = {}
        act.player.stop()
        pv.player = null
        visibility = View.GONE
        v = null
        if (notify) act.vodClosed()
    }

    fun setResize(m: Int) { pv.resizeMode = m }

    fun onKey(e: KeyEvent): Boolean {
        val x = act.player.exo
        if (e.keyCode == KeyEvent.KEYCODE_MENU) {
            act.pick("Options", listOf("▭  Format de l’image", "◩  Qualité de la vidéo")) { if (it == 0) act.pickAspect() else act.pickQuality() }
            return true
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { x.seekTo(x.currentPosition + 30_000); pv.showController(); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { x.seekTo((x.currentPosition - 10_000).coerceAtLeast(0)); pv.showController(); return true }
        }
        if (!pv.isControllerFullyVisible) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> { x.seekTo(x.currentPosition + 10_000); pv.showController(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { x.seekTo((x.currentPosition - 10_000).coerceAtLeast(0)); pv.showController(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { pv.showController(); return true }
            }
        }
        return false
    }
}
