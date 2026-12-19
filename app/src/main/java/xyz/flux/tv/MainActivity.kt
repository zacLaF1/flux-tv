package xyz.flux.tv

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Écran affiché dans la zone de contenu, à droite du menu. */
abstract class Screen(val act: MainActivity) : FrameLayout(act) {
    open fun onShow() {}
    open fun refresh() {}
    open fun focusFirst() { requestFocus() }
    open fun onKey(e: KeyEvent): Boolean = false
}

class MainActivity : Activity() {
    val app get() = application as FluxApp
    val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val main = Handler(Looper.getMainLooper())

    lateinit var root: FrameLayout
    private lateinit var home: FrameLayout
    /** Barre d'onglets du haut (remplace l'ancien menu de gauche). */
    private lateinit var topBar: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var clock: TextView
    private lateinit var railHealth: TextView
    private val railItems = LinkedHashMap<String, TextView>()
    lateinit var player: FluxPlayer
    val updater = Updater(this)
    lateinit var live: LiveView
    lateinit var vod: VodView
    var multi: MultiView? = null
    private lateinit var toastBox: LinearLayout
    private lateinit var banner: TextView
    private lateinit var loading: LinearLayout
    private lateinit var loadingTxt: TextView

    var mode = "home"
    var current: String = ""
    private val screens = HashMap<String, Screen>()
    private val sheets = ArrayList<Pair<View, View?>>()
    private var healthSheet: HealthSheet? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        player = FluxPlayer(this) { app.store.bufferSec }
        buildUi()
        applyImage()
        app.health.streamSource = { if (mode == "live") player else null }
        app.health.currentName = { live.cur?.name ?: "cette chaîne" }
        app.health.currentUrl = { live.cur?.url ?: "" }
        app.health.ownStreams = {
            (when (mode) { "live", "vod" -> 1; "multi" -> multi?.count() ?: 0; else -> 0 }) + app.recorder.active.size
        }
        app.health.onToast = { toast(it) }
        app.health.onChange = { onHealth() }
        app.recorder.onToast = { toast(it, 6000) }
        app.recorder.maxConn = { maxConnections() }
        app.recorder.beforeStart = {
            if (maxConnections() == 1 && mode == "live") { player.stop(); toast("Enregistrement programmé qui commence : la télé s’arrête (1 seule connexion permise).", 7000) }
        }
        app.recorder.onChange = { (screens["recs"] as? RecordingsScreen)?.takeIf { current == "recs" }?.refresh(); live.refreshRec() }
        updater.onChange = { styleUpdateButton() }
        root.postDelayed({ updater.check(true) }, 8000)
        main.postDelayed(object : Runnable { override fun run() { updater.check(true); main.postDelayed(this, 6 * 3600_000L) } }, 6 * 3600_000L)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)

        // seulement pour le test automatique : refusé dès qu'un vrai abonnement existe (une autre appli ne peut pas effacer le tien)
        intent?.getStringExtra("test_xtream")?.takeIf { app.store.profiles.all { it.id == "test" } }?.split('|')?.takeIf { it.size == 3 }?.let { (s, u, pw) ->
            app.store.profiles.clear(); app.store.profiles.add(Profile("test", "xtream", "Test", server = s, username = u, password = pw)); app.store.saveProfiles()
            app.store.activeProfile = "test"
        }
        val p = app.store.profiles.firstOrNull { it.id == app.store.activeProfile } ?: app.store.profiles.firstOrNull()
        if (p == null) { show("settings"); addProfileSheet() } else loadProfile(p)
        root.postDelayed({ showLastCrash() }, 2500)
    }

    /** Si Flux a planté la dernière fois : montre l'erreur (à prendre en photo) puis l'archive. */
    private fun showLastCrash() {
        val f = app.crashFile
        if (!f.exists()) return
        val txt = try { f.readText() } catch (e: Exception) { return }
        f.renameTo(java.io.File(filesDir, "plantage-precedent.txt"))
        val c = card()
        c.addView(text("Flux a planté la dernière fois", 19f, C.TX, true))
        c.addView(text("Prends cette fenêtre en photo et envoie-la : ça dit exactement où est le problème.", 13f, C.MUT, false, 2).apply { setPadding(0, 6.dp, 0, 10.dp) })
        val lines = txt.lines().filter { it.isNotBlank() }
        val shown = (lines.take(4) + lines.drop(4).filter { "xyz.flux" in it || "Exception" in it || "Error" in it || "Caused by" in it }.take(14)).joinToString("\n")
        c.addView(ScrollView(this).apply {
            addView(text(shown, 11f, Color.rgb(207, 224, 245), false, 40).apply { typeface = android.graphics.Typeface.MONOSPACE; setPadding(12.dp, 10.dp, 12.dp, 10.dp) })
            background = rounded(Color.argb(60, 0, 0, 0), 12f.dp)
        }, lp(MATCH, 300.dp))
        val ok = button("OK", true) { closeSheet() }
        c.addView(ok, lp(WRAP, WRAP).apply { topMargin = 12.dp })
        openSheet(c, 900.dp)
        ok.post { ok.requestFocus() }
    }

    override fun onDestroy() { scope.cancel(); player.release(); multi?.release(); super.onDestroy() }
    override fun onStop() {
        super.onStop()
        when (mode) {
            "live" -> player.stop()
            "vod" -> { vod.saveProgress(); player.exo.playWhenReady = false }   // le film ne joue plus en arrière-plan
            "multi" -> multi?.pauseAll()
        }
    }
    override fun onStart() {
        super.onStart()
        updater.resume()   // retour de l'écran de permission : l'installation continue
        when (mode) {
            "live" -> live.cur?.let { live.play(it, quiet = true, catchup = live.catchup) }
            "multi" -> multi?.resumeAll()
        }
    }

    /* ---------------- interface ---------------- */
    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(C.BG) }
        home = FrameLayout(this)
        content = FrameLayout(this)
        home.addView(content, flp(MATCH, MATCH).apply { topMargin = 56.dp })
        root.addView(home, flp(MATCH, MATCH))

        topBar = hbox().apply {
            setPadding(20.dp, 0, 20.dp, 0); elevation = 15f
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.argb(235, 8, 16, 31), Color.argb(150, 8, 16, 31)))
        }
        val brand = hbox().apply {
            val dot = View(this@MainActivity).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C.ACC) } }
            addView(dot, lp(10.dp, 10.dp)); addView(text("Flux", 18f, C.TX, true).apply { setPadding(6.dp, 0, 0, 0) })
        }
        topBar.addView(brand, lp(WRAP, WRAP).apply { rightMargin = 12.dp })
        for ((k, label) in listOf("home" to "Accueil", "live" to "Télé", "movies" to "Films", "series" to "Séries",
            "favs" to "Favoris", "recs" to "Enregistrements", "multi" to "Multi-écran")) {
            val b = pill(label, 12.5f) { railClick(k) }.apply { setPadding(10.dp, 6.dp, 10.dp, 6.dp) }
            railItems[k] = b
            topBar.addView(b, lp(WRAP, WRAP).apply { rightMargin = 2.dp })
        }
        topBar.addView(View(this), lp(0, 1, 1f))
        railHealth = pill("●  …", 12f) { railClick("health") }.apply { background = pillBg(16f.dp, Color.argb(20, 255, 255, 255)); setPadding(10.dp, 6.dp, 10.dp, 6.dp) }
        railItems["health"] = railHealth
        topBar.addView(railHealth, lp(WRAP, WRAP).apply { rightMargin = 6.dp })
        val upd = pill("⟳  Mise à jour", 12f) { railClick("update") }.apply { setPadding(10.dp, 6.dp, 12.dp, 6.dp) }
        railItems["update"] = upd
        topBar.addView(upd, lp(WRAP, WRAP).apply { rightMargin = 10.dp })
        clock = text("", 15f, C.TX, true)
        topBar.addView(clock, lp(WRAP, WRAP).apply { rightMargin = 10.dp })
        val gear = pill("⚙", 15f) { railClick("settings") }.apply { setPadding(10.dp, 4.dp, 10.dp, 4.dp); background = pillBg(18f.dp, Color.argb(26, 255, 255, 255)) }
        railItems["settings"] = gear
        topBar.addView(gear, lp(WRAP, WRAP))
        styleUpdateButton()
        main.post(object : Runnable { override fun run() { clock.text = Fmt.time(System.currentTimeMillis()); main.postDelayed(this, 20000) } })

        live = LiveView(this).apply { visibility = View.GONE }
        root.addView(live, flp(MATCH, MATCH))
        vod = VodView(this).apply { visibility = View.GONE }
        root.addView(vod, flp(MATCH, MATCH))
        // la barre du haut passe par-dessus l'écran Télé (guide), sous les fenêtres et messages
        root.addView(topBar, flp(MATCH, 56.dp, Gravity.TOP))

        banner = text("", 14f, C.TX, false, 2).apply {
            setPadding(18.dp, 10.dp, 18.dp, 10.dp); visibility = View.GONE; elevation = 20f
        }
        root.addView(banner, flp(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = 64.dp; leftMargin = 60.dp; rightMargin = 60.dp })
        toastBox = vbox().apply { gravity = Gravity.CENTER_HORIZONTAL; elevation = 30f }
        root.addView(toastBox, flp(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 28.dp })
        loading = vbox().apply {
            gravity = Gravity.CENTER; setBackgroundColor(Color.argb(230, 8, 16, 31)); visibility = View.GONE; elevation = 40f
            isClickable = true
            addView(ProgressBar(this@MainActivity), lp(48.dp, 48.dp))
            loadingTxt = text("Chargement…", 16f, C.TX, false, 4).apply { setPadding(0, 16.dp, 0, 0); gravity = Gravity.CENTER }
            addView(loadingTxt)
        }
        root.addView(loading, flp(MATCH, MATCH))
        setContentView(root)
    }

    private fun railClick(k: String) {
        when (k) {
            "live" -> if (mode == "live") { live.showOverlay() } else openLive(origin = current.ifEmpty { "home" }, guide = true)
            "multi" -> openMulti()
            "health" -> openHealth()
            "update" -> if (updater.available != null) updater.ask() else { toast("Vérification…", 1500); updater.check(false) }
            else -> { show(k); screens[k]?.focusFirst() }
        }
    }

    /** Le bouton Mise à jour devient orange quand une nouvelle version est prête. */
    private fun styleUpdateButton() {
        val b = railItems["update"] ?: return
        if (updater.available != null) {
            b.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), rounded(C.ACC, 20f.dp, 2.dp, Color.WHITE))
                addState(intArrayOf(), rounded(C.ORANGE, 20f.dp))
            }
            b.setTextColor(C.DARK)
        } else {
            b.background = pillBg(20f.dp, Color.argb(26, 255, 255, 255)); b.setTextColor(pillText())
        }
    }

    /** Barre du haut : visible dans les menus et sur l'écran Télé (guide), cachée en plein écran. */
    fun updateTopBar() {
        topBar.visibility = if (mode == "home" || (mode == "live" && live.guideOpen())) View.VISIBLE else View.GONE
        val sel = if (mode == "live") "live" else current
        railItems.forEach { (key, v) -> v.isSelected = key == sel }
    }

    /** restore : élément où remettre la manette (là d'où on était parti), s'il existe encore. */
    fun show(k: String, restore: View? = null) {
        if (mode != "home") goHome()
        current = k
        val s = screens.getOrPut(k) {
            when (k) {
                "home" -> HomeScreen(this)
                "health" -> HealthScreen(this)
                "guide" -> GuideScreen(this)
                "movies" -> LibraryScreen(this, false)
                "series" -> LibraryScreen(this, true)
                "favs" -> FavoritesScreen(this)
                "recs" -> RecordingsScreen(this)
                else -> SettingsScreen(this)
            }
        }
        if (s.parent == null) content.addView(s, flp(MATCH, MATCH))
        for (i in 0 until content.childCount) content.getChildAt(i).visibility = if (content.getChildAt(i) == s) View.VISIBLE else View.GONE
        updateTopBar()
        restore?.takeIf { it.isAttachedToWindow && it.isShown }?.requestFocus()
        s.onShow()
        if (restore != null && !s.hasFocus()) s.focusFirst()
    }

    fun refreshScreens() { screens.values.forEach { it.refresh() } }
    fun focusContent() { screens[current]?.focusFirst() }
    /** Met la manette sur l'onglet de l'écran en cours (barre du haut). */
    fun focusRail() { (railItems[if (mode == "live") "live" else current] ?: railItems["home"])?.requestFocus() }

    /* ---------------- modes ---------------- */
    /** Écran où Retour ramène quand on quitte le direct. */
    private var liveOrigin = "home"

    /** guide = true : ouvre l'écran Télé (guide par-dessus la chaîne) au lieu du plein écran. */
    fun openLive(ch: Channel? = null, catchup: Programme? = null, origin: String? = null, guide: Boolean = false) {
        if (app.data.live.isEmpty()) { toast("Ajoute d’abord une liste dans Réglages"); show("settings"); return }
        if (mode == "home") focusBeforeAway = currentFocus
        if (mode == "home" || origin != null) liveOrigin = origin ?: current.ifEmpty { "home" }
        multi?.let { it.release(); root.removeView(it); multi = null }
        vod.close(false)
        mode = "live"
        home.visibility = View.GONE; live.visibility = View.VISIBLE
        live.enter(ch, catchup, guide)
        updateTopBar()
    }

    fun goHome() {
        if (mode == "live") { player.stop(); live.visibility = View.GONE }
        if (mode == "vod") vod.close(false)
        multi?.let { it.release(); root.removeView(it); multi = null }
        mode = "home"
        home.visibility = View.VISIBLE
        if (current.isEmpty()) show("home")
        updateTopBar()
        focusRail()
    }

    /** Quitte le direct et revient à l'écran d'où on l'avait ouvert (Accueil, Guide, Favoris…). */
    /* ---------- image ---------- */
    private val aspectNames = listOf("Ajuster  (toute l’image, bandes noires si besoin)", "Remplir l’écran  (image étirée)", "Zoom  (écran plein, les bords sont coupés)")
    fun resizeMode() = when (app.store.aspect) {
        1 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
        2 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        else -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
    }
    fun applyImage() {
        live.playerView.resizeMode = resizeMode(); vod.setResize(resizeMode()); multi?.setResize(resizeMode())
        player.applyQuality(if (app.store.economy) 480 else app.store.maxHeight)
    }
    fun pickAspect(after: () -> Unit = {}) = pick("Format de l’image", aspectNames, app.store.aspect) { app.store.aspect = it; applyImage(); toast("Format : " + aspectNames[it].substringBefore("  ")); after() }

    fun pickQuality() {
        val hs = player.videoHeights()
        val cur = app.store.maxHeight
        if (hs.size <= 1) {
            val q = hs.firstOrNull()?.let { "${it}p" } ?: "inconnue"
            val opts = arrayListOf("Automatique", "1080p max", "720p max", "480p max")
            val vals = listOf(0, 1080, 720, 480)
            toast("Ce flux est offert en une seule qualité ($q). Pour une autre qualité, cherche la même chaîne en version HD / FHD / SD dans ta liste.", 7000)
            pick("Qualité préférée (pour les flux qui en offrent plusieurs)", opts, vals.indexOf(cur).coerceAtLeast(0)) { app.store.maxHeight = vals[it]; applyImage() }
            return
        }
        val opts = arrayListOf("Automatique  (selon ta connexion)") + hs.map { h -> "${h}p" + when { h >= 2000 -> "  (4K)"; h >= 1000 -> "  (Full HD)"; h >= 700 -> "  (HD)"; else -> "  (SD)" } }
        val sel = if (cur == 0) 0 else hs.indexOfFirst { it <= cur }.let { if (it < 0) 0 else it + 1 }
        pick("Qualité de la vidéo", opts, sel) { i ->
            app.store.maxHeight = if (i == 0) 0 else hs[i - 1]; applyImage()
            toast(if (i == 0) "Qualité automatique" else "Qualité : ${hs[i - 1]}p")
        }
    }

    /** Élément où était la manette avant d'ouvrir une chaîne ou un film : on y revient en sortant. */
    private var focusBeforeAway: View? = null
    fun leaveLive() {
        player.stop(); live.visibility = View.GONE
        mode = "home"; home.visibility = View.VISIBLE
        val v = focusBeforeAway; focusBeforeAway = null
        if (v != null && v.isAttachedToWindow) show(liveOrigin, v) else { show(liveOrigin); screens[liveOrigin]?.focusFirst() }
    }

    fun playVod(v: Vod, resume: Boolean) {
        if (mode == "home") focusBeforeAway = sheets.lastOrNull()?.second ?: currentFocus
        if (mode == "live") { player.stop(); live.visibility = View.GONE }
        closeAllSheets()
        mode = "vod"
        home.visibility = View.GONE
        updateTopBar()
        vod.open(v, resume)
    }

    fun vodClosed() {
        mode = "home"; home.visibility = View.VISIBLE; updateTopBar()
        val v = focusBeforeAway; focusBeforeAway = null
        val back = v != null && v.isAttachedToWindow && v.isShown && v.requestFocus()
        screens[current]?.refresh()     // barres « rendu à » à jour, sans déplacer la manette
        if (!back) screens[current]?.focusFirst()
    }

    /** Connexions permises par l'abonnement (0 = inconnu, ex. : liste M3U). */
    fun maxConnections(): Int = (app.data.account ?: app.health.lastAccount)?.maxConn ?: 0

    fun openMulti() {
        closeAllSheets()
        if (app.data.live.isEmpty()) { toast("Ajoute d’abord une liste dans Réglages"); return }
        val mx = maxConnections()
        if (mx == 1) {
            confirm("Ton abonnement permet 1 seule chaîne à la fois (connexions 1/1).\n\nLe multi-écran demande une connexion par fenêtre : seule la première fenêtre pourra jouer. Pour en voir plusieurs, il faut un forfait à 2 connexions ou plus chez ton fournisseur.",
                "Ouvrir quand même") { startMulti() }
            return
        }
        if (mx in 2..3) toast("Ton abonnement permet $mx chaînes à la fois : $mx fenêtres sur 4 pourront jouer.", 6000)
        startMulti()
    }

    private fun startMulti() {
        player.stop(); live.visibility = View.GONE
        mode = "multi"
        home.visibility = View.GONE
        updateTopBar()
        val m = MultiView(this); multi = m
        root.addView(m, 1, flp(MATCH, MATCH))
        m.start(live.cur)
    }

    /* ---------------- chargement ---------------- */
    private fun log(msg: String) = android.util.Log.i("FluxVitesse", msg)   // lu par le test automatique

    /**
     * Charge une liste. Les chaînes d'abord : la télé s'ouvre dès qu'elles sont prêtes.
     * Les films et les séries suivent en arrière-plan, puis le guide horaire
     * (celui déjà enregistré s'affiche tout de suite ; un plus récent est téléchargé au besoin).
     */
    fun loadProfile(p: Profile, force: Boolean = false, only: String? = null, openTv: Boolean = true) {
        val switching = app.profile?.id != p.id
        app.profile = p; app.store.activeProfile = p.id
        if (switching) { app.data = Playlist.EMPTY; app.epg = Epg() }
        val t0 = SystemClock.elapsedRealtime()

        // seulement les films ou seulement les séries
        if (only == "vod" || only == "series") {
            showLoading(if (only == "vod") "Mise à jour des films…" else "Mise à jour des séries…")
            scope.launch {
                val part = try { withContext(Dispatchers.IO) { app.repo.loadSection(p, only ?: "vod", true) } }
                    catch (e: Throwable) { hideLoading(); toast("Impossible de mettre à jour : ${e.message ?: e.javaClass.simpleName}", 6000); return@launch }
                hideLoading()
                if (app.profile?.id != p.id) return@launch
                if (p.type == "xtream") mergeVod(if (only == "vod") part.movies else app.data.movies, if (only == "series") part.series else app.data.series)
                else { app.data = part; app.prepareVariants() }
                toast("Mise à jour terminée : ${app.data.movies.size} films, ${app.data.series.size} séries")
                refreshScreens()
            }
            return
        }

        showLoading(when {
            only == "live" -> "Mise à jour des chaînes…"
            force -> "Mise à jour de tout le contenu…"
            else -> "Chargement de « ${p.name} »…"
        })
        // liste déjà enregistrée mais mise à jour due : on ouvre tout de suite avec elle, la mise à jour se fait derrière
        val liveLater = !force && only == null && app.repo.hasCache(p, "live") && app.repo.isDue(p, "live")
        scope.launch {
            val livePart = try { withContext(Dispatchers.IO) { app.repo.loadSection(p, "live", force || only == "live", stale = liveLater) } }
                catch (e: Throwable) { hideLoading(); toast("Impossible de charger la liste : ${e.message ?: e.javaClass.simpleName}", 6000); show("settings"); return@launch }
            if (app.profile?.id != p.id) return@launch
            val m3u = p.type != "xtream"
            app.data = if (m3u) livePart else Playlist(livePart.live, app.data.movies, app.data.series, livePart.epgUrl, livePart.account, livePart.loaded)
            app.prepareVariants()
            app.recorder.restore(app.data.live)
            hideLoading()
            log("chaînes prêtes en ${SystemClock.elapsedRealtime() - t0} ms (${app.data.live.size} chaînes)")
            app.health.start(); app.health.checkNow()
            refreshScreens()
            val last = app.store.recentFor(p.id).firstOrNull()?.let { id -> app.data.live.firstOrNull { it.id == id } }
            if (openTv && (current.isEmpty() || current == "settings")) openLive(last, origin = "home") else if (mode == "home") screens[current]?.onShow()

            // films et séries en arrière-plan, pendant qu'on regarde déjà la télé
            if (!m3u && only == null) {
                app.loadingVod = true; refreshScreens()
                val vodLater = !force && app.repo.hasCache(p, "vod") && app.repo.isDue(p, "vod")
                val serLater = !force && app.repo.hasCache(p, "series") && app.repo.isDue(p, "series")
                val vodPart = try { withContext(Dispatchers.IO) { app.repo.loadSection(p, "vod", force, stale = vodLater) } } catch (e: Throwable) { null }
                val serPart = try { withContext(Dispatchers.IO) { app.repo.loadSection(p, "series", force, stale = serLater) } } catch (e: Throwable) { null }
                app.loadingVod = false
                if (app.profile?.id == p.id) mergeVod(vodPart?.movies ?: app.data.movies, serPart?.series ?: app.data.series)
                refreshScreens()
                log("films et séries prêts en ${SystemClock.elapsedRealtime() - t0} ms (${app.data.movies.size} films, ${app.data.series.size} séries)")
                if (force) toast("Mise à jour terminée : ${app.data.live.size} chaînes, ${app.data.movies.size} films, ${app.data.series.size} séries")
                loadGuide(p, force)
                // mises à jour dues : en arrière-plan, sans rien bloquer
                if (liveLater || vodLater || serLater) refreshInBackground(p, liveLater, vodLater, serLater)
            } else {
                if (force || only != null) toast("Mise à jour terminée : ${app.data.live.size} chaînes, ${app.data.movies.size} films, ${app.data.series.size} séries")
                loadGuide(p, force || only == "live")
                if (liveLater) refreshInBackground(p, true, false, false)
            }
        }
    }

    /** Met à jour la liste derrière pendant qu'on regarde ; remplace l'ancienne seulement si ça a marché. */
    private fun refreshInBackground(p: Profile, doLive: Boolean, doVod: Boolean, doSeries: Boolean) {
        scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            if (doLive) {
                val part = try { withContext(Dispatchers.IO) { app.repo.loadSection(p, "live", true) } } catch (e: Throwable) { null }
                if (part != null && app.profile?.id == p.id && part.live.isNotEmpty()) {
                    val d = app.data
                    app.data = if (p.type == "xtream") Playlist(part.live, d.movies, d.series, part.epgUrl, part.account ?: d.account, part.loaded) else part
                    app.prepareVariants()
                    refreshScreens(); live.refreshInfo()
                }
            }
            if (doVod || doSeries) {
                val v = if (doVod) try { withContext(Dispatchers.IO) { app.repo.loadSection(p, "vod", true) } } catch (e: Throwable) { null } else null
                val s = if (doSeries) try { withContext(Dispatchers.IO) { app.repo.loadSection(p, "series", true) } } catch (e: Throwable) { null } else null
                if (app.profile?.id == p.id) {
                    mergeVod(v?.movies?.takeIf { it.isNotEmpty() } ?: app.data.movies, s?.series?.takeIf { it.isNotEmpty() } ?: app.data.series)
                    refreshScreens()
                }
            }
            log("mise à jour en arrière-plan terminée en ${SystemClock.elapsedRealtime() - t0} ms")
        }
    }

    private fun mergeVod(movies: List<Movie>, series: List<Series>) {
        val d = app.data
        app.data = Playlist(d.live, movies, series, d.epgUrl, d.account, d.loaded)
    }

    private fun loadGuide(p: Profile, force: Boolean) {
        val url = app.data.epgUrl
        if (url.isEmpty()) return
        scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val cached = if (force) null else withContext(Dispatchers.IO) { app.repo.cachedEpg(p) }
            if (cached != null && app.profile?.id == p.id) {
                app.epg = cached; refreshScreens(); live.refreshInfo()
                log("guide (enregistré) prêt en ${SystemClock.elapsedRealtime() - t0} ms")
            }
            if (cached != null && !withContext(Dispatchers.IO) { app.repo.epgStale(p) }) return@launch
            if (cached == null) toast("Chargement du guide horaire…")
            try {
                // seulement les horaires des chaînes gardées (Réglages → Catégories à garder)
                val want = if (app.store.keepCats(p.id, "live").isNotEmpty()) Epg.Want.of(app.data.live) else null
                val e = withContext(Dispatchers.IO) { app.repo.loadEpg(p, url, true, want) }
                if (app.profile?.id == p.id) { app.epg = e; refreshScreens(); live.refreshInfo() }
                log("guide téléchargé en ${SystemClock.elapsedRealtime() - t0} ms")
            } catch (e: Throwable) { if (cached == null) toast("Guide horaire indisponible : ${e.message ?: e.javaClass.simpleName}") }
        }
    }

    private var loadingCancellable = false
    /** cancellable : Retour ferme l'attente (ex. : fiche d'une série qui tarde avec un mauvais Wi-Fi). */
    private var focusBeforeLoading: View? = null
    fun showLoading(t: String, cancellable: Boolean = false) {
        if (loading.visibility != View.VISIBLE) focusBeforeLoading = currentFocus
        loadingCancellable = cancellable
        loadingTxt.text = if (cancellable) "$t\n\nRetour pour annuler" else t
        loading.visibility = View.VISIBLE; loading.requestFocus()
    }
    fun hideLoading() {
        val had = loading.hasFocus()
        loading.visibility = View.GONE
        // on remet la manette où elle était, au lieu de la laisser sauter ailleurs
        if (had && sheets.isEmpty() && mode == "home") {
            val prev = focusBeforeLoading
            if (prev != null && prev.isAttachedToWindow && prev.isShown) prev.requestFocus()
            else (screens[current] as? SettingsScreen)?.restorePlace() ?: focusContent()
        }
        focusBeforeLoading = null
    }
    fun loadingVisible() = loading.visibility == View.VISIBLE

    /* ---------------- alertes ---------------- */
    private var bannerKey = ""
    private val hideBanner = Runnable { banner.visibility = View.GONE }
    private fun onHealth() {
        val h = app.health
        val w = h.worst()
        val r = h.last
        val color = when { w >= Health.BAD -> C.RED; w == Health.WARN -> C.WARN; r != null -> C.OK; else -> C.MUT }
        val ms = r?.serverMs?.let { "$it ms" } ?: if (r?.internet == false) "hors ligne" else if (r?.serverOk == false) "serveur muet" else "…"
        railHealth.text = android.text.SpannableString("●  $ms").apply {
            setSpan(android.text.style.ForegroundColorSpan(color), 0, 1, 0)
        }
        val top = h.alerts.values.maxByOrNull { it.level }
        if (top == null) { banner.visibility = View.GONE; bannerKey = "" }
        else if (top.key + top.level != bannerKey) {
            bannerKey = top.key + top.level
            banner.text = "${top.title} — ${top.msg}"
            banner.background = rounded(if (top.level >= Health.BAD) Color.argb(240, 70, 16, 24) else Color.argb(240, 60, 45, 10), 10f.dp, 1.dp, if (top.level >= Health.BAD) C.RED else C.WARN)
            banner.visibility = View.VISIBLE
            main.removeCallbacks(hideBanner); main.postDelayed(hideBanner, 10000)
        }
        live.refreshHealth()
        healthSheet?.takeIf { it.parent != null }?.refresh()
        (screens["health"] as? HealthScreen)?.takeIf { current == "health" && mode == "home" }?.refresh()
    }

    /** État de la connexion : un écran dans les menus, une fenêtre par-dessus la télé. */
    fun openHealth() {
        if (mode == "home") { show("health"); screens["health"]?.focusFirst(); return }
        val s = HealthSheet(this); healthSheet = s; openSheet(s, 880.dp)
    }

    /* ---------------- messages et fenêtres ---------------- */
    fun toast(msg0: String, ms: Long = 3500) {
        val msg = Secret.mask(msg0)     // un message d'erreur peut contenir un lien avec tes identifiants
        val t = text(msg, 15f, C.TX, false, 3).apply {
            background = rounded(Color.argb(240, 22, 36, 61), 22f.dp, 1.dp, Color.argb(40, 255, 255, 255)); setPadding(20.dp, 11.dp, 20.dp, 11.dp)
        }
        toastBox.addView(t, lp(WRAP, WRAP).apply { topMargin = 6.dp })
        while (toastBox.childCount > 3) toastBox.removeViewAt(0)
        main.postDelayed({ toastBox.removeView(t) }, ms)
    }

    /** Ouvre une fenêtre par-dessus tout ; Retour la ferme. */
    fun openSheet(v: View, width: Int = MATCH, gravity: Int = Gravity.CENTER) {
        val prev = currentFocus
        val wrap = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(150, 4, 8, 16)); isClickable = true; elevation = 25f
            addView(v, flp(width, if (width == MATCH) MATCH else WRAP, gravity).apply { if (gravity != Gravity.CENTER) setMargins(16.dp, 16.dp, 16.dp, 16.dp) })
        }
        root.addView(wrap, flp(MATCH, MATCH))
        sheets.add(Pair(wrap, prev))
        trapFocus()
        wrap.post { v.requestFocus() }
    }

    /** Quand une fenêtre est ouverte, la manette ne peut plus aller sur ce qu'il y a en arrière. */
    private fun trapFocus() {
        val top = sheets.lastOrNull()?.first
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i) as? ViewGroup ?: continue
            c.descendantFocusability = if (top == null || c == top) ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
            if (top != null && c != top && c.isFocusable) { c.isFocusable = false; c.tag = "was-focusable" }
            if (top == null && c.tag == "was-focusable") { c.isFocusable = true; c.tag = null }
        }
    }

    fun closeSheet() {
        val (w, prev) = sheets.removeLastOrNull() ?: return
        root.removeView(w)
        trapFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(root.windowToken, 0)
        prev?.takeIf { it.isAttachedToWindow && it.isShown }?.requestFocus()
    }
    fun closeAllSheets() { while (sheets.isNotEmpty()) closeSheet() }

    fun card(): LinearLayout = vbox().apply { background = rounded(Color.argb(245, 20, 32, 54), 24f.dp, 1.dp, Color.argb(30, 255, 255, 255)); setPadding(22.dp, 18.dp, 22.dp, 18.dp) }

    /** Liste de choix (catégories, chaînes, actions). */
    fun pick(title: String, options: List<String>, selected: Int = -1, gravity: Int = Gravity.CENTER, onPick: (Int) -> Unit) {
        val c = card()
        c.addView(text(title, 19f, C.TX, true).apply { setPadding(4.dp, 0, 0, 12.dp) })
        val rv = RecyclerView(this).apply { layoutManager = TvList(this@MainActivity) }
        rv.adapter = SimpleAdapter(options, { text("", 16f).apply {
            setPadding(16.dp, 11.dp, 16.dp, 11.dp); background = focusBg(); isFocusable = true; layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
        } }, { v, s, i ->
            (v as TextView).text = (if (i == selected) "✓  " else "") + s
            v.setOnClickListener { closeSheet(); onPick(i) }
        })
        c.addView(rv, lp(MATCH, WRAP))
        openSheet(c, if (gravity == Gravity.CENTER) 560.dp else 400.dp, gravity)
        rv.post { rv.scrollToPosition(selected.coerceAtLeast(0)); rv.post { (rv.findViewHolderForAdapterPosition(selected.coerceAtLeast(0))?.itemView ?: rv.getChildAt(0))?.requestFocus() } }
    }

    fun confirm(msg: String, yes: String = "Oui", onYes: () -> Unit) {
        val c = card()
        c.addView(text(msg, 17f, C.TX, false, 4).apply { setPadding(0, 0, 0, 18.dp) })
        val row = hbox()
        row.addView(button(yes, true) { closeSheet(); onYes() })
        val no = button("Annuler") { closeSheet() }
        row.addView(no, lp(WRAP, WRAP).apply { leftMargin = 12.dp })
        c.addView(row)
        openSheet(c, 520.dp)
        no.post { no.requestFocus() }
    }

    fun editField(hint: String, value: String = "", password: Boolean = false) = EditText(this).apply {
        setText(value); this.hint = hint; textSize = 16f; setTextColor(C.TX); setHintTextColor(C.MUT); isSingleLine = true
        background = focusBg(Color.argb(24, 255, 255, 255), 16f.dp); setPadding(16.dp, 11.dp, 16.dp, 11.dp)
        inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_NEXT
    }

    fun input(title: String, value: String = "", hint: String = "", onDone: (String) -> Unit) {
        val c = card()
        c.addView(text(title, 18f, C.TX, true).apply { setPadding(0, 0, 0, 12.dp) })
        val e = editField(hint, value).apply { imeOptions = EditorInfo.IME_ACTION_DONE }
        c.addView(e, lp(MATCH, WRAP))
        var done = false   // la touche Entrée peut arriver deux fois : on n'envoie qu'une fois
        val ok = button("OK", true) { if (!done) { done = true; val v = e.text.toString(); closeSheet(); onDone(v) } }
        e.setOnEditorActionListener { _, _, _ -> ok.performClick(); true }
        c.addView(ok, lp(WRAP, WRAP).apply { topMargin = 14.dp })
        openSheet(c, 620.dp)
        e.post { e.requestFocus(); (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(e, InputMethodManager.SHOW_IMPLICIT) }
    }

    fun addProfileSheet() {
        val c = card()
        var type = "xtream"
        c.addView(text("Ajouter un abonnement", 21f, C.TX, true))
        c.addView(text("Ton fournisseur t’a donné soit un serveur + utilisateur + mot de passe (Xtream Codes), soit un lien M3U.", 13f, C.MUT, lines = 3).apply { setPadding(0, 6.dp, 0, 12.dp) })
        val tabs = hbox()
        val name = editField("Nom (ex. : Mon abonnement)")
        val server = editField("Serveur (ex. : http://exemple.com:8080)")
        val user = editField("Nom d’utilisateur")
        val pass = editField("Mot de passe", password = true)
        val url = editField("Lien M3U (http://…)").apply { visibility = View.GONE }
        val epg = editField("Guide horaire XMLTV (facultatif)")
        lateinit var bX: TextView; lateinit var bM: TextView
        fun setType(t: String) {
            type = t
            listOf(server, user, pass).forEach { it.visibility = if (t == "xtream") View.VISIBLE else View.GONE }
            url.visibility = if (t == "m3u") View.VISIBLE else View.GONE
            bX.isSelected = t == "xtream"; bM.isSelected = t == "m3u"
            bX.text = (if (t == "xtream") "● " else "○ ") + "Xtream Codes"; bM.text = (if (t == "m3u") "● " else "○ ") + "Lien M3U"
        }
        bX = button("Xtream Codes") { setType("xtream") }; bM = button("Lien M3U") { setType("m3u") }
        tabs.addView(bX); tabs.addView(bM, lp(WRAP, WRAP).apply { leftMargin = 10.dp })
        c.addView(tabs, lp(WRAP, WRAP).apply { bottomMargin = 10.dp })
        for (f in listOf(name, server, user, pass, url, epg)) c.addView(f, lp(MATCH, WRAP).apply { topMargin = 8.dp })
        val add = button("Ajouter et charger", true) {
            val id = System.currentTimeMillis().toString(36)
            var p: Profile
            if (type == "xtream") {
                var s = server.text.toString().trim()
                if (s.isEmpty() || user.text.isBlank()) { toast("Il manque le serveur ou le nom d’utilisateur"); return@button }
                if (!s.startsWith("http")) s = "http://$s"
                p = Profile(id, "xtream", name.text.toString().trim().ifEmpty { "Mon abonnement" }, server = s, username = user.text.toString().trim(), password = pass.text.toString(), epgUrl = epg.text.toString().trim())
            } else {
                val u = url.text.toString().trim()
                if (u.isEmpty()) { toast("Il manque le lien"); return@button }
                val m = Regex("^(https?://[^/]+)/get\\.php\\?username=([^&]+)&password=([^&]+)").find(u)
                p = if (m != null) Profile(id, "xtream", name.text.toString().trim().ifEmpty { "Mon abonnement" }, server = m.groupValues[1],
                    username = java.net.URLDecoder.decode(m.groupValues[2], "UTF-8"), password = java.net.URLDecoder.decode(m.groupValues[3], "UTF-8"), epgUrl = epg.text.toString().trim())
                else Profile(id, "m3u", name.text.toString().trim().ifEmpty { "Mon abonnement" }, url = u, epgUrl = epg.text.toString().trim())
                if (m != null) toast("Lien Xtream détecté : films, séries et rattrapage activés")
            }
            app.store.profiles.add(p); app.store.saveProfiles()
            closeSheet(); loadProfile(p)
        }
        c.addView(add, lp(WRAP, WRAP).apply { topMargin = 16.dp })
        setType("xtream")
        val sc = ScrollView(this).apply { addView(c) }
        openSheet(sc, 700.dp)
        bX.post { bX.requestFocus() }
    }

    /* ---------------- télécommande ---------------- */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val back = e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE
        if (back) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                if (loading.visibility == View.VISIBLE) { if (loadingCancellable) { hideLoading(); focusContent() } else toast("Chargement en cours… un instant", 2000) } else handleBack()
            }
            return true
        }
        if (e.action == KeyEvent.ACTION_DOWN && loading.visibility == View.VISIBLE) return true
        if (e.action == KeyEvent.ACTION_DOWN && sheets.isEmpty()) {
            when (mode) {
                "live" -> if (live.onKey(e)) return true
                "multi" -> if (multi?.onKey(e) == true) return true
                "vod" -> if (vod.onKey(e)) return true
                "home" -> if (screens[current]?.takeIf { it.hasFocus() }?.onKey(e) == true) return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    private fun handleBack() {
        if (sheets.isNotEmpty()) { closeSheet(); return }
        when (mode) {
            "live" -> if (!live.back()) leaveLive()
            "vod" -> vod.close(true)
            "multi" -> goHome()
            else -> {
                val inContent = content.hasFocus()
                if (inContent) focusRail()
                else confirm("Quitter Flux?", "Quitter") { finish() }
            }
        }
    }
}
