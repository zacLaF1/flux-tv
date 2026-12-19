package xyz.flux.tv

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/** Rangée générique : titre, sous-titre, texte à droite. */
fun MainActivity.row(title: String, sub: String = "", right: String = "", titleColor: Int = C.TX, onClick: (() -> Unit)?): LinearLayout = hbox().apply {
    setPadding(20.dp, 14.dp, 20.dp, 14.dp)
    val col = vbox()
    col.addView(text(title, 15.5f, titleColor, true, 2))
    if (sub.isNotEmpty()) col.addView(text(sub, 12.5f, C.MUT, false, 2).apply { setPadding(0, 3.dp, 0, 0) })
    addView(col, lp(0, WRAP, 1f))
    if (right.isNotEmpty()) addView(text(right, 14f, C.TX, true).apply {
        background = rounded(Color.argb(30, 255, 255, 255), 16f.dp); setPadding(14.dp, 6.dp, 14.dp, 6.dp)
    }, lp(WRAP, WRAP).apply { leftMargin = 12.dp })
    if (onClick != null) { background = focusBg(C.CHIP, 16f.dp); isFocusable = true; isClickable = true; setOnClickListener { onClick() } }
    else background = rounded(C.CHIP, 16f.dp)
}
fun MainActivity.section(t: String) = text(t, 12.5f, C.ACC, true).apply { setPadding(6.dp, 24.dp, 0, 10.dp); letterSpacing = 0.08f }

abstract class ListScreen(act: MainActivity, private val title: String) : Screen(act) {
    protected val body = act.vbox().apply { setPadding(32.dp, 14.dp, 32.dp, 24.dp) }
    protected val scroll = ScrollView(act).apply { addView(body); isFillViewport = true }
    init { addView(scroll, flp(MATCH, MATCH)) }
    protected fun add(v: View) { body.addView(v, lp(MATCH, WRAP).apply { bottomMargin = 6.dp }) }
    protected fun header(sub: String = "") {
        body.removeAllViews()
        body.addView(act.text(title, 24f, C.TX, true))
        if (sub.isNotEmpty()) body.addView(act.text(sub, 13.5f, C.MUT, false, 3).apply { setPadding(0, 6.dp, 0, 0) })
    }
    override fun focusFirst() { post { (0 until body.childCount).map { body.getChildAt(it) }.firstOrNull { it.isFocusable }?.requestFocus() ?: act.focusRail() } }
}

class FavoritesScreen(act: MainActivity) : ListScreen(act, "Favoris") {
    private val app = act.app
    override fun onShow() { keepPlace(body, scroll) { build() } }
    override fun refresh() { if (isShown) keepPlace(body, scroll) { build() } }
    private fun build() {
        header("≡ Menu sur un élément : le retirer des favoris")
        val live = app.data.live.filter { app.fav("live", it.id) }
        val mv = app.data.movies.filter { app.fav("movie", it.id) }
        val se = app.data.series.filter { app.fav("series", it.id) }
        body.addView(act.section("CHAÎNES (${live.size})"))
        if (live.isEmpty()) add(act.row("Aucune chaîne favorite", "En direct, appuie sur ≡ Menu → Ajouter aux favoris.", onClick = null))
        live.forEach { c -> add(act.row(c.name, act.app.epg.nowNext(c).first?.title ?: c.group, "▶") { act.openLive(c) }.also { it.tag = "live:${c.id}" }) }
        body.addView(act.section("FILMS (${mv.size})"))
        mv.forEach { m -> add(act.row(m.name, m.group) { movieDetail(act, m) }.also { it.tag = "movie:${m.id}" }) }
        body.addView(act.section("SÉRIES (${se.size})"))
        se.forEach { s -> add(act.row(s.name, s.group) { seriesDetail(act, s) }.also { it.tag = "series:${s.id}" }) }
    }
    override fun onKey(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_MENU) return false
        val t = (findFocus()?.tag as? String) ?: return true
        val (type, id) = t.split(':', limit = 2)
        // on reste à la même place : la manette passe sur l'élément voisin
        act.confirm("Retirer des favoris?", "Retirer") { app.toggleFav(type, id); keepPlace(body, scroll) { build() } }
        return true
    }
}

class RecordingsScreen(act: MainActivity) : ListScreen(act, "Enregistrements") {
    private val app = act.app
    override fun onShow() { keepPlace(body, scroll) { build() } }
    override fun refresh() { if (isShown) keepPlace(body, scroll) { build() } }
    private fun build() {
        val focusedTag = findFocus()?.tag
        val rec = app.recorder
        header("Fichiers gardés sur la Fire Stick. ≡ Menu sur un fichier : le supprimer.")
        if (rec.active.isNotEmpty()) {
            body.addView(act.section("EN COURS"))
            rec.active.values.forEach { r ->
                add(act.row("● ${r.name}", "${Fmt.dur((System.currentTimeMillis() - r.started) / 1000)} · ${Fmt.size(r.bytes)}" + (r.until?.let { " · fin à ${Fmt.time(it)}" } ?: ""), "Arrêter", C.RED) {
                    act.confirm("Arrêter l’enregistrement de ${r.name}?", "Arrêter") { rec.stop(r.id) }
                }.also { it.tag = "active:${r.id}" })
            }
        }
        if (rec.scheduled.isNotEmpty()) {
            body.addView(act.section("PROGRAMMÉS"))
            rec.scheduled.toList().forEach { s ->
                add(act.row(s.prog.title, "${s.channel.name} · ${Fmt.day(s.prog.start)} ${Fmt.time(s.prog.start)}", "Annuler") {
                    act.confirm("Annuler l’enregistrement programmé?", "Annuler l’enregistrement") { rec.unschedule(s); keepPlace(body, scroll) { build() } }
                })
            }
        }
        body.addView(act.section("FICHIERS"))
        val files = rec.files()
        if (files.isEmpty()) add(act.row("Rien encore", "En direct : ≡ Menu → Enregistrer. Dans le guide : OK sur une émission à venir.", onClick = null))
        files.forEach { f ->
            add(act.row(f.nameWithoutExtension, "${Fmt.stamp(f.lastModified())} · ${Fmt.size(f.length())}", "▶") {
                act.playVod(Vod("file", f.nameWithoutExtension, Uri.fromFile(f).toString()), false)
            }.also { it.tag = "file:${f.absolutePath}" })
        }
        if (focusedTag != null) post { (0 until body.childCount).map { body.getChildAt(it) }.firstOrNull { it.tag == focusedTag }?.requestFocus() }
    }
    override fun onKey(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_MENU) return false
        val t = (findFocus()?.tag as? String) ?: return true
        if (t.startsWith("file:")) {
            val f = File(t.removePrefix("file:"))
            act.confirm("Supprimer « ${f.nameWithoutExtension} » pour de bon?", "Supprimer") { f.delete(); keepPlace(body, scroll) { build() } }
        }
        return true
    }
}

