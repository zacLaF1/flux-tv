package xyz.flux.tv

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory

data class StreamStats(
    val active: Boolean, val playing: Boolean, val kbps: Long, val buffer: Float, val dropped: Int, val total: Int,
    val stalls2m: Int, val reconnects5m: Int, val startMs: Long?, val width: Int, val height: Int, val lastError: String,
)

/**
 * Lecteur ExoPlayer avec reprise automatique : 2 nouveaux essais, puis l'URL de secours (.m3u8),
 * et suivi des statistiques (débit, tampon, coupures, images perdues).
 */
class FluxPlayer(private val ctx: Context, private val bufferSec: () -> Int) {
    var onStatus: (String, String?) -> Unit = { _, _ -> }
    var onEnded: () -> Unit = {}
    private val main = Handler(Looper.getMainLooper())
    private val bandwidth = DefaultBandwidthMeter.Builder(ctx).build()
    val exo: ExoPlayer = build()

    private var url = ""; private var alt: String? = null; private var live = true
    private var retries = 0; private var token = 0
    private var active = false
    private val stalls = ArrayDeque<Long>(); private val reconnects = ArrayDeque<Long>()
    /** Depuis quand l'image est figée en attente de données (0 = elle joue). */
    @Volatile var bufferingSince = 0L; private set
    private var dropped = 0; private var startMs: Long? = null; private var t0 = 0L; private var lastError = ""

    private fun build(): ExoPlayer {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(Http.userAgent).setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10000).setReadTimeoutMs(15000)
        val extractors = DefaultExtractorsFactory()
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS)
        val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, http), extractors)
        val play = (bufferSec() * 1000).coerceIn(1000, 20000)
        // démarrage rapide : on part dès ~1,2 s de réserve, puis la réserve continue de se remplir.
        // Après une coupure, on attend la réserve complète (réglage « Tampon du direct ») pour rester stable.
        val start = minOf(play, 1200)
        val after = play + 2000
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(maxOf(15000, after), 50000, start, after)
            .build()
        val renderers = DefaultRenderersFactory(ctx).setEnableDecoderFallback(true)
        val p = ExoPlayer.Builder(ctx, renderers)
            .setMediaSourceFactory(sources).setLoadControl(load).setBandwidthMeter(bandwidth)
            .build()
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> {
                        bufferingSince = 0L
                        if (startMs == null) startMs = System.currentTimeMillis() - t0
                        retries = 0; onStatus("playing", null)
                    }
                    Player.STATE_BUFFERING -> {
                        if (startMs != null) { stalls.addLast(System.currentTimeMillis()); bufferingSince = System.currentTimeMillis() }
                        onStatus("buffering", null)
                    }
                    Player.STATE_ENDED -> if (live && active) fail("le flux s'est arrêté") else onEnded()
                    else -> {}
                }
            }
            override fun onPlayerError(error: PlaybackException) { fail(error.errorCodeName) }
        })
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                dropped += droppedFrames
            }
        })
        return p
    }

    /** Limite la qualité (ex. 720) ; 0 = automatique. Marche quand le flux offre plusieurs qualités. */
    fun applyQuality(maxHeight: Int) {
        val b = exo.trackSelectionParameters.buildUpon()
        if (maxHeight > 0) b.setMaxVideoSize(Int.MAX_VALUE, maxHeight) else b.clearVideoSizeConstraints()
        exo.trackSelectionParameters = b.build()
    }

    /** Qualités offertes par le flux en cours (hauteurs en pixels, de la meilleure à la pire). */
    fun videoHeights(): List<Int> {
        val out = ArrayList<Int>()
        for (g in exo.currentTracks.groups) {
            if (g.type != androidx.media3.common.C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until g.length) { val h = g.getTrackFormat(i).height; if (h > 0) out.add(h) }
        }
        return out.distinct().sortedDescending()
    }

    fun play(url: String, alt: String? = null, live: Boolean = true, startPosMs: Long = 0) {
        token++
        this.url = url; this.alt = alt; this.live = live
        retries = 0; dropped = 0; startMs = null; t0 = System.currentTimeMillis(); lastError = ""
        stalls.clear(); reconnects.clear(); bufferingSince = 0L
        active = true
        start(url, startPosMs)
    }

    private fun start(u: String, startPosMs: Long = 0) {
        onStatus("loading", null)
        val b = MediaItem.Builder().setUri(u)
        val path = u.substringBefore('?').lowercase()
        if (path.endsWith(".m3u8") || path.contains("/hls/")) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        exo.setMediaItem(b.build())
        exo.prepare()
        if (startPosMs > 0) exo.seekTo(startPosMs)
        exo.playWhenReady = true
    }

    private fun fail(why: String) {
        if (!active) return
        lastError = why
        reconnects.addLast(System.currentTimeMillis())
        val tk = token
        val pos = if (live) 0L else exo.currentPosition
        when {
            retries < 2 -> {
                retries++
                onStatus("retry", "$retries")
                main.postDelayed({ if (tk == token && active) start(url, pos) }, 1500L * retries)
            }
            alt != null && url != alt -> {
                url = alt!!; retries = 0
                main.post { if (tk == token && active) start(url, pos) }
            }
            else -> { onStatus("error", why) }
        }
    }

    fun stop() {
        token++; active = false
        exo.stop(); exo.clearMediaItems()
    }

    fun release() { stop(); exo.release() }

    fun stats(): StreamStats {
        val now = System.currentTimeMillis()
        while (stalls.isNotEmpty() && now - stalls.first() > 120_000) stalls.removeFirst()
        while (reconnects.isNotEmpty() && now - reconnects.first() > 300_000) reconnects.removeFirst()
        val total = exo.videoDecoderCounters?.renderedOutputBufferCount ?: 0
        return StreamStats(
            active, exo.isPlaying, bandwidth.bitrateEstimate / 1000, exo.totalBufferedDuration / 1000f,
            dropped, total + dropped, stalls.size, reconnects.size, startMs,
            exo.videoSize.width, exo.videoSize.height, lastError,
        )
    }
}
