package xyz.flux.tv

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Affiche de film ou de série, qui grossit au focus. */
class PosterCard(val act: MainActivity) : FrameLayout(act) {
    val img = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    val title = act.text("", 11.5f, C.TX, true, 2).apply {
        setPadding(8.dp, 24.dp, 8.dp, 8.dp)
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, Color.argb(235, 8, 16, 31)))
    }
    val rate = act.text("", 10.5f, Color.rgb(255, 210, 122)).apply { background = rounded(Color.argb(190, 8, 16, 31), 8f.dp); setPadding(6.dp, 1.dp, 6.dp, 1.dp) }
    val fav = act.text("★", 14f, C.ACC)
    val bar = Bar(act)
    init {
        background = rounded(C.BG3, 14f.dp); clipToOutline = true
        foreground = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), rounded(Color.TRANSPARENT, 14f.dp, 3.dp, C.ACC))
            addState(intArrayOf(), rounded(Color.TRANSPARENT, 14f.dp, 1.dp, Color.argb(20, 255, 255, 255)))
        }
        addView(img, flp(MATCH, MATCH)); addView(title, flp(MATCH, WRAP, Gravity.BOTTOM))
        addView(rate, flp(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(6.dp, 6.dp, 0, 0) })
        addView(fav, flp(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(0, 4.dp, 8.dp, 0) })
        addView(bar, flp(MATCH, 3.dp, Gravity.BOTTOM))
        isFocusable = true; isClickable = true
        setOnFocusChangeListener { v, f -> v.animate().scaleX(if (f) 1.07f else 1f).scaleY(if (f) 1.07f else 1f).setDuration(120).start(); v.elevation = if (f) 8f else 0f }
        layoutParams = RecyclerView.LayoutParams(MATCH, 150.dp).apply { setMargins(6.dp, 8.dp, 6.dp, 8.dp) }
    }
    fun bind(name: String, logo: String, rating: Double, isFav: Boolean, progress: Float?) {
        title.text = name
        Images.load(logo, img, 240)
        rate.text = if (rating > 0) "%.1f".format(rating) else ""; rate.visibility = if (rating > 0) View.VISIBLE else View.GONE
        fav.visibility = if (isFav) View.VISIBLE else View.GONE
        bar.visibility = if (progress != null) View.VISIBLE else View.GONE; bar.value = progress ?: 0f
    }
}

/**
 * Films ou séries : colonne de gauche (chercher un titre, chercher une catégorie, liste des catégories),
 * grille d'affiches à droite avec le tri dans l'en-tête.
 */
class LibraryScreen(act: MainActivity, private val series: Boolean) : Screen(act) {
    private val app = act.app
    private var cat = "__all"; private var query = ""; private var catQuery = ""; private var sort = 0
    private val sortNames = listOf("Ajouts récents", "A → Z", "Mieux notés")
    private val cats = RecyclerView(act).apply { layoutManager = TvList(act); clipToPadding = false; setPadding(0, 4.dp, 0, 12.dp) }
    private val grid = RecyclerView(act).apply { layoutManager = TvList(act, 6); setPadding(6.dp, 2.dp, 6.dp, 20.dp); clipToPadding = false }
    private val header = act.text("", 20f, C.TX, true)
    private val count = act.text("", 12.5f, C.MUT)
    private val sortBtn: TextView
    private val titleSearch: android.widget.EditText
    private val catSearch: android.widget.EditText
    private lateinit var catAdapter: SimpleAdapter<Pair<String, String>>
    private lateinit var gridAdapter: SimpleAdapter<Any>