class SettingsScreen(act: MainActivity) : Screen(act) {
    private val app = act.app
    private val sections = listOf("lists" to "Mes listes", "content" to "Mise à jour du contenu", "keep" to "Catégories à garder", "play" to "Lecture et qualité",
        "alerts" to "Alertes", "remote" to "Télécommande", "version" to "Version et cache")
    private var sel = "lists"
    private val nav = act.vbox().apply { background = rounded(C.GLASS, 20f.dp, 1.dp, Color.argb(24, 255, 255, 255)); setPadding(8.dp, 12.dp, 8.dp, 12.dp) }
    private val navItems = HashMap<String, TextView>()
    private val body = act.vbox().apply { setPadding(4.dp, 0, 32.dp, 24.dp) }
    private val scroll = ScrollView(act).apply { addView(body); isFillViewport = true }

    init {
        val wrap = act.hbox().apply { gravity = Gravity.NO_GRAVITY; setPadding(32.dp, 12.dp, 0, 18.dp) }
        val left = act.vbox()
        left.addView(act.text("Réglages", 24f, C.TX, true).apply { setPadding(4.dp, 0, 0, 10.dp) })
        for ((k, label) in sections) {
            val b = act.pill(label, 13.5f) { selectSection(k, true) }.apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START; setPadding(14.dp, 10.dp, 14.dp, 10.dp)
                background = pillBg(18f.dp)
                // pendant qu'une page se refait, la manette peut passer ici une fraction de seconde : on l'ignore
                setOnFocusChangeListener { _, f -> if (f && sel != k && !rebuilding) selectSection(k, false) }
            }
            navItems[k] = b
            nav.addView(b, lp(MATCH, WRAP).apply { bottomMargin = 4.dp })
        }
        left.addView(nav, lp(MATCH, WRAP))
        wrap.addView(left, lp(220.dp, MATCH))
        wrap.addView(scroll, lp(0, MATCH, 1f).apply { leftMargin = 20.dp })
        addView(wrap, flp(MATCH, MATCH))
    }

    private fun selectSection(k: String, enter: Boolean) {
        sel = k; build(keepPlace = false)
        if (enter) post { (0 until body.childCount).map { body.getChildAt(it) }.firstOrNull { it.isFocusable }?.requestFocus() }
    }

    override fun onShow() { build() }
    override fun refresh() { if (isShown) build() }
    override fun focusFirst() { post { navItems[sel]?.requestFocus() } }

    /** ← depuis le contenu : revient sur la section en cours (sinon on changerait de section sans le vouloir). */
    override fun focusSearch(focused: View?, direction: Int): View? {
        if (direction == View.FOCUS_LEFT && focused != null && isInside(focused, body)) return navItems[sel]
        return super.focusSearch(focused, direction)
    }
    private fun isInside(v: View, parent: View): Boolean {
        var p: android.view.ViewParent? = v.parent
        while (p != null) { if (p === parent) return true; p = p.parent }
        return false
    }
    private fun cycle(cur: Int, values: List<Int>) = values[(values.indexOf(cur) + 1) % values.size]
    private fun add(v: View) { body.addView(v, lp(MATCH, WRAP).apply { bottomMargin = 8.dp }) }

    // position dans la page : quand un réglage change, la page se refait mais on reste exactement au même endroit
    private var placeIdx = -1; private var placeScroll = 0

    /** Remet la manette sur la rangée où on était (après une fenêtre ou un chargement). */
    fun restorePlace() {
        val v = body.getChildAt(placeIdx)
        if (v != null && v.isFocusable) { v.requestFocus(); scroll.post { scroll.scrollTo(0, placeScroll) } } else focusFirst()
    }

    private var rebuilding = false

    private fun build(keepPlace: Boolean = true) {
        navItems.forEach { (k, v) -> v.isSelected = k == sel }
        val focused = act.currentFocus
        val idx = (0 until body.childCount).firstOrNull { i -> val c = body.getChildAt(i); c === focused || (focused != null && isInside(focused, c)) } ?: -1
        if (keepPlace) { if (idx >= 0) placeIdx = idx; placeScroll = scroll.scrollY } else { placeIdx = -1; placeScroll = 0 }
        rebuilding = true
        // BUG corrigé : en retirant la rangée qui avait la manette, Android la donnait au menu de gauche
        // (« Mes listes »), qui changeait alors de section. On garde la manette sur la page pendant qu'elle se refait.
        val hold = keepPlace && idx >= 0
        if (hold) { body.isFocusable = true; body.requestFocus() }
        body.removeAllViews()
        body.addView(act.text(sections.first { it.first == sel }.second, 18f, C.TX, true).apply { setPadding(6.dp, 44.dp, 0, 10.dp) })
        when (sel) {
            "lists" -> sec_lists(); "content" -> sec_content(); "keep" -> sec_keep(); "play" -> sec_play()
            "alerts" -> sec_alerts(); "remote" -> sec_remote(); else -> sec_version()
        }
        // tag automatique (numéro de rangée) pour retrouver la même rangée après la reconstruction
        for (i in 0 until body.childCount) { val c = body.getChildAt(i); if (c.tag == null) c.tag = "rang-$i" }
        if (keepPlace) {
            val y = placeScroll
            if (hold) {
                // tout de suite (pas plus tard) : la manette ne quitte jamais la page
                val target = body.getChildAt(idx)?.takeIf { it.isFocusable }
                    ?: (idx downTo 0).asSequence().mapNotNull { body.getChildAt(it) }.firstOrNull { it.isFocusable }
                if (target != null) target.requestFocus() else navItems[sel]?.requestFocus()
                body.isFocusable = false
            }
            scroll.scrollTo(0, y); scroll.post { scroll.scrollTo(0, y) }
        } else scroll.scrollTo(0, 0)
        rebuilding = false
    }

    private fun sec_lists() {
        val st = app.store
        st.profiles.forEach { p ->
            val active = p.id == app.profile?.id
            add(act.row(p.name + if (active) "   ● active" else "", if (p.type == "xtream") "Xtream · ${p.server}" else "M3U · " + (android.net.Uri.parse(p.url).host ?: "lien privé") + "  (lien complet caché)") {
                val opts = arrayListOf(if (active) "↻  Mettre à jour la liste et le guide" else "▶  Utiliser cette liste", "✕  Supprimer")
                act.pick(p.name, opts) { i ->
                    if (i == 0) act.loadProfile(p, active, openTv = false)
                    else act.confirm("Retirer « ${p.name} »?", "Retirer") {
                        st.profiles.remove(p); st.saveProfiles(); app.repo.clearProfile(p)
                        if (active) { app.profile = null; app.data = Playlist.EMPTY; st.profiles.firstOrNull()?.let { act.loadProfile(it, openTv = false) } }
                        build()
                    }
                }
            })
        }
        add(act.row("+  Ajouter un abonnement", "Xtream Codes ou lien M3U", titleColor = C.ACC) { act.addProfileSheet() })
    }
    private fun sec_content() {
        val st = app.store
        val p0 = app.profile
        val choices = listOf(0, 1, 3, 7, 14, 30)
        fun label(d: Int) = when (d) { 0 -> "Jamais"; 1 -> "Chaque jour"; else -> "Aux $d jours" }
        for ((sec, name) in listOf("live" to "Télé en direct", "vod" to "Films", "series" to "Séries")) {
            val last = p0?.let { app.repo.lastUpdate(it, sec) }
            add(act.row(name, "Dernière mise à jour : " + (last?.let { Fmt.stamp(it) } ?: "jamais") + "   ·   OK pour changer", label(st.refreshDays(sec))) {
                val opts = arrayListOf("Jamais  (seulement quand je le demande)", "Chaque jour", "Aux 3 jours", "Aux 7 jours", "Aux 14 jours", "Aux 30 jours")
                act.pick("Mise à jour automatique : $name", opts, choices.indexOf(st.refreshDays(sec)).coerceAtLeast(0)) { st.setRefreshDays(sec, choices[it]); build(); focusTag("ref-$sec") }
            }.also { it.tag = "ref-$sec" })
        }
        if (p0 != null) add(act.row("↻  Mettre à jour maintenant", "Choisis quoi : tout, les chaînes, les films ou les séries", titleColor = C.ACC) {
            act.pick("Mettre à jour maintenant", listOf("Tout le contenu (et le guide)", "Télé en direct (et le guide)", "Films", "Séries")) { i ->
                when (i) { 0 -> act.loadProfile(p0, true, openTv = false); 1 -> act.loadProfile(p0, false, "live", openTv = false); 2 -> act.loadProfile(p0, false, "vod", openTv = false); else -> act.loadProfile(p0, false, "series", openTv = false) }
            }
        })
        if (p0?.type == "m3u") add(act.row("Note pour les listes M3U", "Un lien M3U contient tout en un seul fichier : il se met à jour selon l’intervalle le plus court des trois.", onClick = null))
        app.data.account?.let { a ->
            add(act.row("Compte : ${a.status}", "Expire : ${a.exp?.let { Fmt.date(it) } ?: "jamais"} · Connexions : ${a.active}/${a.maxConn}", onClick = null))
        }
    }
    private fun sec_keep() {
        val p = app.profile
        if (p == null) { add(act.row("Aucune liste", "Ajoute d’abord un abonnement dans « Mes listes ».", onClick = null)); return }
        add(act.row("À quoi ça sert", "Coche seulement les catégories que tu regardes. Les autres disparaissent partout : liste plus petite, guide plus léger, " +
            "Flux plus rapide et plus fluide. Rien n’est supprimé : tu peux tout recocher n’importe quand.", onClick = null))
        for ((sec, name) in listOf("live" to "Télé en direct", "vod" to "Films", "series" to "Séries")) {
            val k = app.store.keepCats(p.id, sec)
            add(act.row(name, if (k.isEmpty()) "Toutes les catégories sont gardées" else k.sorted().take(4).joinToString(", ") + if (k.size > 4) "…" else "",
                if (k.isEmpty()) "Toutes" else "${k.size} gardée${if (k.size > 1) "s" else ""}") { keepSheet(p, sec, name) }.also { it.tag = "keep-$sec" })
        }
    }

    /** Fenêtre pour cocher les catégories à garder d'une section. */
    private fun keepSheet(p: Profile, sec: String, name: String) {
        act.showLoading("Lecture des catégories…", cancellable = true)
        act.scope.launch {
            val groups = try { withContext(Dispatchers.IO) { app.repo.allGroups(p, sec) } } catch (e: Exception) { emptyList() }
            if (!act.loadingVisible()) return@launch
            act.hideLoading()
            if (groups.isEmpty()) { act.toast("Aucune catégorie pour l’instant : la liste n’est pas encore chargée."); return@launch }
            val all = groups.map { it.first }
            val chosen = HashSet(app.store.keepCats(p.id, sec).ifEmpty { all.toSet() }.filter { it in all })
            var q = ""
            val c = act.card()
            c.addView(act.text("Catégories à garder : $name", 18f, C.TX, true))
            val countTxt = act.text("", 12.5f, C.MUT).apply { setPadding(0, 4.dp, 0, 8.dp) }
            c.addView(countTxt)
            val rv = RecyclerView(act).apply { layoutManager = TvList(act) }
            lateinit var adapter: SimpleAdapter<Pair<String, Int>>
            fun shown() = if (q.isEmpty()) groups else groups.filter { it.first.plain().contains(q.plain()) }
            fun count() { countTxt.text = "${chosen.size} sur ${all.size} cochées" + if (q.isNotEmpty()) "  ·  ${shown().size} affichées" else "" }
            fun update() { count(); adapter.update(shown()) }
            // case à cocher dessinée (carré arrondi, bleu avec ✓ quand cochée) + nom + nombre de chaînes
            fun paint(v: LinearLayout, g: Pair<String, Int>) {
                val on = g.first in chosen
                val box = v.getChildAt(0) as TextView; val label = v.getChildAt(1) as TextView
                box.text = if (on) "✓" else ""
                box.background = if (on) rounded(C.ACC, 5f.dp) else rounded(Color.TRANSPARENT, 5f.dp, 2.dp, Color.rgb(127, 147, 173))
                label.text = "${g.first}   ·  ${g.second}"
                label.setTextColor(if (on) C.TX else C.MUT)
            }
            adapter = SimpleAdapter(emptyList(), { act.hbox().apply {
                setPadding(14.dp, 9.dp, 14.dp, 9.dp); background = focusBg(); isFocusable = true
                layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
                addView(act.text("", 12f, C.DARK, true).apply { gravity = Gravity.CENTER }, lp(20.dp, 20.dp).apply { rightMargin = 12.dp })
                addView(act.text("", 14f, C.TX, true), lp(0, WRAP, 1f))
            } }, { v, g, _ ->
                paint(v as LinearLayout, g)
                // on change juste cette rangée : la manette reste dessus
                v.setOnClickListener { if (!chosen.remove(g.first)) chosen.add(g.first); paint(v, g); count() }
            })
            rv.adapter = adapter
            val search = act.searchField("🔍  Chercher une catégorie") { q = it; update() }
            c.addView(search, lp(MATCH, WRAP).apply { bottomMargin = 8.dp })
            val btns = act.hbox().apply { setPadding(0, 0, 0, 10.dp) }
            val save = act.button("Enregistrer", true) {
                if (chosen.isEmpty()) { act.toast("Coche au moins une catégorie"); return@button }
                val keep = if (chosen.size == all.size) emptySet() else chosen.toSet()
                val changed = keep != app.store.keepCats(p.id, sec)
                app.store.setKeepCats(p.id, sec, keep)
                act.closeSheet()
                if (changed) {
                    if (sec == "live") app.repo.dropEpg(p)     // le guide sera refait avec seulement les chaînes gardées
                    act.loadProfile(p, openTv = false)
                }
                build(); focusTag("keep-$sec")
            }
            btns.addView(save)
            btns.addView(act.button("Tout cocher") { chosen.addAll(shown().map { it.first }); update() }, lp(WRAP, WRAP).apply { leftMargin = 8.dp })
            btns.addView(act.button("Tout décocher") { chosen.removeAll(shown().map { it.first }.toSet()); update() }, lp(WRAP, WRAP).apply { leftMargin = 8.dp })
            c.addView(btns)
            c.addView(rv, lp(MATCH, 230.dp))
            update()
            act.openSheet(c, 640.dp)
            rv.post { (rv.getChildAt(0) ?: search).requestFocus() }
        }
    }

    private fun sec_play() {
        val st = app.store
        add(act.row("Tampon du direct", "Plus haut = moins de coupures, mais plus de délai", "${st.bufferSec} s") {
            st.bufferSec = cycle(st.bufferSec, listOf(1, 2, 3, 5, 8, 12)); act.toast("Prend effet au prochain démarrage de Flux"); build(); focusTag("buf")
        }.also { it.tag = "buf" })
        add(act.row("Heures de guide à charger", "Plus = guide plus long, chargement plus lent", "${st.epgHours} h") {
            st.epgHours = cycle(st.epgHours, listOf(12, 24, 36, 48, 72, 168)); build(); focusTag("epg")
        }.also { it.tag = "epg" })
        add(act.row("Qualité intelligente", "Passe tout seul entre SD, HD, Full HD et 4K selon ta connexion, et essaie une autre version si une chaîne ne répond pas", if (st.smartQuality) "Oui" else "Non") {
            st.smartQuality = !st.smartQuality; build(); focusTag("smart")
        }.also { it.tag = "smart" })
        add(act.row("Économie de données", "Toujours la version la plus légère. Pour un Wi-Fi faible ou une connexion limitée", if (st.economy) "Oui" else "Non") {
            st.economy = !st.economy; act.applyImage(); build(); focusTag("eco")
        }.also { it.tag = "eco" })
        add(act.row("Format de l’image", "Ajuster, remplir l’écran ou zoom", listOf("Ajuster", "Remplir", "Zoom")[st.aspect.coerceIn(0, 2)]) { act.pickAspect { build() } })
        add(act.row("Qualité de la vidéo", "Pour les flux offerts en plusieurs qualités", if (st.maxHeight == 0) "Automatique" else "${st.maxHeight}p max") {
            val vals = listOf(0, 1080, 720, 480)
            act.pick("Qualité préférée", listOf("Automatique", "1080p max", "720p max", "480p max"), vals.indexOf(st.maxHeight).coerceAtLeast(0)) { st.maxHeight = vals[it]; act.applyImage(); build() }
        })
        add(act.row("User-Agent", "Seulement si ton fournisseur l’exige", st.userAgent.ifEmpty { "par défaut" }.take(24)) {
            act.input("User-Agent (vide = par défaut)", st.userAgent) { st.userAgent = it.trim(); build() }
        })
    }
    private fun sec_alerts() {
        val st = app.store
        add(act.row("Alerte de latence à partir de", "Le serveur est considéré lent au-delà de ce délai", "${st.latencyWarn} ms") {
            st.latencyWarn = cycle(st.latencyWarn, listOf(300, 500, 800, 1200, 2000, 3000)); build(); focusTag("lat")
        }.also { it.tag = "lat" })
        add(act.row("Notifications", "Internet coupé, serveur en panne, abonnement qui expire", if (st.notify) "Oui" else "Non") {
            st.notify = !st.notify; build(); focusTag("notif")
        }.also { it.tag = "notif" })
    }
    private fun sec_remote() {
        add(act.row("En direct", "↑ ↓ zapper  ·  OK ou ← guide des chaînes  ·  → infos et rattrapage  ·  ≡ options  ·  ⏪ chaîne précédente  ·  Retour : liste des chaînes (2e Retour : menu)", onClick = null))
        add(act.row("Guide", "OK sur une émission : regarder, rattrapage ou programmer  ·  ⏪ ⏩ : 3 heures", onClick = null))
        add(act.row("Films et séries", "⏩ +30 s  ·  ⏪ −10 s  ·  ← → ±10 s  ·  ≡ format et qualité  ·  la lecture reprend là où t’étais rendu", onClick = null))
    }
    private fun sec_version() {
        add(act.row("⟳  Vérifier les mises à jour", "Version installée : ${act.updater.installedName}", if (act.updater.available != null) "Nouvelle version!" else "") {
            if (act.updater.available != null) act.updater.ask() else act.updater.check(false)
        })
        add(act.row("Vider le cache", "Force le retéléchargement de la liste, du guide et des images") {
            app.repo.clear(); Images.dir?.listFiles()?.forEach { it.delete() }; act.toast("Cache vidé")
        })
    }
    private fun focusTag(t: String) { post { (0 until body.childCount).map { body.getChildAt(it) }.firstOrNull { it.tag == t }?.requestFocus() } }
}

