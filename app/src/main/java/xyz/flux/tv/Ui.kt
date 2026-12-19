package xyz.flux.tv

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Style « Verre bleu » : bleu nuit, panneaux vitrés, accent cyan. */
object C {
    val BG = Color.rgb(8, 16, 31); val BG2 = Color.rgb(14, 24, 42); val BG3 = Color.rgb(24, 38, 62)
    val LINE = Color.argb(28, 255, 255, 255); val TX = Color.rgb(234, 242, 255); val MUT = Color.rgb(159, 179, 204)
    val ACC = Color.rgb(91, 200, 245); val ACC2 = Color.rgb(127, 214, 255); val OK = Color.rgb(79, 209, 154)
    val WARN = Color.rgb(255, 193, 69); val RED = Color.rgb(255, 107, 94); val ORANGE = Color.rgb(255, 159, 90)
    val OVERLAY = Color.argb(235, 8, 16, 31)
    /** Panneau vitré (guide, options, fiches). */
    val GLASS = Color.argb(225, 20, 32, 54)
    /** Fond des rangées et des pastilles. */
    val CHIP = Color.argb(20, 255, 255, 255)
    val DARK = Color.rgb(8, 16, 31)
}

val Int.dp: Int get() = (this * Resources.getSystem().displayMetrics.density).toInt()
val Float.dp: Float get() = this * Resources.getSystem().displayMetrics.density

object Fmt {
    private val fr = Locale.CANADA_FRENCH
    fun time(t: Long): String = SimpleDateFormat("HH 'h' mm", fr).format(Date(t))
    fun date(t: Long): String = SimpleDateFormat("d MMMM yyyy", fr).format(Date(t))
    fun day(t: Long): String = SimpleDateFormat("EEEE d MMMM", fr).format(Date(t)).replaceFirstChar { it.uppercase() }
    fun shortDay(t: Long): String = SimpleDateFormat("EEE", fr).format(Date(t))
    fun stamp(t: Long): String = SimpleDateFormat("yyyy-MM-dd HH'h'mm", fr).format(Date(t))
    fun dur(sec: Long): String { val h = sec / 3600; val m = sec % 3600 / 60; return if (h > 0) "$h h ${"%02d".format(m)}" else "$m min" }
    fun size(b: Long): String = if (b > 1_000_000_000) "%.2f Go".format(b / 1e9) else "${b / 1_000_000} Mo"
}

fun rounded(color: Int, radius: Float = 8f.dp, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius; if (stroke > 0) setStroke(stroke, strokeColor)
}

/** Fond qui s'allume quand l'élément a le focus de la manette. */
fun focusBg(normal: Int = Color.TRANSPARENT, radius: Float = 14f.dp, focused: Int = Color.argb(46, 91, 200, 245), selected: Int? = null) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), rounded(focused, radius, 2.dp, C.ACC))
    if (selected != null) addState(intArrayOf(android.R.attr.state_selected), rounded(selected, radius))
    addState(intArrayOf(), rounded(normal, radius))
}

/** Pastille arrondie : blanche quand sélectionnée, cyan quand la manette est dessus. */
fun pillBg(radius: Float = 22f.dp, normal: Int = Color.TRANSPARENT) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), rounded(C.ACC, radius))
    addState(intArrayOf(android.R.attr.state_selected), rounded(C.TX, radius))
    addState(intArrayOf(), rounded(normal, radius))
}
fun pillText(normal: Int = Color.rgb(207, 224, 245)) = android.content.res.ColorStateList(
    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_selected), intArrayOf()),
    intArrayOf(C.DARK, C.DARK, normal),
)
fun Context.pill(label: String, size: Float = 15f, onClick: () -> Unit) = TextView(this).apply {
    text = label; textSize = size; gravity = Gravity.CENTER
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    setTextColor(pillText()); background = pillBg()
    setPadding(16.dp, 9.dp, 16.dp, 9.dp)
    isFocusable = true; isClickable = true
    setOnClickListener { onClick() }
}

fun Context.text(s: CharSequence = "", size: Float = 15f, color: Int = C.TX, bold: Boolean = false, lines: Int = 1) = TextView(this).apply {
    text = s; textSize = size; setTextColor(color)
    if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    includeFontPadding = false
}

fun Context.button(label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
    text = label; textSize = 15f; gravity = Gravity.CENTER
    setTextColor(if (primary) C.DARK else C.TX)
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    setPadding(18.dp, 9.dp, 18.dp, 9.dp)
    background = if (primary) StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), rounded(C.ACC, 20f.dp, 2.dp, Color.WHITE))
        addState(intArrayOf(), rounded(C.TX, 20f.dp))
    } else StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), rounded(Color.argb(70, 91, 200, 245), 20f.dp, 2.dp, C.ACC))
        addState(intArrayOf(), rounded(Color.argb(36, 255, 255, 255), 20f.dp))
    }
    isFocusable = true; isClickable = true
    setOnClickListener { onClick() }
}

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
fun flp(w: Int, h: Int, gravity: Int = Gravity.NO_GRAVITY) = FrameLayout.LayoutParams(w, h, gravity)
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
fun View.margins(l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): View {
    (layoutParams as? ViewGroup.MarginLayoutParams)?.setMargins(l, t, r, b); return this
}

