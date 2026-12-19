package xyz.flux.tv

import android.app.Application
import java.io.File

class FluxApp : Application() {
    lateinit var store: Store
    lateinit var repo: Repo
    lateinit var health: Health
    lateinit var recorder: Recorder
    var profile: Profile? = null
    var data: Playlist = Playlist.EMPTY
    var epg: Epg = Epg()

    /** Fichier où on garde l'erreur si Flux plante, pour l'afficher au prochain démarrage. */
    val crashFile get() = File(filesDir, "dernier-plantage.txt")

    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val v = try { packageManager.getPackageInfo(packageName, 0).let { "${it.versionName} (${it.versionCode})" } } catch (x: Exception) { "?" }
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                crashFile.writeText("Version $v · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}\n" +
                    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CANADA_FRENCH).format(java.util.Date()) + " · fil ${t.name}\n\n" + Secret.mask(sw.toString()).take(6000))
            } catch (x: Throwable) { }
            previous?.uncaughtException(t, e)
        }
        store = Store(this)
        Http.userAgent = store.userAgent.ifEmpty { Http.DEFAULT_UA }
        repo = Repo(this, store)
        health = Health(this, this)
        recorder = Recorder(this)
        Images.dir = File(cacheDir, "img").apply { mkdirs() }
    }

    @Volatile private var vIndex: Map<String, List<Channel>> = HashMap()
    @Volatile private var vFor: List<Channel>? = null
    @Volatile private var vBuilding: List<Channel>? = null
    /** Films et séries encore en train de se charger (en arrière-plan, après les chaînes). */
    @Volatile var loadingVod = false
    private val vBase = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Prépare l'index des versions (SD/HD/FHD/4K) en arrière-plan. Jamais sur le fil principal :
     * avec des dizaines de milliers de chaînes, ça figeait l'appli au premier clic sur une chaîne.
     */
    fun prepareVariants() {
        val d = data.live
        if (vFor === d || vBuilding === d) return
        vBuilding = d
        Thread {
            try {
                val idx = Quality.buildIndex(d)
                val bases = HashMap<String, String>()
                idx.values.forEach { l -> l.forEach { c -> bases[c.id] = Quality.base(c.name) } }
                if (data.live === d) { vBase.clear(); vBase.putAll(bases); vIndex = idx; vFor = d }
            } catch (e: Throwable) { } finally { if (vBuilding === d) vBuilding = null }
        }.apply { priority = Thread.MIN_PRIORITY; name = "flux-qualite" }.start()
    }

    /** Versions de la même chaîne (meilleure qualité en premier) ; juste elle-même s'il n'y en a pas (ou pas encore prêt). */
    fun variants(c: Channel): List<Channel> {
        if (vFor !== data.live) { prepareVariants(); return listOf(c) }
        val b = vBase[c.id] ?: return listOf(c)
        return vIndex[b]?.takeIf { l -> l.any { it.id == c.id } } ?: listOf(c)
    }
    /** La meilleure version permise par le niveau de connexion (ou la plus légère s'il n'y en a pas). */
    fun variantFor(c: Channel, maxLevel: Int): Channel {
        val v = variants(c)
        if (v.size < 2) return c
        return v.firstOrNull { Quality.eff(it) <= maxLevel } ?: v.last()
    }

    fun fav(type: String, id: String) = profile?.let { store.isFav(it.id, type, id) } ?: false
    fun toggleFav(type: String, id: String) = profile?.let { store.toggleFav(it.id, type, id) } ?: false
    fun progKey(id: String) = "${profile?.id}:$id"
    fun groups(list: List<Channel>): List<Pair<String, Int>> {
        val m = LinkedHashMap<String, Int>()
        for (c in list) m[c.group] = (m[c.group] ?: 0) + 1
        return m.entries.map { Pair(it.key, it.value) }
    }
}