/* ---------------- État de la connexion ---------------- */

class SparkView(val act: MainActivity) : View(act) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val h = act.app.health
        val pts = h.history.takeLast(40)
        p.style = Paint.Style.FILL; p.color = C.GLASS; c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 16f.dp, 16f.dp, p)
        p.textSize = 11f.dp; p.color = C.MUT
        if (pts.size < 2) { c.drawText("Les mesures s’affichent après quelques vérifications.", 12f.dp, height / 2f, p); return }
        val pad = 10f.dp; val w = width - 2 * pad; val hh = height - 2 * pad - 14f.dp
        val warn = act.app.store.latencyWarn
        val max = maxOf(300L, pts.maxOf { it.second ?: 0L }).toFloat() * 1.15f
        fun x(i: Int) = pad + i * w / (pts.size - 1)
        fun y(v: Float) = pad + hh - v / max * hh
        p.color = Color.argb(90, 255, 77, 94)
        pts.forEachIndexed { i, pt -> if (pt.second == null) c.drawRect(x(i) - 3f.dp, pad, x(i) + 3f.dp, pad + hh, p) }
        if (warn < max) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f.dp; p.color = C.ACC2; p.pathEffect = DashPathEffect(floatArrayOf(8f, 8f), 0f)
            c.drawLine(pad, y(warn.toFloat()), pad + w, y(warn.toFloat()), p); p.pathEffect = null
            p.style = Paint.Style.FILL; p.textAlign = Paint.Align.RIGHT; c.drawText("seuil $warn ms", pad + w, y(warn.toFloat()) - 4f.dp, p); p.textAlign = Paint.Align.LEFT
        }
        val path = Path(); var started = false
        pts.forEachIndexed { i, pt -> val v = pt.second; if (v == null) started = false else { if (!started) path.moveTo(x(i), y(v.toFloat())) else path.lineTo(x(i), y(v.toFloat())); started = true } }
        p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f.dp; p.color = C.OK; c.drawPath(path, p)
        p.style = Paint.Style.FILL; p.color = C.MUT
        c.drawText(Fmt.time(pts.first().first), pad, height - 6f.dp, p)
        p.textAlign = Paint.Align.RIGHT; c.drawText(Fmt.time(pts.last().first), pad + w, height - 6f.dp, p); p.textAlign = Paint.Align.LEFT
    }
}