    init {
        val row = act.hbox().apply { gravity = Gravity.NO_GRAVITY; setPadding(32.dp, 12.dp, 22.dp, 0) }
        val left = act.vbox().apply { background = rounded(C.GLASS, 20f.dp, 1.dp, Color.argb(24, 255, 255, 255)); setPadding(10.dp, 12.dp, 10.dp, 0) }
        titleSearch = act.searchField(if (series) "🔍  Chercher une série" else "🔍  Chercher un film") { query = it; load(false) }
        catSearch = act.searchField("🔍  Chercher une catégorie") { catQuery = it; load(false) }
        left.addView(titleSearch, lp(MATCH, WRAP))
        left.addView(catSearch, lp(MATCH, WRAP).apply { topMargin = 8.dp })
        left.addView(act.text("CATÉGORIES", 11f, C.ACC, true).apply { letterSpacing = 0.08f; setPadding(8.dp, 14.dp, 0, 4.dp) })
        catAdapter = SimpleAdapter(emptyList(), { act.text("", 13.5f).apply {
            setPadding(14.dp, 9.dp, 10.dp, 9.dp); background = pillBg(16f.dp); setTextColor(pillText(C.MUT))
            isFocusable = true; layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { bottomMargin = 2.dp }
        } }, { v, c, _ ->
            val tv = v as TextView
            tv.text = c.second; tv.isSelected = c.first == cat
            tv.setOnClickListener { cat = c.first; load(); focusGrid() }
        })
        cats.adapter = catAdapter
        left.addView(cats, lp(MATCH, 0, 1f))
        row.addView(left, lp(230.dp, MATCH).apply { bottomMargin = 14.dp })
        val right = act.vbox()
        val h = act.hbox().apply { setPadding(16.dp, 2.dp, 4.dp, 6.dp) }
        h.addView(header); h.addView(count, lp(0, WRAP, 1f).apply { leftMargin = 12.dp })
        sortBtn = act.pill("", 12.5f) { act.pick("Trier par", sortNames, sort) { sort = it; load() } }.apply {
            background = pillBg(16f.dp, Color.argb(26, 255, 255, 255)); setPadding(14.dp, 6.dp, 14.dp, 6.dp)
        }
        h.addView(sortBtn)
        right.addView(h)
        right.addView(grid, lp(MATCH, 0, 1f))
        row.addView(right, lp(0, MATCH, 1f).apply { leftMargin = 12.dp })
        addView(row, flp(MATCH, MATCH))
        gridAdapter = SimpleAdapter(emptyList(), { PosterCard(act) }, { v, it, _ ->
            val card = v as PosterCard
            if (it is Movie) {
                val pr = app.store.getProgress(app.progKey(it.id))
                card.bind(it.name, it.logo, it.rating, app.fav("movie", it.id), pr?.let { p -> if (p.second > 0) p.first.toFloat() / p.second else null })
                card.setOnClickListener { _ -> movieDetail(act, it) }
            } else if (it is Series) {
                card.bind(it.name, it.logo, it.rating, app.fav("series", it.id), null)
                card.setOnClickListener { _ -> seriesDetail(act, it) }
            }
        })
        grid.adapter = gridAdapter
    }

    override fun onShow() { load() }
    override fun refresh() { if (isShown) load() }
    override fun focusFirst() { focusGrid() }
    private fun focusGrid() { grid.post { (grid.getChildAt(0) ?: titleSearch).requestFocus() } }

    private fun load(updateGrid: Boolean = true) {
        val type = if (series) "series" else "movie"
        val all: List<Any> = if (series) app.data.series else app.data.movies
        val groups = LinkedHashMap<String, Int>()
        for (x in all) { val g = if (x is Movie) x.group else (x as Series).group; groups[g] = (groups[g] ?: 0) + 1 }
        if (!cat.startsWith("__") && !groups.containsKey(cat)) cat = "__all"   // catégorie disparue
        val c = ArrayList<Pair<String, String>>()
        if (catQuery.isEmpty()) {
            if (!series && app.store.hasProgressPrefix("${app.profile?.id}:v")) c.add(Pair("__resume", "▶  Reprendre"))
            c.add(Pair("__fav", "★  Favoris"))
            c.add(Pair("__all", "Tout  ·  ${all.size}"))
        }
        val cq = catQuery.plain()
        groups.forEach { (g, n) -> if (cq.isEmpty() || g.plain().contains(cq)) c.add(Pair(g, "$g  ·  $n")) }
        if (c.isEmpty()) c.add(Pair(cat, "Aucune catégorie pour « $catQuery »"))
        catAdapter.refreshWith(c)
        sortBtn.text = "⇅  ${sortNames[sort]}"

        var list = all.filter { x ->
            val id = if (x is Movie) x.id else (x as Series).id
            val g = if (x is Movie) x.group else (x as Series).group
            when (cat) {
                "__all" -> true
                "__fav" -> app.fav(type, id)
                "__resume" -> app.store.getProgress(app.progKey(id)) != null
                else -> g == cat
            }
        }
        if (query.isNotEmpty()) { val q = query.plain(); list = list.filter { (if (it is Movie) it.name else (it as Series).name).plain().contains(q) } }
        fun name(x: Any) = if (x is Movie) x.name else (x as Series).name
        fun rating(x: Any) = if (x is Movie) x.rating else (x as Series).rating
        fun added(x: Any) = if (x is Movie) x.added else (x as Series).added
        list = when (sort) { 1 -> list.sortedBy { name(it).lowercase() }; 2 -> list.sortedByDescending { rating(it) }; else -> list.sortedByDescending { added(it) } }
        header.text = when (cat) { "__all" -> if (series) "Séries" else "Films"; "__fav" -> "Favoris"; "__resume" -> "Reprendre"; else -> cat }
        count.text = if (all.isEmpty() && app.loadingVod) "Chargement… (la télé marche déjà pendant ce temps)"
            else (if (query.isNotEmpty()) "« $query » · " else "") + "${list.size} titre${if (list.size > 1) "s" else ""}"
        gridAdapter.refreshWith(list)
    }
}

