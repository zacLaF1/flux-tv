package xyz.flux.tv

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.TextView

/** Grille du guide dessinée à la main : rapide même avec des centaines de chaînes. */
class EpgGrid(val act: MainActivity) : View(act) {
    private val app = act.app
    var channels: List<Channel> = emptyList()
        set(v) { field = v; row = row.coerceIn(0, (v.size - 1).coerceAtLeast(0)); top = 0; invalidate() }
    var onPick: (Channel, Programme?) -> Unit = { _, _ -> }
    var onSelect: (Channel, Programme?) -> Unit = { _, _ -> }
    /** Chaîne qui joue en ce moment (marquée en orange). */
    var playingId: String? = null
        set(v) { field = v; invalidate() }
    fun selectedChannel(): Channel? = channels.getOrNull(row)

    /** Place la sélection sur une chaîne, à l'heure actuelle. */
    fun focusChannel(id: String?) {
        val i = channels.indexOfFirst { it.id == id }
        val now = System.currentTimeMillis()
        if (i >= 0) row = i
        cursor = now
        viewStart = now - now % 1800_000L - 1800_000L
        val n = rows(); top = (row - n / 2).coerceIn(0, (channels.size - n).coerceAtLeast(0))
        select(); invalidate()
    }

    private val chW = 160.dp; private val rowH = 44.dp; private val headH = 24.dp
    /** Fond opaque (ancien écran Guide) ou transparent (sur le panneau vitré de l'écran Télé). */
    var glass = false
    private val pxMin = 4f.dp
    var t0 = 0L
    private var viewStart = 0L
    var row = 0; private var top = 0
    private var cursor = System.currentTimeMillis()