class HealthSheet(val act: MainActivity, private val asScreen: Boolean = false) : ScrollView(act) {
    private var firstBuild = !asScreen
    private val body = if (asScreen) act.vbox().apply { setPadding(32.dp, 14.dp, 32.dp, 24.dp) } else act.card()
    init { addView(body); refresh(); isFocusable = false }

    private fun stat(title: String, ok: Boolean?, big: String, sub: String): View {
        val c = act.vbox().apply { background = rounded(C.GLASS, 18f.dp, 1.dp, Color.argb(24, 255, 255, 255)); setPadding(20.dp, 16.dp, 20.dp, 16.dp) }
        c.addView(act.text(title, 12f, C.MUT, true))
        c.addView(act.text((when (ok) { true -> "●  "; false -> "●  "; null -> "" }) + big, 19f, when (ok) { true -> C.OK; false -> C.RED; null -> C.TX }, true).apply { setPadding(0, 6.dp, 0, 4.dp) })
        c.addView(act.text(sub, 12f, C.MUT, false, 3))
        return c
    }

    /** Refait la page sans faire sauter la manette ni le défilement (ça arrive toutes les 2 secondes). */
    fun refresh() { keepPlace(body, this) { rebuild() } }
    private fun rebuild() {
        val h = act.app.health; val r = h.last; val st = h.lastStream; val a = r?.account ?: h.lastAccount
        val focusedTag = findFocus()?.tag
        body.removeAllViews()
        body.addView(act.text("État de la connexion", 24f, C.TX, true))
        body.addView(act.text("Dernière vérification : ${r?.let { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CANADA_FRENCH).format(java.util.Date(it.at)) } ?: "—"}", 12.5f, C.MUT).apply { setPadding(0, 4.dp, 0, 12.dp) })
        val g1 = act.hbox(); val g2 = act.hbox()
        g1.addView(stat("TON INTERNET", r?.internet != false, if (r?.internet == false) "Hors ligne" else "Connecté", if (r?.osOnline == false) "Réseau débranché" else ""), lp(0, WRAP, 1f))
        g1.addView(stat("SERVEUR IPTV", r?.serverOk, when { r == null -> "—"; r.serverOk == true -> "${r.serverMs} ms"; r.dnsError != null -> "Introuvable"; else -> "Ne répond pas" },
            if (r?.serverOk == true) "DNS ${r.dnsMs ?: "?"} ms · variation ±${r.jitter} ms · HTTP ${r.status}" else (r?.serverError ?: r?.dnsError ?: "")), lp(0, WRAP, 1f).apply { leftMargin = 10.dp })
        g2.addView(stat("CHAÎNE EN COURS", st?.let { it.active && it.playing }, if (st == null || !st.active) "Aucune" else if (st.kbps > 0) "%.1f Mb/s".format(st.kbps / 1000f) else "Chargement",
            if (st == null || !st.active) "" else "Tampon %.1f s · %d coupure(s) en 2 min · %d reconnexion(s) en 5 min\n%s%s images perdues : %d".format(st.buffer, st.stalls2m, st.reconnects5m,
                if (st.width > 0) "${st.width}×${st.height} · " else "", st.startMs?.let { "démarrée en %.1f s · ".format(it / 1000f) } ?: "", st.dropped)), lp(0, WRAP, 1f))
        g2.addView(stat("COMPTE", a?.let { it.status == "Active" }, a?.status ?: "—", if (a != null) "Expire : ${a.exp?.let { Fmt.date(it) } ?: "jamais"} · Connexions ${a.active}/${a.maxConn}" else "Disponible en mode Xtream"), lp(0, WRAP, 1f).apply { leftMargin = 10.dp })
        body.addView(g1, lp(MATCH, WRAP)); body.addView(g2, lp(MATCH, WRAP).apply { topMargin = 10.dp })
        val valid = h.history.mapNotNull { it.second }
        val loss = if (h.history.isEmpty()) 0 else h.history.count { it.second == null } * 100 / h.history.size
        body.addView(act.text("LATENCE DU SERVEUR" + if (valid.isNotEmpty()) "  ·  moyenne ${valid.sum() / valid.size} ms  ·  $loss % sans réponse" else "", 12f, C.MUT, true).apply { setPadding(0, 18.dp, 0, 8.dp) })
        body.addView(SparkView(act), lp(MATCH, 130.dp))
        val check = act.button("↻  Vérifier maintenant", true) { act.app.health.checkNow(); act.toast("Vérification…") }.apply { tag = "check" }
        body.addView(check, lp(WRAP, WRAP).apply { topMargin = 14.dp })
        body.addView(act.text("ALERTES ACTIVES", 12f, C.MUT, true).apply { setPadding(0, 18.dp, 0, 8.dp) })
        if (h.alerts.isEmpty()) body.addView(act.text("Aucun problème en ce moment.", 14f, C.OK))
        h.alerts.values.forEach { body.addView(alertRow(it), lp(MATCH, WRAP).apply { bottomMargin = 6.dp }) }
        body.addView(act.text("HISTORIQUE", 12f, C.MUT, true).apply { setPadding(0, 18.dp, 0, 8.dp) })
        if (h.log.isEmpty()) body.addView(act.text("Rien encore.", 14f, C.MUT))
        h.log.take(25).forEach { body.addView(alertRow(it), lp(MATCH, WRAP).apply { bottomMargin = 6.dp }) }
        // seulement à l'ouverture ou si on était déjà sur le bouton : sinon on volerait le focus (barre du haut) à chaque vérification
        if (focusedTag == "check" || (focusedTag == null && firstBuild)) check.post { check.requestFocus() }
        firstBuild = false
    }