/* ---------------- fiches détaillées ---------------- */

private fun detailFrame(act: MainActivity, logo: String, build: (LinearLayout) -> Unit): View {
    val c = act.card().apply { setPadding(30.dp, 26.dp, 30.dp, 26.dp) }
    val row = act.hbox().apply { gravity = Gravity.TOP }
    if (logo.isNotEmpty()) {
        val iv = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = rounded(C.BG3, 10f.dp); clipToOutline = true }
        Images.load(logo, iv, 400)
        row.addView(iv, lp(170.dp, 250.dp).apply { rightMargin = 26.dp })
    }
    val col = act.vbox()
    build(col)
    row.addView(col, lp(0, WRAP, 1f))
    c.addView(row)
    return ScrollView(act).apply { addView(c); isFocusable = false }
}

fun movieDetail(act: MainActivity, m: Movie) {
    val app = act.app
    val info = act.vbox()
    val btns = act.hbox()
    val sheet = detailFrame(act, m.logo) { col ->
        col.addView(act.text(m.name, 24f, C.TX, true, 2))
        col.addView(info)
        col.addView(btns, lp(WRAP, WRAP).apply { topMargin = 20.dp })
    }
    fun fill(o: org.json.JSONObject?) {
        info.removeAllViews()
        val meta = listOf(o?.optString("releasedate") ?: "", o?.optString("genre") ?: "", o?.optString("duration") ?: "", if (m.rating > 0) "★ %.1f".format(m.rating) else "").filter { it.isNotEmpty() && it != "null" }
        info.addView(act.text(meta.joinToString(" · "), 14f, C.MUT).apply { setPadding(0, 6.dp, 0, 10.dp) })
        (o?.optString("plot") ?: o?.optString("description"))?.takeIf { it.isNotEmpty() && it != "null" }?.let { info.addView(act.text(it, 15f, Color.rgb(192, 198, 210), false, 8)) }
        o?.optString("cast")?.takeIf { it.isNotEmpty() && it != "null" }?.let { info.addView(act.text("Avec $it", 13f, C.MUT, false, 2).apply { setPadding(0, 8.dp, 0, 0) }) }
    }
    fill(null)
    val pr = app.store.getProgress(app.progKey(m.id))
    val vod = Vod(m.id, m.name, m.url)
    val first = if (pr != null) act.button("▶  Reprendre à ${Fmt.dur(pr.first / 1000)}", true) { act.playVod(vod, true) } else act.button("▶  Regarder", true) { act.playVod(vod, false) }
    btns.addView(first)
    if (pr != null) btns.addView(act.button("Depuis le début") { act.playVod(vod, false) }, lp(WRAP, WRAP).apply { leftMargin = 10.dp })
    lateinit var favB: TextView
    favB = act.button(if (app.fav("movie", m.id)) "★  Retirer des favoris" else "☆  Ajouter aux favoris") {
        favB.text = if (app.toggleFav("movie", m.id)) "★  Retirer des favoris" else "☆  Ajouter aux favoris"
    }
    btns.addView(favB, lp(WRAP, WRAP).apply { leftMargin = 10.dp })
    act.openSheet(sheet, 860.dp)
    first.post { first.requestFocus() }
    if (m.vodId > 0 && app.profile?.type == "xtream") act.scope.launch {
        val o = withContext(Dispatchers.IO) { Xtream.vodInfo(app.profile!!, m) }
        if (sheet.isAttachedToWindow) fill(o)
    }
}

