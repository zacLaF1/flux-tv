package xyz.flux.tv

import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream

class Recording(val id: String, val name: String, val channelId: String, val file: File, val started: Long, val until: Long?) {
    @Volatile var bytes = 0L
    @Volatile var stop = false
}
class Scheduled(val channel: Channel, val prog: Programme)

/** Enregistre le flux .ts directement dans un fichier sur la Fire Stick. */
class Recorder(private val ctx: Context) {
    val active = LinkedHashMap<String, Recording>()
    val scheduled = ArrayList<Scheduled>()
    var onChange: () -> Unit = {}
    var onToast: (String) -> Unit = {}
    private val main = Handler(Looper.getMainLooper())
    private val sp = ctx.getSharedPreferences("flux", Context.MODE_PRIVATE)
    private var restored = false

    /** Les enregistrements programmés sont gardés : ils survivent à la fermeture de Flux. */
    private fun saveScheduled() {
        val a = org.json.JSONArray()
        scheduled.forEach { s -> a.put(org.json.JSONObject().put("ch", s.channel.id).put("s", s.prog.start).put("e", s.prog.end).put("t", s.prog.title)) }
        sp.edit().putString("scheduled", a.toString()).apply()
    }
    /** À appeler quand la liste des chaînes est chargée. */
    fun restore(live: List<Channel>) {
        if (restored) return
        restored = true
        val a = try { org.json.JSONArray(sp.getString("scheduled", "[]")) } catch (e: Exception) { return }
        val now = System.currentTimeMillis()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val c = live.firstOrNull { it.id == o.optString("ch") } ?: continue
            val p = Programme(o.optLong("s"), o.optLong("e"), o.optString("t"), "")
            if (p.end > now && scheduled.none { it.channel.id == c.id && it.prog.start == p.start }) scheduled.add(Scheduled(c, p))
        }
        saveScheduled()
    }
    fun unschedule(s: Scheduled) { scheduled.remove(s); saveScheduled(); onChange() }

    val dir: File get() = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: ctx.filesDir, "Flux").apply { mkdirs() }

    init {
        main.postDelayed(object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                val due = scheduled.filter { now >= it.prog.start - 60_000 }
                if (due.isNotEmpty()) { scheduled.removeAll(due); saveScheduled() }
                for (s in due) {
                    beforeStart()   // abonnement à 1 connexion : la télé laisse la place à l'enregistrement
                    start(s.channel, ((s.prog.end - now) / 60000 + 3).toInt(), "${s.channel.name} - ${s.prog.title}")
                }
                if (active.isNotEmpty()) onChange()
                main.postDelayed(this, 5000)
            }
        }, 5000)
    }

    fun isRecording(chId: String) = active.values.any { it.channelId == chId }
    fun forChannel(chId: String) = active.values.firstOrNull { it.channelId == chId }

    fun start(c: Channel, minutes: Int? = null, label: String? = null): Boolean {
        var url = c.url
        if (url.substringBefore('?').lowercase().endsWith(".m3u8")) {
            if (c.alt != null && !c.alt.substringBefore('?').lowercase().endsWith(".m3u8")) url = c.alt
            else { onToast("Ce flux est en HLS : l’enregistrement marche seulement pour les flux .ts"); return false }
        }
        val name = (label ?: c.name)
        val safe = name.replace(Regex("[^\\p{L}\\p{N} _-]+"), "").trim().take(60).ifEmpty { "enregistrement" }
        val f = File(dir, "$safe ${Fmt.stamp(System.currentTimeMillis())}.ts")
        val r = Recording(System.currentTimeMillis().toString(36), name, c.id, f, System.currentTimeMillis(), minutes?.let { System.currentTimeMillis() + it * 60_000L })
        active[r.id] = r
        Thread {
            var err: String? = null
            try {
                val conn = Http.open(url, 20000, gzip = false)   // la vidéo telle quelle dans le fichier
                try {
                    if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                    conn.inputStream.use { inp ->
                        FileOutputStream(f).use { out ->
                            val buf = ByteArray(188 * 1024)
                            while (!r.stop) {
                                val n = inp.read(buf); if (n < 0) break
                                out.write(buf, 0, n); r.bytes += n
                                if (r.until != null && System.currentTimeMillis() > r.until) break
                            }
                        }
                    }
                } finally { conn.disconnect() }
            } catch (e: Exception) { if (!r.stop) err = e.message }
            main.post {
                active.remove(r.id)
                onToast(if (err != null) "Enregistrement interrompu : $err" else "Enregistrement terminé : ${r.name}")
                onChange()
            }
        }.start()
        onToast("Enregistrement lancé : $name" + (minutes?.let { " ($it min)" } ?: ""))
        onChange()
        return true
    }

    fun stop(id: String) { active[id]?.stop = true }
    /** Nombre de connexions permises par l'abonnement (0 = inconnu). */
    var maxConn: () -> Int = { 0 }
    var beforeStart: () -> Unit = {}
    fun schedule(c: Channel, p: Programme) {
        scheduled.add(Scheduled(c, p)); saveScheduled(); onToast("Programmé : ${p.title} à ${Fmt.time(p.start)}")
        if (maxConn() == 1) onToast("À ${Fmt.time(p.start)}, la télé va s’arrêter pendant l’enregistrement : ton abonnement permet 1 seule chaîne à la fois.")
        onChange()
    }
    fun files(): List<File> = (dir.listFiles() ?: emptyArray()).filter { it.isFile && it.length() > 0 }.sortedByDescending { it.lastModified() }
}