    private fun alertRow(a: Alert): View {
        val color = when (a.level) { Health.BAD -> C.RED; Health.WARN -> C.WARN; Health.OK -> C.OK; else -> C.MUT }
        val r = act.hbox().apply { gravity = Gravity.NO_GRAVITY; isFocusable = true; setPadding(0, 0, 14.dp, 0) }
        r.addView(View(act).apply { setBackgroundColor(color) }, lp(4.dp, MATCH))
        val c = act.vbox().apply { setPadding(12.dp, 8.dp, 0, 8.dp) }
        c.addView(act.text(a.title, 14f, if (a.level == Health.OK) C.OK else C.TX, true))
        c.addView(act.text(a.msg, 12.5f, Color.rgb(185, 191, 204), false, 3))
        r.addView(c, lp(0, WRAP, 1f))
        r.addView(act.text(Fmt.time(a.at), 12f, C.MUT).apply { setPadding(0, 8.dp, 0, 0) })
        r.background = focusBg(C.CHIP, 14f.dp)
        return r
    }
}

/** « État de la connexion » en plein écran, ouvert par la pastille de la barre du haut. */
class HealthScreen(act: MainActivity) : Screen(act) {
    private val sheet = HealthSheet(act, true)
    init { addView(sheet, flp(MATCH, MATCH)) }
    override fun onShow() { sheet.refresh() }
    override fun refresh() { if (isShown) sheet.refresh() }
    override fun focusFirst() { post { sheet.findViewWithTag<View>("check")?.requestFocus() } }
}