fun Context.vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.hbox() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

/** Barre de progression simple (émission en cours, film commencé). */
class Bar(ctx: Context) : View(ctx) {
    var value = 0f; set(v) { field = v; invalidate() }
    var color = C.ACC
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.color = Color.argb(46, 255, 255, 255); c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        p.color = color; c.drawRoundRect(0f, 0f, width * value.coerceIn(0f, 1f), height.toFloat(), r, r, p)
    }
}

class SimpleAdapter<T>(
    var items: List<T>,
    private val create: (ViewGroup) -> View,
    private val bind: (View, T, Int) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder = object : RecyclerView.ViewHolder(create(parent)) {}
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = bind(holder.itemView, items[position], position)
    override fun getItemCount() = items.size
    fun update(n: List<T>) { items = n; notifyDataSetChanged() }
    /** Même liste : on rafraîchit les rangées sans tout refaire (la manette ne saute pas). */
    fun refreshWith(n: List<T>) { if (n == items) notifyItemRangeChanged(0, items.size) else update(n) }
}

/** Chargement d'images (logos, affiches) avec cache mémoire + disque. */
object Images {
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val mem = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = HashSet<String>()
    var dir: File? = null

    fun load(url: String?, iv: ImageView, maxW: Int = 300, fallback: (() -> Unit)? = null) {
        iv.tag = url
        iv.setImageDrawable(null)
        if (url.isNullOrBlank() || !url.startsWith("http") || failed.contains(url)) { fallback?.invoke(); return }
        mem.get(url)?.let { iv.setImageBitmap(it); return }
        pool.execute {
            val bmp = try { fetch(url, maxW) } catch (e: Throwable) { null }
            main.post {
                if (bmp == null) { failed.add(url); if (iv.tag == url) fallback?.invoke() }
                else { mem.put(url, bmp); if (iv.tag == url) iv.setImageBitmap(bmp) }
            }
        }
    }