    private val pBg = Paint(); private val pBox = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tTitle = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TX; textSize = 12.5f.dp; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val tSub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.MUT; textSize = 10.5f.dp }
    private val tCh = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TX; textSize = 12.5f.dp; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val tIni = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f.dp; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    private val rect = RectF()

    init { isFocusable = true; isFocusableInTouchMode = true; reset() }

    fun reset() {
        val now = System.currentTimeMillis()
        t0 = now - now % 1800_000L - 3600_000L
        viewStart = now - now % 1800_000L - 1800_000L
        cursor = now
        invalidate()
    }

    private fun x(t: Long) = chW + (t - viewStart) / 60000f * pxMin
    private fun visibleMs() = ((width - chW) / pxMin * 60000).toLong()
    private fun rows() = ((height - headH) / rowH).coerceAtLeast(1)

    /** Émission sous le curseur, ou un bloc de 30 min s'il n'y a pas d'horaire. */
    private fun progAt(c: Channel, t: Long): Programme? = app.epg.forChannel(c).firstOrNull { it.start <= t && it.end > t }
    private fun cellAt(c: Channel, t: Long): Pair<Long, Long> {
        val p = progAt(c, t)
        if (p != null) return Pair(p.start, p.end)
        val s = t - fmod(t, 1800_000L)
        return Pair(s, s + 1800_000L)
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        if (!glass) { pBg.color = C.BG; cv.drawRect(0f, 0f, w, height.toFloat(), pBg) }
        val now = System.currentTimeMillis()
        val end = viewStart + visibleMs()
        // en-tête des heures
        tSub.color = C.MUT
        cv.drawText("Chaîne", 8f.dp, headH - 8f.dp, tSub)
        var t = viewStart - fmod(viewStart, 1800_000L)
        while (t < end) {
            val xx = x(t)
            if (xx >= chW) cv.drawText(Fmt.time(t), xx + 4.dp, headH - 8f.dp, tSub)
            t += 1800_000L
        }
        val n = rows()
        for (i in 0 until n) {
            val ci = top + i; val c = channels.getOrNull(ci) ?: break
            val y = headH + i * rowH.toFloat()
            // rangée sélectionnée : bande bleutée arrondie
            if (ci == row && hasFocus()) {
                rect.set(0f, y + 1.dp, w, y + rowH - 1.dp); pBox.style = Paint.Style.FILL; pBox.color = Color.argb(20, 91, 200, 245)
                cv.drawRoundRect(rect, rowH / 2f, rowH / 2f, pBox)
            }
            val progs = app.epg.forChannel(c).filter { it.end > viewStart && it.start < end }
            if (progs.isEmpty()) {
                drawCell(cv, x(viewStart).coerceAtLeast(chW.toFloat()), y, w, "Pas d’horaire", "", false, ci == row && hasFocus(), false)
            }
            for (p in progs) {
                val l = x(p.start).coerceAtLeast(chW.toFloat()); val r = x(p.end).coerceAtMost(w)
                val sel = ci == row && hasFocus() && p.start <= cursor && p.end > cursor
                drawCell(cv, l, y, r, p.title, if (p.isLive(now)) Fmt.time(p.start) + " – " + Fmt.time(p.end) else Fmt.time(p.start), p.isLive(now), sel, p.end < now)
            }
            if (ci == row && hasFocus() && progAt(c, cursor) == null && progs.isNotEmpty()) {
                val (s, e) = cellAt(c, cursor)
                drawCell(cv, x(s).coerceAtLeast(chW.toFloat()), y, x(e).coerceAtMost(w), "Pas d’horaire", "", false, true, false)
            }
            // colonne des chaînes : pastille ronde avec les initiales, puis le nom
            val playing = c.id == playingId
            val cy = y + rowH / 2f; val r0 = 14f.dp; val cx = 8f.dp + r0
            pBox.style = Paint.Style.FILL; pBox.color = if (playing) C.ACC else Color.argb(36, 255, 255, 255)
            cv.drawCircle(cx, cy, r0, pBox)
            tIni.color = if (playing) C.DARK else C.TX
            cv.drawText(initials(c.name), cx, cy + 3.5f.dp, tIni)
            val name = TextUtils.ellipsize(c.name + if (app.fav("live", c.id)) " ★" else "", tCh, chW - 50f.dp, TextUtils.TruncateAt.END)
            tCh.color = if (playing) C.ACC2 else C.TX
            cv.drawText(name, 0, name.length, cx + r0 + 8f.dp, cy - 1f.dp, tCh)
            tSub.color = C.MUT
            cv.drawText(c.num.toString() + if (playing) "  ▶ en cours" else "", cx + r0 + 8f.dp, cy + 12f.dp, tSub)
        }
        // ligne « maintenant »
        val xn = x(now)
        if (xn > chW && xn < w) {
            pBg.color = C.ACC; cv.drawRect(xn - 1f, headH - 2f.dp, xn + 1.5f, height.toFloat(), pBg)
            pBox.style = Paint.Style.FILL; pBox.color = C.ACC; cv.drawCircle(xn, headH - 2f.dp, 3.5f.dp, pBox)
        }
    }

    private fun initials(n: String): String {
        val w = n.replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when { w.isEmpty() -> "?"; w.size == 1 -> w[0].take(3).uppercase(); else -> (w[0].take(1) + w[1].take(1)).uppercase() }
    }

    private fun drawCell(cv: Canvas, l: Float, y: Float, r: Float, title: String, sub: String, live: Boolean, sel: Boolean, past: Boolean) {
        if (r - l < 3) return
        rect.set(l + 2.dp, y + 4.dp, r - 2.dp, y + rowH - 4.dp)
        val rad = rect.height() / 2f
        pBox.style = Paint.Style.FILL
        pBox.color = when { sel -> Color.argb(72, 91, 200, 245); live -> Color.argb(30, 255, 255, 255); else -> Color.argb(14, 255, 255, 255) }
        cv.drawRoundRect(rect, rad, rad, pBox)
        if (sel) { pBox.style = Paint.Style.STROKE; pBox.strokeWidth = 2f.dp; pBox.color = C.ACC; cv.drawRoundRect(rect, rad, rad, pBox) }
        val avail = rect.width() - 24.dp
        if (avail < 12) return
        tTitle.alpha = if (past && !sel) 130 else 255
        val tt = TextUtils.ellipsize(title, tTitle, avail, TextUtils.TruncateAt.END)
        cv.drawText(tt, 0, tt.length, rect.left + 12.dp, rect.top + 15.dp, tTitle)
        if (sub.isNotEmpty()) { tSub.color = C.MUT; val ss = TextUtils.ellipsize(sub, tSub, avail, TextUtils.TruncateAt.END); cv.drawText(ss, 0, ss.length, rect.left + 12.dp, rect.top + 29.dp, tSub) }
    }

    private fun ensureVisible() {
        val n = rows()
        if (row < top) top = row
        if (row >= top + n) top = row - n + 1
        val c = channels.getOrNull(row) ?: return
        val (s, e) = cellAt(c, cursor)
        val vis = visibleMs()
        if (s < viewStart && cursor < viewStart + 5 * 60000) viewStart = maxOf(t0, s - s % 1800_000L)
        if (cursor < viewStart) viewStart = cursor - cursor % 1800_000L
        if (cursor > viewStart + vis - 20 * 60000) viewStart = (cursor - cursor % 1800_000L) - 1800_000L
        if (e < viewStart) viewStart = e - 1800_000L
        select()
        invalidate()
    }

    private fun select() { channels.getOrNull(row)?.let { onSelect(it, progAt(it, cursor)) } }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val c = channels.getOrNull(row) ?: return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (row < channels.size - 1) { row++; clampCursor(); ensureVisible() }; return true }
            KeyEvent.KEYCODE_DPAD_UP -> { if (row > 0) { row--; clampCursor(); ensureVisible(); return true }; return false }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { cursor = cellAt(c, cursor).second + 1; ensureVisible(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val s = cellAt(c, cursor).first
                if (s - 1 < t0) return false
                cursor = s - 1; ensureVisible(); return true
            }
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { row = (row + rows()).coerceAtMost(channels.size - 1); ensureVisible(); return true }
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { row = (row - rows()).coerceAtLeast(0); ensureVisible(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { cursor += 3 * 3600_000L; ensureVisible(); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { cursor = maxOf(t0 + 1, cursor - 3 * 3600_000L); ensureVisible(); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { onPick(c, progAt(c, cursor)); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    /** En changeant de rangée, garde le curseur dans la partie visible. */
    private fun clampCursor() { if (cursor < viewStart) cursor = viewStart + 60000 }

    fun goNow() { reset(); ensureVisible() }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (gainFocus) select()
        invalidate()
    }
}

class GuideScreen(act: MainActivity) : Screen(act) {
    private val app = act.app
    private var cat = "__fav"
    private val catBtn = act.button("") { pickCat() }
    private val nowBtn = act.button("Maintenant") { grid.goNow() }
    private val day = act.text("", 14f, C.MUT)
    private val grid = EpgGrid(act)
    private val detail = act.vbox().apply { setPadding(22.dp, 12.dp, 22.dp, 12.dp); setBackgroundColor(C.BG2) }
    private val dTitle = act.text("", 17f, C.TX, true)
    private val dSub = act.text("", 13f, C.ACC2)
    private val dDesc = act.text("", 13f, C.MUT, false, 2)

    init {
        val col = act.vbox()
        val bar = act.hbox().apply { setPadding(16.dp, 12.dp, 16.dp, 12.dp) }
        bar.addView(catBtn); bar.addView(nowBtn, lp(WRAP, WRAP).apply { leftMargin = 10.dp })
        bar.addView(View(act), lp(0, 1, 1f)); bar.addView(day)
        col.addView(bar)
        detail.addView(dTitle); detail.addView(dSub, lp(MATCH, WRAP).apply { topMargin = 3.dp }); detail.addView(dDesc, lp(MATCH, WRAP).apply { topMargin = 4.dp })
        col.addView(detail, lp(MATCH, 92.dp))
        col.addView(grid, lp(MATCH, 0, 1f))
        col.addView(act.text("OK : regarder, rattrapage ou programmer   ·   ⏪ ⏩ : 3 heures   ·   Haut : catégories", 11f, C.MUT).apply { setPadding(16.dp, 6.dp, 0, 8.dp) })
        addView(col, flp(MATCH, MATCH))
        grid.onSelect = { c, p -> showDetail(c, p) }
        grid.onPick = { c, p -> pick(c, p) }
        catBtn.nextFocusDownId = View.generateViewId().also { grid.id = it }
        nowBtn.nextFocusDownId = grid.id
    }

    override fun onShow() { load() }
    override fun refresh() { if (isShown) load() }
    override fun focusFirst() { grid.requestFocus() }

    private fun load() {
        val all = app.data.live
        if (cat == "__fav" && all.none { app.fav("live", it.id) }) cat = app.groups(all).firstOrNull()?.first ?: "__all"
        grid.channels = when (cat) { "__fav" -> all.filter { app.fav("live", it.id) }; "__all" -> all; else -> all.filter { it.group == cat } }
        catBtn.text = "Catégorie : " + when (cat) { "__fav" -> "★ Favoris"; "__all" -> "Toutes"; else -> cat } + "  ▾"
        day.text = Fmt.day(System.currentTimeMillis()) + if (app.epg.progs.isEmpty()) "   ·   guide en chargement…" else ""
        grid.invalidate()
    }

    private fun pickCat() {
        val keys = arrayListOf("__fav", "__all"); val labels = arrayListOf("★ Favoris", "Toutes les chaînes")
        app.groups(app.data.live).forEach { keys.add(it.first); labels.add("${it.first}  (${it.second})") }
        act.pick("Catégorie du guide", labels, keys.indexOf(cat)) { cat = keys[it]; load(); grid.requestFocus() }
    }

    private fun showDetail(c: Channel, p: Programme?) {
        dTitle.text = p?.title ?: c.name
        if (p != null) {
            val cu = if (p.end < System.currentTimeMillis() && c.catchup.isNotEmpty()) "  ·  ⏪ rattrapage dispo" else ""
            dSub.text = "${c.name} · ${Fmt.day(p.start)} · ${Fmt.time(p.start)} – ${Fmt.time(p.end)}$cu"
        } else dSub.text = "Pas d’horaire"
        dDesc.text = p?.desc ?: ""
    }

    private fun pick(c: Channel, p: Programme?) {
        val now = System.currentTimeMillis()
        if (p == null || p.isLive(now)) { act.openLive(c); return }
        val opts = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        if (p.end <= now && c.catchup.isNotEmpty()) { opts.add("⏪  Regarder en rattrapage"); acts.add { act.openLive(c, p) } }
        if (p.start > now) { opts.add("●  Programmer l’enregistrement"); acts.add { app.recorder.schedule(c, p) } }
        opts.add("▶  Regarder ${c.name} en direct"); acts.add { act.openLive(c) }
        opts.add(if (app.fav("live", c.id)) "★  Retirer la chaîne des favoris" else "☆  Ajouter la chaîne aux favoris"); acts.add { app.toggleFav("live", c.id); grid.invalidate() }
        act.pick(p.title, opts) { acts[it]() }
    }

    override fun onKey(e: KeyEvent): Boolean = false
}
