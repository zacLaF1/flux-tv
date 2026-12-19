package xyz.flux.tv

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Rangée d'une chaîne : numéro, logo, nom, émission en cours, progression. */
class ChannelRow(val act: MainActivity) : LinearLayout(act) {
    val num = act.text("", 13f, C.MUT).apply { gravity = Gravity.END }
    val logo = Logo(act, 52.dp, 38.dp)
    val name = act.text("", 15f, C.TX, true)
    val prog = act.text("", 13f, C.MUT)
    val bar = Bar(act)
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(10.dp, 8.dp, 14.dp, 8.dp)
        background = focusBg(selected = Color.argb(40, 91, 200, 245))
        isFocusable = true; isClickable = true
        addView(num, lp(30.dp, WRAP)); addView(logo, lp(52.dp, 38.dp).apply { leftMargin = 10.dp; rightMargin = 12.dp })
        val col = act.vbox()
        col.addView(name); col.addView(prog, lp(MATCH, WRAP).apply { topMargin = 3.dp }); col.addView(bar, lp(MATCH, 3.dp).apply { topMargin = 5.dp })
        addView(col, lp(0, WRAP, 1f))
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
    }
    fun bind(c: Channel, playing: Boolean) {
        val app = act.app
        num.text = c.num.toString()
        logo.set(c.logo, c.name)
        name.text = c.name + (if (app.fav("live", c.id)) "  ★" else "") + (if (c.catchup.isNotEmpty()) "  ⏪" else "") + (if (app.recorder.isRecording(c.id)) "  ● REC" else "")
        val (now, _) = app.epg.nowNext(c)
        prog.text = now?.title ?: "—"
        bar.visibility = if (now != null) View.VISIBLE else View.INVISIBLE
        bar.value = now?.progress() ?: 0f
        isSelected = playing
    }
}

class LiveView(val act: MainActivity) : FrameLayout(act) {
    private val app = act.app
    private val main = Handler(Looper.getMainLooper())
    val playerView = PlayerView(act).apply {
        useController = false; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        setShutterBackgroundColor(Color.BLACK); setKeepContentOnPlayerReset(true)
    }
    var cur: Channel? = null
    private var prev: Channel? = null
    var catchup: Programme? = null
    private var category = "__all"
    private var filtered: List<Channel> = emptyList()
    private var query = ""