fun seriesDetail(act: MainActivity, s: Series) {
    val app = act.app
    act.showLoading("Chargement de la série…", cancellable = true)
    act.scope.launch {
        var plot = s.plot; var genre = ""
        if (s.seriesId > 0 && app.profile?.type == "xtream") {
            try {
                val (info, eps) = withContext(Dispatchers.IO) { Xtream.seriesInfo(app.profile!!, s) }
                s.episodes.clear(); s.episodes.addAll(eps)
                plot = info.optString("plot").takeIf { it.isNotEmpty() && it != "null" } ?: plot
                genre = info.optString("genre").takeIf { it != "null" } ?: ""
            } catch (e: Exception) { if (act.loadingVisible()) { act.hideLoading(); act.toast("Impossible de charger la série : ${e.message}") }; return@launch }
        } else s.episodes.sortWith(compareBy({ it.season }, { it.episode }))
        if (!act.loadingVisible()) return@launch     // annulé avec Retour
        act.hideLoading()
        val seasons = s.episodes.map { it.season }.distinct()
        val last = app.store.getString(app.progKey("last:${s.id}"))
        val lastEp = last?.substringBefore('|')?.let { id -> s.episodes.firstOrNull { it.id == id } }
        val epList = RecyclerView(act).apply { layoutManager = TvList(act); isNestedScrollingEnabled = false }
        val seasonRow = act.hbox()
        val c = act.card().apply { setPadding(30.dp, 24.dp, 30.dp, 20.dp) }
        val head = act.hbox().apply { gravity = Gravity.TOP }
        if (s.logo.isNotEmpty()) {
            val iv = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = rounded(C.BG3, 10f.dp); clipToOutline = true }
            Images.load(s.logo, iv, 300); head.addView(iv, lp(120.dp, 176.dp).apply { rightMargin = 22.dp })
        }
        val col = act.vbox()
        col.addView(act.text(s.name, 23f, C.TX, true, 2))
        col.addView(act.text(listOf(genre, if (s.rating > 0) "★ %.1f".format(s.rating) else "", "${s.episodes.size} épisodes").filter { it.isNotEmpty() }.joinToString(" · "), 13f, C.MUT).apply { setPadding(0, 5.dp, 0, 8.dp) })
        if (plot.isNotEmpty()) col.addView(act.text(plot, 14f, Color.rgb(192, 198, 210), false, 4))
        val btns = act.hbox()
        fun vodOf(e: Episode) = Vod(e.id, "${s.name} · S${e.season}E${e.episode} ${e.name}", e.url, s, e)
        val firstBtn = when {
            lastEp != null -> act.button("▶  Continuer : S${lastEp.season}E${lastEp.episode}", true) { act.playVod(vodOf(lastEp), true) }
            s.episodes.isNotEmpty() -> act.button("▶  Premier épisode", true) { act.playVod(vodOf(s.episodes[0]), false) }
            else -> null
        }
        firstBtn?.let { btns.addView(it) }
        lateinit var favB: TextView
        favB = act.button(if (app.fav("series", s.id)) "★  Retirer des favoris" else "☆  Ajouter aux favoris") {
            favB.text = if (app.toggleFav("series", s.id)) "★  Retirer des favoris" else "☆  Ajouter aux favoris"
        }
        btns.addView(favB, lp(WRAP, WRAP).apply { leftMargin = 10.dp })
        col.addView(btns, lp(WRAP, WRAP).apply { topMargin = 14.dp })
        head.addView(col, lp(0, WRAP, 1f))
        c.addView(head)
        // beaucoup de saisons : la rangée défile au lieu d'être coupée
        c.addView(android.widget.HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(seasonRow) }, lp(MATCH, WRAP).apply { topMargin = 18.dp; bottomMargin = 8.dp })
        c.addView(epList, lp(MATCH, WRAP))

        fun showSeason(season: Int) {
            for (i in 0 until seasonRow.childCount) seasonRow.getChildAt(i).isSelected = seasons.getOrNull(i) == season
            val eps = s.episodes.filter { it.season == season }
            epList.adapter = SimpleAdapter(eps, { act.hbox().apply {
                setPadding(12.dp, 10.dp, 12.dp, 10.dp); background = focusBg(); isFocusable = true; layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
            } }, { v, e, _ ->
                val r = v as LinearLayout; r.removeAllViews()
                r.addView(act.text(e.episode.toString(), 16f, C.ACC2, true).apply { gravity = Gravity.CENTER }, lp(36.dp, WRAP))
                val cc = act.vbox()
                cc.addView(act.text(e.name.ifEmpty { "Épisode ${e.episode}" }, 15f, C.TX, true))
                if (e.plot.isNotEmpty()) cc.addView(act.text(e.plot, 12.5f, C.MUT, false, 2))
                val pr = app.store.getProgress(app.progKey(e.id))
                if (pr != null && pr.second > 0) cc.addView(Bar(act).apply { value = pr.first.toFloat() / pr.second }, lp(MATCH, 3.dp).apply { topMargin = 5.dp })
                r.addView(cc, lp(0, WRAP, 1f))
                r.addView(act.text(e.duration, 12f, C.MUT), lp(WRAP, WRAP).apply { leftMargin = 10.dp })
                r.setOnClickListener { act.playVod(vodOf(e), pr != null) }
            })
        }
        seasons.forEach { se ->
            val b = act.pill("Saison $se", 14f) { showSeason(se) }.apply { background = pillBg(20f.dp, Color.argb(30, 255, 255, 255)) }
            seasonRow.addView(b, lp(WRAP, WRAP).apply { rightMargin = 8.dp })
        }
        showSeason(lastEp?.season ?: seasons.firstOrNull() ?: 1)
        if (s.episodes.isEmpty()) c.addView(act.text("Aucun épisode trouvé.", 14f, C.MUT))
        val sc = ScrollView(act).apply { addView(c) }
        act.openSheet(sc, 900.dp)
        (firstBtn ?: favB).post { (firstBtn ?: favB).requestFocus() }
    }
}