/* ---------------- Multi-écran ---------------- */

class MultiView(val act: MainActivity) : FrameLayout(act) {
    private val app = act.app
    private val players = arrayOfNulls<FluxPlayer>(4)
    private val chans = arrayOfNulls<Channel>(4)
    private val slots = ArrayList<FrameLayout>()
    private val labels = ArrayList<TextView>()
    private val hints = ArrayList<TextView>()
    private val views = ArrayList<PlayerView>()
    fun setResize(m: Int) { views.forEach { it.resizeMode = m } }
    private var active = 0

    init {
        setBackgroundColor(C.BG)
        val grid = act.vbox().apply { setPadding(10.dp, 10.dp, 10.dp, 30.dp) }
        for (r in 0 until 2) {
            val row = act.hbox().apply { gravity = Gravity.NO_GRAVITY }
            for (cc in 0 until 2) {
                val i = r * 2 + cc
                val slot = FrameLayout(act).apply {
                    isFocusable = true; isClickable = true
                    background = rounded(Color.BLACK, 18f.dp)
                    clipToOutline = true
                    outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                    foreground = android.graphics.drawable.StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_focused), rounded(Color.TRANSPARENT, 18f.dp, 3.dp, C.ACC))
                        addState(intArrayOf(), rounded(Color.TRANSPARENT, 18f.dp, 1.dp, Color.argb(30, 255, 255, 255)))
                    }
                    setOnClickListener { pickFor(i) }
                    setOnFocusChangeListener { _, f -> if (f) setActive(i) }
                }
                val hint = act.text("+ Choisir une chaîne (OK)", 16f, C.MUT).apply { gravity = Gravity.CENTER }
                val label = act.text("", 13f, C.TX, true).apply { background = rounded(Color.argb(190, 14, 24, 42), 14f.dp); setPadding(12.dp, 5.dp, 12.dp, 5.dp); visibility = View.GONE }
                slot.addView(hint, flp(MATCH, MATCH))
                slot.addView(label, flp(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(10.dp, 10.dp, 0, 0) })
                slots.add(slot); labels.add(label); hints.add(hint)
                row.addView(slot, lp(0, MATCH, 1f).apply { setMargins(6.dp, 6.dp, 6.dp, 6.dp) })
            }
            grid.addView(row, lp(MATCH, 0, 1f))
        }
        addView(grid, flp(MATCH, MATCH))
        addView(act.text("OK : changer la chaîne  ·  Le son suit l’écran sélectionné  ·  ≡ : plein écran  ·  Retour : quitter", 12f, C.MUT).apply {
            background = rounded(C.GLASS, 16f.dp); setPadding(16.dp, 6.dp, 16.dp, 6.dp)
        }, flp(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 10.dp })
    }

    fun start(first: Channel?) {
        act.toast("Multi-écran : les Fire Stick plus anciennes peuvent avoir de la misère au-delà de 2 chaînes")
        if (first != null) set(0, first)
        post { slots[0].requestFocus() }
    }

    private fun set(i: Int, c0: Channel) {
        // 4 chaînes en même temps : on prend des versions légères (HD max, SD si 3 écrans et plus)
        val c = if (app.store.smartQuality) app.variantFor(c0, if (app.store.economy || chans.count { it != null } >= 2) Quality.SD else Quality.HD) else c0
        val p = players[i] ?: FluxPlayer(act) { app.store.bufferSec }.also { fp ->
            players[i] = fp
            val pv = PlayerView(act).apply { useController = false; resizeMode = act.resizeMode(); player = fp.exo; isFocusable = false }
            views.add(pv)
            slots[i].addView(pv, 0, flp(MATCH, MATCH))
        }
        chans[i] = c
        p.play(c.url, c.alt, true)
        labels[i].text = c.name; labels[i].visibility = View.VISIBLE; hints[i].visibility = View.GONE
        setActive(i)
    }

    private fun setActive(i: Int) {
        active = i
        players.forEachIndexed { j, p -> p?.exo?.volume = if (j == i) 1f else 0f }
    }

    private fun pickFor(i: Int) {
        val favs = app.data.live.filter { app.fav("live", it.id) }
        val recent = app.store.recentFor(app.profile?.id ?: "").mapNotNull { id -> app.data.live.firstOrNull { it.id == id } }
        val list = (favs + recent).distinctBy { it.id }
        val labels = arrayListOf("🔍  Chercher une chaîne…") + list.map { (if (app.fav("live", it.id)) "★ " else "🕘 ") + it.name }
        act.pick("Écran ${i + 1}", labels) { k ->
            if (k == 0) act.input("Chercher une chaîne") { q ->
                val res = app.data.live.filter { it.name.lowercase().contains(q.trim().lowercase()) }.take(200)
                if (res.isEmpty()) act.toast("Aucune chaîne trouvée") else act.pick("Résultats", res.map { it.name }) { set(i, res[it]) }
            } else set(i, list[k - 1])
        }
    }

    fun onKey(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_MENU) { chans[active]?.let { c -> act.goHome(); act.openLive(c) }; return true }
        return false
    }

    fun release() { players.forEach { it?.release() } }
    /** Fire Stick mise en veille ou bouton Accueil : on coupe les flux (sinon ils restent ouverts pour rien). */
    fun pauseAll() { players.forEach { it?.stop() } }
    fun resumeAll() { chans.forEachIndexed { i, c -> if (c != null) players[i]?.play(c.url, c.alt, true) } }
    fun count() = chans.count { it != null }
}