    // caché au départ : avant, la roue tournait au milieu de l'écran même quand rien ne jouait
    private val status = act.vbox().apply { gravity = Gravity.CENTER; visibility = View.GONE }
    private val statusSpin = ProgressBar(act).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(C.ACC) }
    private val statusTxt = act.text("", 16f, C.TX, false, 3).apply { gravity = Gravity.CENTER }
    private val osd = act.hbox()
    private val osdLogo = Logo(act, 72.dp, 52.dp)
    private val osdTitle = act.text("", 20f, C.TX, true)
    private val osdNow = act.text("", 15f, C.TX)
    private val osdBar = Bar(act)
    private val osdNext = act.text("", 13f, C.MUT)
    private val osdStats = act.text("", 12f, C.MUT)
    private val numEntry = act.text("", 46f, C.TX, true)
    private val alertDot = act.text("", 12.5f, C.TX).apply { setPadding(12.dp, 6.dp, 12.dp, 6.dp) }
    private val recBadge = act.text("● REC", 12.5f, Color.WHITE, true).apply { background = rounded(C.RED, 14f.dp); setPadding(12.dp, 4.dp, 12.dp, 4.dp) }

    // écran Télé (style Verre bleu) : la chaîne joue en plein écran derrière, les infos en haut à gauche,
    // le guide horaire dans un panneau vitré en bas, avec les catégories et leur champ de recherche
    private val overlay = FrameLayout(act)
    private val catList = RecyclerView(act).apply { layoutManager = TvList(act); clipToPadding = false; setPadding(0, 2.dp, 0, 6.dp) }
    private lateinit var catSearch: android.widget.EditText
    private val catCount = act.text("", 10.5f, C.MUT)
    private var catQuery = ""
    private val grid = EpgGrid(act).apply { glass = true }
    private val preview = act.vbox()
    private val previewBtns = act.hbox()
    private var selCh: Channel? = null
    // garde l'émission choisie dans le guide (avant : l'aperçu revenait tout seul à l'émission en cours)
    private var selProg: Programme? = null
    private var topRightBox: View? = null
    private var playT0 = 0L; private var playName = ""
    // reconnexion automatique quand une chaîne ne répond plus
    private var autoRetries = 0; private var retryAt = 0L; private var failMsg = ""
    private val retryTick: Runnable = object : Runnable {
        override fun run() {
            if (retryAt == 0L || act.mode != "live") return
            val left = ((retryAt - System.currentTimeMillis()) / 1000).toInt()
            if (left <= 0) { retryNow(); return }
            statusTxt.text = "Cette chaîne ne répond pas.\n$failMsg\n\nNouvel essai automatique dans $left s\nOK : réessayer maintenant · ↑ ↓ : autre chaîne"
            main.postDelayed(this, 1000)
        }
    }
    /** Relance la chaîne en cours (même émission en rattrapage). */
    fun retryNow() {
        retryAt = 0L; main.removeCallbacks(retryTick)
        val c = cur ?: return
        val keep = autoRetries
        play(c, quiet = true, catchup = catchup)
        autoRetries = keep
    }
    /** Infos ouvertes depuis le guide : Retour y ramène. */
    private var infoFromGuide = false
    private val videoBox = FrameLayout(act)
    private lateinit var catAdapter: SimpleAdapter<Pair<String, String>>

    // panneau d'informations à droite
    private val info = act.vbox().apply { background = rounded(C.GLASS, 22f.dp, 1.dp, Color.argb(24, 255, 255, 255)); setPadding(18.dp, 18.dp, 18.dp, 12.dp) }
    private val infoList = RecyclerView(act).apply { layoutManager = TvList(act) }

    init {
        setBackgroundColor(Color.BLACK)
        playerView.player = act.player.exo
        videoBox.addView(playerView, flp(MATCH, MATCH))
        status.addView(statusSpin, lp(46.dp, 46.dp)); status.addView(statusTxt, lp(WRAP, WRAP).apply { topMargin = 12.dp })
        videoBox.addView(status, flp(MATCH, MATCH))
        addView(videoBox, flp(MATCH, MATCH))

        osd.setPadding(22.dp, 16.dp, 22.dp, 16.dp)
        osd.background = rounded(C.GLASS, 24f.dp, 1.dp, Color.argb(26, 255, 255, 255))
        osd.addView(osdLogo, lp(72.dp, 52.dp).apply { rightMargin = 18.dp })
        val oc = act.vbox()
        oc.addView(osdTitle); oc.addView(osdNow, lp(MATCH, WRAP).apply { topMargin = 4.dp }); oc.addView(osdBar, lp(MATCH, 4.dp).apply { topMargin = 7.dp; rightMargin = 120.dp })
        oc.addView(osdNext, lp(MATCH, WRAP).apply { topMargin = 6.dp }); oc.addView(osdStats, lp(MATCH, WRAP).apply { topMargin = 4.dp })
        osd.addView(oc, lp(0, WRAP, 1f))
        osd.visibility = View.GONE
        addView(osd, flp(MATCH, WRAP, Gravity.BOTTOM).apply { setMargins(20.dp, 0, 20.dp, 18.dp) })
        numEntry.visibility = View.GONE
        addView(numEntry, flp(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { topMargin = 24.dp; rightMargin = 36.dp })
        val topRight = act.hbox().apply { addView(recBadge); addView(alertDot, lp(WRAP, WRAP).apply { leftMargin = 8.dp }) }
        recBadge.visibility = View.GONE; alertDot.visibility = View.GONE
        addView(topRight, flp(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { topMargin = 18.dp; rightMargin = 20.dp })
        topRightBox = topRight

        catAdapter = SimpleAdapter(emptyList(), { act.text("", 12.5f).apply {
            setPadding(12.dp, 8.dp, 8.dp, 8.dp); background = pillBg(14f.dp); setTextColor(pillText(C.MUT)); isFocusable = true
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { bottomMargin = 2.dp }
        } }, { v, c, _ ->
            (v as TextView).text = c.second
            v.isSelected = c.first == category
            v.setOnClickListener {
                if (c.first == "__search") act.input("Chercher une chaîne ou une émission", query) { query = it.trim(); category = "__all"; filter(); focusChannels() }
                else if (c.first == "__none") catSearch.requestFocus()
                else { category = c.first; query = ""; filter(); focusChannels() }
            }
        })
        catList.adapter = catAdapter

        // voiles sombres : à gauche (lisibilité des infos) et en bas (sous le guide)
        overlay.addView(View(act).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.argb(235, 8, 16, 31), Color.argb(140, 8, 16, 31), Color.TRANSPARENT))
        }, flp(MATCH, MATCH))
        overlay.addView(View(act).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, Color.argb(200, 8, 16, 31), C.BG))
        }, flp(MATCH, 300.dp, Gravity.BOTTOM))
        // infos de la chaîne sélectionnée + boutons
        val head = act.vbox()
        head.addView(preview, lp(MATCH, WRAP))
        head.addView(previewBtns, lp(WRAP, WRAP).apply { topMargin = 10.dp })
        previewBtns.addView(act.button("▶  Plein écran", true) { selCh?.let { c -> if (c.id != cur?.id || catchup != null) play(c, quiet = true); hideOverlay() } })
        previewBtns.addView(act.button("⏪  Rattrapage et infos") { (selCh ?: cur)?.let { showInfo(it) } }, lp(WRAP, WRAP).apply { leftMargin = 8.dp })
        previewBtns.addView(act.button("●  Enregistrer") { (selCh ?: cur)?.let { c -> app.recorder.forChannel(c.id)?.let { r -> app.recorder.stop(r.id) } ?: recordMenu(c) } }, lp(WRAP, WRAP).apply { leftMargin = 8.dp })
        overlay.addView(head, flp(470.dp, WRAP, Gravity.TOP or Gravity.START).apply { leftMargin = 30.dp; topMargin = 64.dp })

        // panneau vitré du guide
        val panel = act.hbox().apply {
            gravity = Gravity.NO_GRAVITY
            background = rounded(Color.argb(215, 20, 32, 54), 18f.dp, 1.dp, Color.argb(22, 255, 255, 255))
            setPadding(10.dp, 10.dp, 10.dp, 6.dp)
        }
        val cats = act.vbox()
        catSearch = act.searchField("🔍  Catégorie") { catQuery = it; filter() }.apply { textSize = 12.5f; setPadding(12.dp, 7.dp, 12.dp, 7.dp) }
        cats.addView(catSearch, lp(MATCH, WRAP).apply { bottomMargin = 6.dp })
        cats.addView(catList, lp(MATCH, 0, 1f))
        cats.addView(catCount.apply { setPadding(10.dp, 2.dp, 0, 0) })
        panel.addView(cats, lp(136.dp, MATCH))
        panel.addView(View(act).apply { setBackgroundColor(Color.argb(22, 255, 255, 255)) }, lp(1, MATCH).apply { leftMargin = 8.dp; rightMargin = 8.dp })
        panel.addView(grid, lp(0, MATCH, 1f))
        overlay.addView(panel, flp(MATCH, 236.dp, Gravity.BOTTOM).apply { setMargins(14.dp, 0, 14.dp, 10.dp) })
        overlay.visibility = View.GONE
        addView(overlay, flp(MATCH, MATCH))
        grid.onSelect = { c, p -> selProg = p; showPreview(c, p) }
        grid.onPick = { c, p -> pickFromGrid(c, p) }

        info.addView(infoList, lp(MATCH, MATCH))
        info.visibility = View.GONE
        addView(info, flp(400.dp, MATCH, Gravity.END).apply { setMargins(0, 14.dp, 14.dp, 14.dp) })

        act.player.onStatus = { s, d -> onStatus(s, d) }
        main.post(object : Runnable { override fun run() { if (overlay.visibility == View.VISIBLE) { grid.invalidate(); grid.selectedChannel()?.let { showPreview(it, null) } }; main.postDelayed(this, 30000) } })
    }

    /* ---------- lecture ---------- */
    fun enter(ch: Channel?, cu: Programme?, guide: Boolean = false) {
        act.player.onStatus = { s, d -> onStatus(s, d) }
        act.player.onEnded = {}
        // on repart d'un état propre : le guide ou les infos ont pu rester ouverts quand on a quitté par la barre du haut
        overlay.visibility = View.GONE; info.visibility = View.GONE; infoFromGuide = false
        topRightBox?.visibility = View.VISIBLE
        filter()
        val c = ch ?: cur ?: app.store.recentFor(app.profile?.id ?: "").firstNotNullOfOrNull { id -> app.data.live.firstOrNull { it.id == id } }
        if (c != null) play(c, quiet = guide, catchup = cu)
        requestFocus()
        if (c == null || guide) showOverlay()
    }

    /* ---------- qualité intelligente ---------- */
    /** Niveau max que la connexion supporte en ce moment (monte et descend tout seul). */
    private var netLevel = Quality.UHD
    private var lastSwitch = 0L
    private var lastDown = 0L
    private val tried = HashSet<String>()
    private fun smartOn() = app.store.smartQuality && catchup == null
    private fun cap() = if (app.store.economy) Quality.SD else netLevel

    private fun switchTo(c: Channel, msg: String) {
        lastSwitch = System.currentTimeMillis()
        android.util.Log.i("FluxQualite", msg)   // lu par le test automatique
        act.toast(msg, 4500)
        play(c, quiet = true, auto = true)
    }

    /** Vérifié toutes les 3 s : descend si ça coupe, remonte si c'est stable depuis un bout. */
    private val smartLoop = object : Runnable {
        override fun run() {
            main.postDelayed(this, 3000)
            val c = cur ?: return
            if (act.mode != "live" || !smartOn()) return
            val v = app.variants(c)
            if (v.size < 2) return
            val st = act.player.stats()
            val now = System.currentTimeMillis()
            val lvl = Quality.eff(c)
            // image figée depuis plus de 8 s (un seul long arrêt compte, pas juste plusieurs petits)
            val since = act.player.bufferingSince
            val longStall = since > 0 && now - since > 8_000
            if ((st.stalls2m >= 2 || longStall) && now - lastSwitch > 12_000) {
                val lower = v.firstOrNull { Quality.eff(it) < lvl }
                if (lower != null) {
                    netLevel = Quality.eff(lower); lastDown = now
                    switchTo(lower, "Connexion faible : passage en ${Quality.names[Quality.eff(lower)]} (${lower.name})")
                }
            } else if (!app.store.economy && st.playing && st.stalls2m == 0 && st.buffer >= 2f &&
                now - lastSwitch > 180_000 && now - lastDown > 15 * 60_000) {
                val higher = v.lastOrNull { Quality.eff(it) > lvl }
                if (higher != null) {
                    netLevel = Quality.eff(higher)
                    switchTo(higher, "Bonne connexion : passage en ${Quality.names[Quality.eff(higher)]} (${higher.name})")
                }
            }
        }
    }

    fun play(c0: Channel, quiet: Boolean = false, catchup: Programme? = null, auto: Boolean = false) {
        // choisit la version (SD/HD/FHD/4K) qui convient à la connexion, sauf en rattrapage
        var c = c0
        if (!auto && catchup == null && app.store.smartQuality) {
            // la version choisie est respectée, sauf si la connexion a eu de la misère dans les 15 dernières minutes
            val weak = System.currentTimeMillis() - lastDown < 15 * 60_000 || app.store.economy
            val pick = app.variantFor(c0, if (weak) minOf(cap(), Quality.eff(c0)) else Quality.eff(c0))
            if (pick.id != c0.id) { c = pick; if (!quiet) act.toast("Qualité auto : ${pick.name}", 3000) }
            tried.clear()
        }
        if (!auto) lastSwitch = System.currentTimeMillis()
        retryAt = 0L; main.removeCallbacks(retryTick)
        if (c.id != cur?.id) autoRetries = 0
        playT0 = android.os.SystemClock.elapsedRealtime(); playName = c.name
        tried.add(c.id)
        if (cur != null && cur?.id != c.id && catchup == null && !auto) prev = cur
        cur = c; this.catchup = catchup
        app.health.channelChanged()
        val p = app.profile ?: return
        if (catchup != null) act.player.play(catchupUrl(p, c, catchup), null, live = false)
        else act.player.play(c.url, c.alt, live = true)
        app.store.pushRecent(p.id, c.id)
        if (!quiet) showOsd()
        refreshRec()
        grid.playingId = c.id
    }

    private fun onStatus(s: String, d: String?) {
        if (act.mode != "live") return
        when (s) {
            "playing" -> {
                status.visibility = View.GONE; app.health.streamOk()
                autoRetries = 0; retryAt = 0L; main.removeCallbacks(retryTick)
                if (playT0 > 0) { android.util.Log.i("FluxVitesse", "« $playName » démarrée en ${android.os.SystemClock.elapsedRealtime() - playT0} ms"); playT0 = 0 }
            }
            "loading", "buffering" -> { status.visibility = View.VISIBLE; statusSpin.visibility = View.VISIBLE; statusTxt.text = "" }
            "retry" -> { status.visibility = View.VISIBLE; statusSpin.visibility = View.VISIBLE; statusTxt.text = "Reconnexion… ($d)" }
            "error" -> {
                // compte déjà utilisé ailleurs (ex. : une autre Fire Stick avec le même abonnement 1/1) :
                // on le dit clairement et on ne se bat pas pour la connexion (sinon les deux appareils coupent à tour de rôle)
                val a = app.health.lastAccount
                val codeBusy = d != null && Regex("\\b(403|423|429|458|509)\\b").containsMatchIn(d)
                val full = a != null && a.maxConn > 0 && a.active >= a.maxConn
                if (full || (codeBusy && a != null && a.maxConn > 0)) {
                    app.health.checkNow()
                    status.visibility = View.VISIBLE; statusSpin.visibility = View.GONE
                    retryAt = 0L; main.removeCallbacks(retryTick)
                    statusTxt.text = "Ton abonnement est déjà utilisé par un autre appareil (connexions ${a!!.active}/${a.maxConn}).\n" +
                        "Ex. : une autre Fire Stick ou un téléphone avec le même abonnement.\n\n" +
                        "Flux ne réessaie pas tout seul, pour ne pas couper l’autre appareil.\nOK : essayer quand même · ↑ ↓ : autre chaîne"
                    app.health.streamError(d)
                    return
                }
                // une version ne répond pas : on essaie automatiquement une autre version de la même chaîne
                val c = cur
                if (c != null && smartOn()) {
                    val v = app.variants(c)
                    val next = v.firstOrNull { Quality.eff(it) < Quality.eff(c) && it.id !in tried } ?: v.firstOrNull { it.id !in tried }
                    if (next != null) {
                        if (Quality.eff(next) < Quality.eff(c)) { netLevel = Quality.eff(next); lastDown = System.currentTimeMillis() }
                        switchTo(next, "${c.name} ne répond pas : essai de ${next.name}")
                        return
                    }
                }
                status.visibility = View.VISIBLE; statusSpin.visibility = View.GONE
                app.health.streamError(d)
                // mauvaise connexion : on ne lâche pas, on réessaie tout seul (de plus en plus espacé, max 1 min)
                failMsg = Secret.mask(d)
                retryAt = System.currentTimeMillis() + minOf(60_000L, 10_000L * (autoRetries + 1))
                autoRetries++
                main.removeCallbacks(retryTick); main.post(retryTick)
            }
        }
    }

    fun filter() {
        val all = app.data.live
        // la catégorie choisie n'existe plus (ex. : décochée dans « Catégories à garder ») : on revient à « Toutes »
        if (!category.startsWith("__") && all.none { it.group == category }) category = "__all"
        var list = when (category) {
            "__all" -> all
            "__fav" -> all.filter { app.fav("live", it.id) }
            "__recent" -> app.store.recentFor(app.profile?.id ?: "").mapNotNull { id -> all.firstOrNull { it.id == id } }
            else -> all.filter { it.group == category }
        }
        if (query.isNotEmpty()) {
            val q = query.plain()
            list = list.filter { it.name.plain().contains(q) || (app.epg.nowNext(it).first?.title?.plain()?.contains(q) == true) }
        }
        filtered = list
        val cats = ArrayList<Pair<String, String>>()
        val groups = app.groups(all)
        val cq = catQuery.plain()
        if (cq.isEmpty()) {
            cats.add(Pair("__search", if (query.isEmpty()) "🔍  Chaîne ou émission" else "🔍  « $query »"))
            cats.add(Pair("__all", "Toutes  · ${all.size}"))
            cats.add(Pair("__fav", "★  Favoris  · ${all.count { app.fav("live", it.id) }}"))
            cats.add(Pair("__recent", "🕘  Récentes"))
        }
        groups.forEach { (g, n) -> if (cq.isEmpty() || g.plain().contains(cq)) cats.add(Pair(g, "$g  · $n")) }
        val shown = cats.count { !it.first.startsWith("__") }
        if (cats.isEmpty()) cats.add(Pair("__none", "Aucune catégorie"))
        catCount.text = if (cq.isEmpty()) "${groups.size} catégories" else "$shown catégorie${if (shown > 1) "s" else ""} sur ${groups.size}"
        catAdapter.refreshWith(cats)
        if (grid.channels.map { it.id } != list.map { it.id }) grid.channels = list
    }

    private fun zap(d: Int) {
        val list = filtered.ifEmpty { app.data.live }
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.id == cur?.id }
        play(list[((if (i < 0) 0 else i + d) + list.size) % list.size])
    }

    /* ---------- affichages ---------- */
    private val hideOsd = Runnable { osd.visibility = View.GONE }
    fun showOsd() {
        val c = cur ?: return
        val (now, next) = app.epg.nowNext(c)
        osdLogo.set(c.logo, c.name)
        osdTitle.text = "${c.num}   ${c.name}" + if (catchup != null) "   ⏪ Rattrapage" else ""
        val cu = catchup
        osdNow.text = when {
            cu != null -> "${Fmt.time(cu.start)} – ${Fmt.time(cu.end)}   ${cu.title}"
            now != null -> "${Fmt.time(now.start)} – ${Fmt.time(now.end)}   ${now.title}"
            else -> "Pas d’horaire pour cette chaîne"
        }
        osdBar.visibility = if (now != null && cu == null) View.VISIBLE else View.GONE
        osdBar.value = now?.progress() ?: 0f
        osdNext.text = next?.let { "Ensuite ${Fmt.time(it.start)} · ${it.title}" } ?: ""
        updateStats()
        osd.visibility = View.VISIBLE
        main.removeCallbacks(hideOsd); main.postDelayed(hideOsd, 5000)
    }

    private fun updateStats() {
        val st = act.player.stats(); val r = app.health.last
        val parts = ArrayList<String>()
        r?.serverMs?.let { parts.add("Serveur $it ms") }
        if (st.kbps > 0) parts.add("%.1f Mb/s".format(st.kbps / 1000f))
        if (st.width > 0) parts.add("${st.width}×${st.height}")
        cur?.let { c -> if (app.store.smartQuality && app.variants(c).size > 1) parts.add("qualité auto ${Quality.names[Quality.eff(c)]}") }
        if (app.store.economy) parts.add("économie de données")
        if (st.playing) parts.add("tampon %.1f s".format(st.buffer))
        osdStats.text = parts.joinToString("  ·  ") + "     OK / Retour : guide   ≡ : options   → : infos"
    }

    private var serverWasDown = false
    fun refreshHealth() {
        // internet ou serveur revenu pendant qu'on attend : on relance tout de suite
        val r = app.health.last
        val up = r != null && r.internet != false && r.serverOk != false
        if (up && serverWasDown && retryAt > 0L) retryNow()
        serverWasDown = !up
        val w = app.health.worst()
        if (w == 0) { alertDot.visibility = View.GONE; return }
        val top = app.health.alerts.values.maxByOrNull { it.level }
        alertDot.text = "⚠ ${top?.title ?: ""}"
        alertDot.background = rounded(if (w >= Health.BAD) Color.argb(220, 120, 20, 30) else Color.argb(220, 110, 80, 10), 14f.dp)
        alertDot.visibility = View.VISIBLE
        if (osd.visibility == View.VISIBLE) updateStats()
    }

    /** Le guide (écran Télé) est-il affiché? La barre du haut s'affiche avec lui. */
    fun guideOpen() = overlay.visibility == View.VISIBLE

    fun refreshRec() { recBadge.visibility = if (cur?.let { app.recorder.isRecording(it.id) } == true) View.VISIBLE else View.GONE }
    fun refreshInfo() { if (overlay.visibility == View.VISIBLE) { filter(); grid.invalidate(); grid.selectedChannel()?.let { showPreview(it, selProg?.takeIf { p -> p.end > System.currentTimeMillis() }) } } }

    /** Ouvre l'écran Télé (aperçu + guide) sur la catégorie et la chaîne en cours. */
    fun showOverlay() {
        filter()
        overlay.visibility = View.VISIBLE; info.visibility = View.GONE; osd.visibility = View.GONE
        topRightBox?.visibility = View.GONE
        status.scaleX = 0.7f; status.scaleY = 0.7f
        grid.playingId = cur?.id
        act.updateTopBar()
        grid.reset()
        grid.post { grid.focusChannel(cur?.id); grid.requestFocus() }
        val ci = catAdapter.items.indexOfFirst { it.first == category }.coerceAtLeast(0)
        (catList.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(ci, 60.dp)
        (cur ?: grid.selectedChannel())?.let { showPreview(it, null) }
    }

    /** Plein écran. */
    private fun hideOverlay() {
        overlay.visibility = View.GONE
        topRightBox?.visibility = View.VISIBLE
        status.scaleX = 1f; status.scaleY = 1f
        act.updateTopBar()
        requestFocus(); showOsd()
    }
    private fun focusChannels() { grid.post { grid.requestFocus() } }

    /** OK dans la grille : en cours = jouer (2e OK = plein écran), passé = rattrapage, à venir = programmer. */
    private fun pickFromGrid(c: Channel, p: Programme?) {
        val now = System.currentTimeMillis()
        if (p == null || p.isLive(now)) {
            if (c.id == cur?.id && catchup == null) hideOverlay() else { play(c, quiet = true); showPreview(c, p) }
            return
        }
        when {
            p.end <= now && c.catchup.isNotEmpty() -> { play(c, quiet = true, catchup = p); hideOverlay() }
            p.end <= now -> act.toast("Cette émission est terminée et ${c.name} n’offre pas le rattrapage")
            else -> {
                val items = arrayListOf<Pair<String, () -> Unit>>(
                    Pair("●  Programmer l’enregistrement") { app.recorder.schedule(c, p) },
                    Pair("▶  Regarder ${c.name} en direct") { play(c, quiet = true); showPreview(c, null) },
                    Pair(if (app.fav("live", c.id)) "★  Retirer des favoris" else "☆  Ajouter aux favoris") { app.toggleFav("live", c.id); grid.invalidate() },
                )
                act.pick(p.title, items.map { it.first }) { items[it].second() }
            }
        }
    }

    /** Infos en haut à gauche : émission sélectionnée dans le guide, par-dessus la vidéo. */
    private fun showPreview(c: Channel, sel: Programme?) {
        selCh = c
        preview.removeAllViews()
        val now = System.currentTimeMillis()
        val p = sel ?: app.epg.nowNext(c).first
        val line = act.hbox()
        val live = p == null || p.isLive(now)
        line.addView(act.text(when { c.id == cur?.id && catchup == null -> "EN DIRECT"; p != null && p.end <= now -> "PASSÉ"; p != null && p.start > now -> "À VENIR"; else -> "EN CE MOMENT" }, 10f, C.DARK, true).apply {
            background = rounded(if (live) C.ACC else C.MUT, 5f.dp); setPadding(8.dp, 2.dp, 8.dp, 2.dp); letterSpacing = 0.05f
        })
        line.addView(act.text("${c.num} · ${c.name}" + (if (app.fav("live", c.id)) "  ★" else "") + (if (c.catchup.isNotEmpty()) "  ⏪" else "") +
            (if (app.recorder.isRecording(c.id)) "  ● REC" else ""), 12.5f, Color.rgb(207, 224, 245), true).apply { setPadding(10.dp, 0, 0, 0) })
        preview.addView(line)
        if (p != null) {
            preview.addView(act.text(p.title, 24f, C.TX, true, 2).apply { setPadding(0, 8.dp, 0, 0); setLineSpacing(0f, 0.95f) })
            val meta = act.hbox().apply { setPadding(0, 8.dp, 0, 0) }
            meta.addView(act.text(when {
                p.isLive(now) -> "${Fmt.time(p.start)} – ${Fmt.time(p.end)}"
                else -> "${Fmt.day(p.start)} · ${Fmt.time(p.start)} – ${Fmt.time(p.end)}"
            }, 12.5f, Color.rgb(181, 199, 221), true))
            if (p.isLive(now)) {
                meta.addView(Bar(act).apply { value = p.progress() }, lp(120.dp, 3.dp).apply { leftMargin = 12.dp; rightMargin = 12.dp })
                meta.addView(act.text("reste ${Fmt.dur((p.end - now) / 1000)}", 12.5f, Color.rgb(181, 199, 221), true))
            } else if (p.end <= now && c.catchup.isNotEmpty()) meta.addView(act.text("   ·   ⏪ rattrapage dispo", 12.5f, C.ACC2, true))
            preview.addView(meta)
            if (p.desc.isNotEmpty()) preview.addView(act.text(p.desc, 12.5f, Color.rgb(199, 214, 232), false, 2).apply { setPadding(0, 8.dp, 0, 0) })
        } else {
            preview.addView(act.text(c.name, 24f, C.TX, true, 2).apply { setPadding(0, 8.dp, 0, 0) })
            preview.addView(act.text("Pas d’horaire pour cette chaîne  ·  ${c.group}", 13f, C.MUT).apply { setPadding(0, 8.dp, 0, 0) })
        }
    }

    /** Infos + à suivre (programmer) + rattrapage (regarder une émission passée). */
    private fun showInfo(c0: Channel? = null) {
        val c = c0 ?: cur ?: return
        infoFromGuide = overlay.visibility == View.VISIBLE
        if (infoFromGuide) { overlay.visibility = View.GONE; topRightBox?.visibility = View.VISIBLE; act.updateTopBar() }
        osd.visibility = View.GONE
        val now = System.currentTimeMillis()
        val p = app.epg.forChannel(c)
        data class Row(val label: String, val sub: String = "", val kind: Int = 0, val prog: Programme? = null)
        val rows = ArrayList<Row>()
        rows.add(Row(c.name, "${c.num} · ${c.group}", 9))
        p.firstOrNull { it.isLive(now) }?.let { rows.add(Row(it.title, "${Fmt.time(it.start)} – ${Fmt.time(it.end)}\n${it.desc}", 8)) }
        if (catchup != null || c.id != cur?.id) rows.add(Row(if (c.id != cur?.id) "▶  Regarder ${c.name} en direct" else "⟲  Revenir au direct", "", 3))
        val up = p.filter { it.start > now }.take(8)
        if (up.isNotEmpty()) { rows.add(Row("À SUIVRE — OK pour programmer l’enregistrement", "", 7)); up.forEach { rows.add(Row("${Fmt.time(it.start)}   ${it.title}", "", 1, it)) } }
        if (c.catchup.isNotEmpty()) {
            val days = if (c.catchupDays > 0) c.catchupDays else 3
            val past = p.filter { it.end <= now && it.start > now - days * 86400_000L }.takeLast(30).reversed()
            if (past.isNotEmpty()) { rows.add(Row("RATTRAPAGE — OK pour regarder", "", 7)); past.forEach { rows.add(Row("${Fmt.shortDay(it.start)} ${Fmt.time(it.start)}   ${it.title}", "", 2, it)) } }
        }
        infoList.adapter = SimpleAdapter(rows, { act.vbox().apply { layoutParams = RecyclerView.LayoutParams(MATCH, WRAP); setPadding(12.dp, 9.dp, 12.dp, 9.dp) } }, { v, r, _ ->
            val box = v as LinearLayout; box.removeAllViews()
            val actionable = r.kind in 1..3
            box.isFocusable = actionable; box.background = if (actionable) focusBg() else null
            when (r.kind) {
                9 -> { box.addView(act.text(r.label, 20f, C.TX, true)); box.addView(act.text(r.sub, 12f, C.MUT)) }
                8 -> { box.addView(act.text(r.label, 17f, C.TX, true, 2)); box.addView(act.text(r.sub, 13f, Color.rgb(185, 191, 204), false, 6).apply { setPadding(0, 4.dp, 0, 0) }) }
                7 -> box.addView(act.text(r.label, 11f, C.ACC, true).apply { setPadding(0, 12.dp, 0, 0); letterSpacing = 0.05f })
                else -> box.addView(act.text(r.label, 15f, if (r.kind == 3) C.ACC2 else C.TX))
            }
            box.setOnClickListener {
                when (r.kind) {
                    1 -> r.prog?.let { app.recorder.schedule(c, it) }
                    2 -> { info.visibility = View.GONE; play(c, catchup = r.prog); requestFocus() }
                    3 -> { info.visibility = View.GONE; play(c); requestFocus() }
                }
            }
        })
        info.visibility = View.VISIBLE
        infoList.post { (0 until infoList.childCount).map { infoList.getChildAt(it) }.firstOrNull { it.isFocusable }?.requestFocus() ?: infoList.requestFocus() }
    }

    private fun options() {
        val c = cur ?: return
        val fav = app.fav("live", c.id)
        val rec = app.recorder.forChannel(c.id)
        val st = act.player.stats()
        val items = arrayListOf<Pair<String, () -> Unit>>(
            Pair(if (fav) "★  Retirer des favoris" else "☆  Ajouter aux favoris") { val on = app.toggleFav("live", c.id); act.toast(if (on) "Ajouté aux favoris" else "Retiré des favoris") },
            Pair(if (rec != null) "■  Arrêter l’enregistrement" else "●  Enregistrer cette chaîne") { if (rec != null) app.recorder.stop(rec.id) else recordMenu(c) },
            Pair("▭  Format de l’image") { act.pickAspect() },
            Pair("◩  Qualité de la vidéo" + if (st.height > 0) "  (en ce moment : ${st.height}p)" else "") { act.pickQuality() },
            Pair("⟲  Chaîne précédente") { prev?.let { play(it) } },
            Pair("☰  Guide et liste des chaînes") { showOverlay() },
            Pair("▦  Multi-écran") { act.openMulti() },
            Pair("◉  État de la connexion") { act.openHealth() },
            Pair("ℹ  Infos et rattrapage") { showInfo(c) },
            Pair("⌂  Menu principal") { act.leaveLive() },
        )
        act.pick(c.name, items.map { it.first }, gravity = Gravity.END or Gravity.CENTER_VERTICAL) { i -> items[i].second() }
    }

    private fun recordMenu(c: Channel) {
        val now = app.epg.nowNext(c).first
        val opts = arrayListOf("Jusqu’à ce que j’arrête", "30 minutes", "1 heure", "2 heures")
        if (now != null) opts.add(1, "Jusqu’à la fin de « ${now.title} »")
        act.pick("Enregistrer ${c.name}", opts) { i ->
            val label = opts[i]
            val min = when {
                label.startsWith("Jusqu’à la fin") -> ((now!!.end - System.currentTimeMillis()) / 60000 + 3).toInt()
                label == "30 minutes" -> 30; label == "1 heure" -> 60; label == "2 heures" -> 120; else -> null
            }
            val go = { app.recorder.start(c, min, if (label.startsWith("Jusqu’à la fin")) "${c.name} - ${now!!.title}" else null) }
            if (act.maxConnections() == 1 && act.mode == "live" && cur != null) {
                // une seule connexion : on ne peut pas regarder et enregistrer en même temps
                act.confirm("Ton abonnement permet 1 seule chaîne à la fois.\n\nEnregistrer va utiliser cette connexion : la télé va s’arrêter pendant l’enregistrement. Tu pourras le regarder dans « Enregistrements ».",
                    "Enregistrer quand même") { act.player.stop(); go(); act.toast("Enregistrement en cours : la télé est en pause. Arrête l’enregistrement (≡ → Enregistrer) pour la reprendre.", 7000) }
            } else go()
        }
    }

    /* ---------- télécommande ---------- */
    private var numBuf = ""
    private val numCommit = Runnable {
        numEntry.visibility = View.GONE
        val c = app.data.live.firstOrNull { it.num.toString() == numBuf }
        numBuf = ""
        if (c != null) play(c) else act.toast("Aucune chaîne à ce numéro")
    }

    fun onKey(e: KeyEvent): Boolean {
        if (overlay.visibility == View.VISIBLE) {
            if (e.keyCode == KeyEvent.KEYCODE_MENU) {
                grid.selectedChannel()?.let { c -> val on = app.toggleFav("live", c.id); act.toast(if (on) "★ ${c.name} ajouté aux favoris" else "${c.name} retiré des favoris"); grid.invalidate(); showPreview(c, null) }
                return true
            }
            return false
        }
        if (info.visibility == View.VISIBLE) {
            if (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { info.visibility = View.GONE; if (infoFromGuide) showOverlay() else requestFocus(); infoFromGuide = false; return true }
            return false
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { zap(-1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { zap(1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (status.visibility == View.VISIBLE && statusSpin.visibility == View.GONE) retryNow() else showOverlay()
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> { showOverlay(); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { showInfo(); return true }
            KeyEvent.KEYCODE_MENU -> { options(); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_LAST_CHANNEL -> { prev?.let { play(it) }; return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_INFO -> { showOsd(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { val x = act.player.exo; x.playWhenReady = !x.playWhenReady; return true }
            KeyEvent.KEYCODE_GUIDE -> { showOverlay(); return true }
        }
        if (e.keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
            numBuf += (e.keyCode - KeyEvent.KEYCODE_0).toString()
            numEntry.text = numBuf; numEntry.visibility = View.VISIBLE
            main.removeCallbacks(numCommit); main.postDelayed(numCommit, 1300)
            return true
        }
        return false
    }

    /**
     * Retour pendant le direct : revient à la liste des chaînes, dans la catégorie où t'étais,
     * sur la chaîne en cours. Un 2e Retour (depuis la liste) quitte le direct : renvoie false.
     */
    fun back(): Boolean {
        if (info.visibility == View.VISIBLE) { info.visibility = View.GONE; if (infoFromGuide) showOverlay() else requestFocus(); infoFromGuide = false; return true }
        if (catchup != null) { cur?.let { play(it) }; return true }
        if (overlay.visibility == View.VISIBLE) {
            overlay.visibility = View.GONE; topRightBox?.visibility = View.VISIBLE; status.scaleX = 1f; status.scaleY = 1f
            return false
        }
        showOverlay(); return true
    }

    init {
        isFocusable = true; isFocusableInTouchMode = true; descendantFocusability = FOCUS_AFTER_DESCENDANTS
        main.postDelayed(smartLoop, 3000)   // ici : smartLoop est déclaré plus haut que ce bloc
    }
}