    private fun fetch(url: String, maxW: Int): Bitmap? {
        val f = dir?.let { File(it, hashId(url)) }
        val bytes = if (f != null && f.exists()) f.readBytes() else {
            val c = Http.open(url, 15000)
            var got: ByteArray? = null
            try { if (c.responseCode in 200..299) got = c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
            val b = got ?: return null
            if (f != null && b.size < 3_000_000) try { f.writeBytes(b) } catch (e: Exception) { }
            b
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (o.outWidth / (s * 2) >= maxW) s *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
    }
}

/** Logo de chaîne, ou ses initiales si l'image ne charge pas. */
class Logo(ctx: Context, w: Int, h: Int) : FrameLayout(ctx) {
    val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    val initials = ctx.text("", 12f, C.MUT, true).apply { gravity = Gravity.CENTER }
    init {
        background = rounded(Color.argb(30, 255, 255, 255), h / 2f)
        addView(initials, flp(MATCH, MATCH)); addView(img, flp(MATCH, MATCH))
        layoutParams = LinearLayout.LayoutParams(w, h)
        img.setPadding(3.dp, 3.dp, 3.dp, 3.dp)
    }
    fun set(url: String?, name: String) {
        initials.text = name.trim().take(2).uppercase()
        initials.visibility = View.VISIBLE
        Images.load(url, img, 160) { initials.visibility = View.VISIBLE }
    }
}
fun fmod(a: Long, b: Long): Long = ((a % b) + b) % b

/**
 * Liste (span = 1) ou grille pour la manette : en descendant, le focus reste dans la liste
 * au lieu de sauter dans la colonne de gauche quand la ligne suivante n'est pas encore affichée.
 */
class TvList(ctx: Context, span: Int = 1) : androidx.recyclerview.widget.GridLayoutManager(ctx, span) {
    override fun onInterceptFocusSearch(focused: View, direction: Int): View? {
        val item = findContainingItemView(focused) ?: return null
        val pos = getPosition(item)
        val n = itemCount
        val s = spanCount
        val target = when (direction) {
            View.FOCUS_DOWN -> when {
                pos + s < n -> pos + s
                pos / s < (n - 1) / s -> n - 1      // dernière rangée incomplète d'une grille
                else -> return item                   // tout en bas : on reste là
            }
            View.FOCUS_UP -> if (pos - s >= 0) pos - s else return null   // tout en haut : on peut sortir (en-tête, onglets)
            View.FOCUS_RIGHT -> if (s > 1) { if (pos % s != s - 1 && pos + 1 < n) pos + 1 else return item } else return null
            View.FOCUS_LEFT -> if (s > 1 && pos % s != 0) pos - 1 else return null
            else -> return null
        }
        findViewByPosition(target)?.let { return if (it.isFocusable) it else null }   // titre de section : recherche normale
        scrollToPosition(target)
        val step = if (direction == View.FOCUS_UP) -1 else 1
        item.post {
            var p = target
            while (p in 0 until itemCount && kotlin.math.abs(p - target) < 8) {
                val v = findViewByPosition(p)
                if (v != null && v.isFocusable) { v.requestFocus(); break }
                p += step
            }
        }
        return item
    }
}

/** Champ « chercher » arrondi : filtre à mesure qu'on écrit (clavier de la Fire Stick avec OK). */
fun Context.searchField(hint: String, onChange: (String) -> Unit) = android.widget.EditText(this).apply {
    this.hint = hint; setHintTextColor(C.MUT); setTextColor(C.TX); textSize = 13.5f
    isSingleLine = true; maxLines = 1
    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
    background = focusBg(Color.argb(24, 255, 255, 255), 18f.dp)
    setPadding(16.dp, 9.dp, 16.dp, 9.dp)
    compoundDrawablePadding = 8.dp
    addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) { onChange(s?.toString()?.trim() ?: "") }
    })
    setOnEditorActionListener { v, _, _ ->
        (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
        false
    }
    setOnKeyListener { v, code, e ->
        if (e.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
        val dir = when (code) { android.view.KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP; android.view.KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN; else -> 0 }
        if (dir == 0) false else { val n = v.focusSearch(dir); if (n != null && n !== v) { n.requestFocus(); true } else false }
    }
}

/** Compare sans tenir compte des accents ni des majuscules (« quebec » trouve « Québec »). */
private val accentsRe = Regex("\\p{Mn}+")
fun String.plain(): String {
    val l = lowercase()
    if (l.all { it.code < 128 }) return l          // rapide : pas d'accents à enlever
    return accentsRe.replace(java.text.Normalizer.normalize(l, java.text.Normalizer.Form.NFD), "")
}


/* ---------- garder sa place quand une page se refait ---------- */

/** Chemin (numéros d'enfants) de root jusqu'à v, ou null si v n'est pas dedans. */
private fun pathOf(root: ViewGroup, v: View): List<Int>? {
    val out = ArrayList<Int>(); var cur: View = v
    while (cur !== root) {
        val p = cur.parent as? ViewGroup
        if (p == null) return null
        out.add(0, p.indexOfChild(cur)); cur = p
    }
    return out
}
private fun firstFocusableIn(v: View): View? {
    if (v.isFocusable && v.visibility == View.VISIBLE) return v
    if (v is ViewGroup) for (i in 0 until v.childCount) { val x = firstFocusableIn(v.getChildAt(i)); if (x != null) return x }
    return null
}
/** Suit le chemin ; si l'élément n'existe plus (ex. : retiré), prend le voisin le plus proche. */
private fun viewAt(root: ViewGroup, path: List<Int>): View? {
    var g: ViewGroup = root
    for ((depth, i0) in path.withIndex()) {
        if (g.childCount == 0) return null
        val i = i0.coerceAtMost(g.childCount - 1)
        val c = g.getChildAt(i)
        if (depth == path.size - 1 || c !is ViewGroup) {
            val here = firstFocusableIn(c); if (here != null) return here
            for (j in i - 1 downTo 0) { val x = firstFocusableIn(g.getChildAt(j)); if (x != null) return x }
            for (j in i + 1 until g.childCount) { val x = firstFocusableIn(g.getChildAt(j)); if (x != null) return x }
            return null
        }
        g = c
    }
    return firstFocusableIn(g)
}

/**
 * Refait une page sans déplacer la personne : la manette revient sur le même élément
 * (ou son voisin s'il a disparu) et le défilement reste où il était.
 */
fun keepPlace(root: ViewGroup, scroll: android.widget.ScrollView?, rebuild: () -> Unit) {
    val f = (root.context as? android.app.Activity)?.currentFocus
    val path = if (f != null) pathOf(root, f) else null
    val y = scroll?.scrollY ?: 0
    // la page garde la manette pendant qu'elle se refait (sinon Android la donne ailleurs, ex. : la barre du haut)
    val wasFocusable = root.isFocusable
    if (path != null) { root.isFocusable = true; root.requestFocus() }
    rebuild()
    if (path != null) {
        val target = viewAt(root, path)?.takeIf { it !== root }
            ?: (0 until root.childCount).asSequence().mapNotNull { firstFocusableIn(root.getChildAt(it)) }.firstOrNull()
        target?.requestFocus()
        root.isFocusable = wasFocusable
    }
    if (scroll != null) { scroll.scrollTo(0, y); scroll.post { scroll.scrollTo(0, y) } }
}