/** Accueil : grande carte « Reprendre », puis rangées de cartes (favoris, récentes, films et séries commencés). */
class HomeScreen(act: MainActivity) : Screen(act) {
    private val app = act.app
    private val body = act.vbox().apply { setPadding(32.dp, 12.dp, 32.dp, 24.dp) }
    private val scroll = ScrollView(act).apply { addView(body); isFillViewport = true }
    private var heroBtn: View? = null
    init { addView(scroll, flp(MATCH, MATCH)) }
    override fun onShow() { keepPlace(body, scroll) { build() } }
    override fun refresh() { if (isShown) keepPlace(body, scroll) { build() } }

    private fun rail(title: String, cards: List<View>, w: Int = WRAP) {
        if (cards.isEmpty()) return
        body.addView(act.section(title))
        val row = act.hbox().apply { gravity = Gravity.NO_GRAVITY; setPadding(2.dp, 4.dp, 2.dp, 6.dp) }
        cards.forEach { row.addView(it, lp(w, WRAP).apply { rightMargin = 10.dp }) }
        body.addView(android.widget.HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(row) }, lp(MATCH, WRAP))
    }

    /** Carte de chaîne : logo rond, nom, émission en cours et sa progression. */
    private fun channelCard(c: Channel): View = act.vbox().apply {
        background = focusBg(C.GLASS, 16f.dp); setPadding(14.dp, 12.dp, 14.dp, 12.dp)
        isFocusable = true; isClickable = true
        setOnClickListener { act.openLive(c, origin = "home") }
        val top = act.hbox()
        top.addView(Logo(act, 36.dp, 36.dp).apply { set(c.logo, c.name) })
        top.addView(act.text(c.name, 13.5f, C.TX, true, 2).apply { setPadding(10.dp, 0, 0, 0) }, lp(0, WRAP, 1f))
        addView(top, lp(MATCH, WRAP))
        val now = app.epg.nowNext(c).first
        addView(act.text(now?.title ?: c.group, 12f, C.MUT, false, 1).apply { setPadding(0, 10.dp, 0, 6.dp) }, lp(MATCH, WRAP))
        addView(Bar(act).apply { value = now?.progress() ?: 0f }, lp(MATCH, 4.dp))
    }

    /** Carte d'affiche (film ou série commencé) avec la barre « rendu à ». */
    private fun posterCard(title: String, img: String?, progress: Float, sub: String, onClick: () -> Unit): View = act.vbox().apply {
        isFocusable = true; isClickable = true; setOnClickListener { onClick() }
        background = focusBg(Color.TRANSPARENT, 18f.dp); setPadding(6.dp, 6.dp, 6.dp, 8.dp)
        val iv = android.widget.ImageView(act).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; background = rounded(C.BG3, 14f.dp); clipToOutline = true }
        Images.load(img, iv, 300)
        addView(iv, lp(112.dp, 165.dp))
        addView(Bar(act).apply { value = progress }, lp(112.dp, 3.dp).apply { topMargin = 6.dp })
        addView(act.text(title, 12.5f, C.TX, true, 1).apply { setPadding(0, 6.dp, 0, 0) }, lp(112.dp, WRAP))
        addView(act.text(sub, 11f, C.MUT, false, 1), lp(112.dp, WRAP))
    }

    private fun build() {
        val pid = app.profile?.id ?: ""
        val all = app.data.live
        body.removeAllViews(); heroBtn = null
        val recent = app.store.recentFor(pid).mapNotNull { id -> all.firstOrNull { it.id == id } }
        val last = act.live.cur ?: recent.firstOrNull()

        // ---- carte « Reprendre » ----
        val hero = act.hbox().apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(22, 52, 92), Color.rgb(14, 30, 56))).apply { cornerRadius = 26f.dp }
            setPadding(26.dp, 20.dp, 26.dp, 20.dp)
        }
        val col = act.vbox()
        if (app.profile == null) {
            col.addView(act.text("Bienvenue dans Flux", 24f, C.TX, true))
            col.addView(act.text("Ajoute ton abonnement pour commencer.", 15f, C.MUT).apply { setPadding(0, 8.dp, 0, 18.dp) })
            heroBtn = act.button("+  Ajouter un abonnement", true) { act.show("settings"); act.addProfileSheet() }
        } else if (last != null) {
            val now = app.epg.nowNext(last).first
            col.addView(act.text("REPRENDRE", 12.5f, C.ACC, true).apply { letterSpacing = 0.08f })
            col.addView(act.text(last.name, 26f, C.TX, true).apply { setPadding(0, 4.dp, 0, 2.dp) })
            col.addView(act.text(now?.let { "En ce moment : ${it.title}  ·  ${Fmt.time(it.start)} – ${Fmt.time(it.end)}" } ?: last.group, 13.5f, C.MUT, false, 2).apply { setPadding(0, 0, 0, 8.dp) })
            if (now != null) col.addView(Bar(act).apply { value = now.progress() }, lp(320.dp, 4.dp).apply { bottomMargin = 14.dp })
            heroBtn = act.button("▶  Regarder", true) { act.openLive(last, origin = "home") }
        } else {
            col.addView(act.text("Télé en direct", 26f, C.TX, true))
            col.addView(act.text("${all.size} chaînes · ${app.data.movies.size} films · ${app.data.series.size} séries", 15f, C.MUT).apply { setPadding(0, 6.dp, 0, 18.dp) })
            heroBtn = act.button("▶  Ouvrir la télé", true) { act.openLive(origin = "home") }
        }
        val btns = act.hbox()
        heroBtn?.let { btns.addView(it) }
        if (app.profile != null) btns.addView(act.button("☰  Guide des chaînes") { act.openLive(origin = "home", guide = true) }, lp(WRAP, WRAP).apply { leftMargin = 12.dp })
        col.addView(btns)
        hero.addView(col, lp(0, WRAP, 1f))
        if (last != null) hero.addView(Logo(act, 84.dp, 84.dp).apply { set(last.logo, last.name) })
        body.addView(hero, lp(MATCH, WRAP))

        rail("CHAÎNES FAVORITES", all.filter { app.fav("live", it.id) }.take(15).map { channelCard(it) }, 200.dp)
        rail("RÉCEMMENT REGARDÉES", recent.filter { it.id != last?.id }.take(12).map { channelCard(it) }, 200.dp)
        rail("FILMS COMMENCÉS", app.data.movies.mapNotNull { m -> app.store.getProgress(app.progKey(m.id))?.let { m to it } }.take(15).map { (m, p) ->
            posterCard(m.name, m.logo, p.first.toFloat() / p.second.coerceAtLeast(1), "Rendu à ${Fmt.dur(p.first / 1000)}") { act.playVod(Vod(m.id, m.name, m.url), true) }
        })
        rail("SÉRIES COMMENCÉES", app.data.series.filter { app.store.getString(app.progKey("last:${it.id}")) != null }.take(15).map { s ->
            posterCard(s.name, s.logo, 0f, "Continuer") { seriesDetail(act, s) }
        })
    }
    override fun focusFirst() { post { heroBtn?.requestFocus() ?: act.focusRail() } }
}
