package xyz.flux.tv

import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

fun hashId(s: String): String {
    var h = 0
    for (c in s) h = h * 31 + c.code
    return (h.toLong() and 0xffffffffL).toString(36)
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

object M3uParser {
    private val attrRe = Regex("([\\w-]+)=\"([^\"]*)\"")
    private val seRe = Regex("^(.*?)[\\s._-]*S(\\d{1,2})[\\s._-]*E(\\d{1,3})", RegexOption.IGNORE_CASE)

    fun parse(text: String): Playlist {
        val live = ArrayList<Channel>()
        val movies = ArrayList<Movie>()
        val seriesMap = LinkedHashMap<String, Series>()
        var epgUrl = ""
        var attrs: Map<String, String> = emptyMap()
        var name = ""
        var group = ""
        var pending = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTM3U")) {
                val a = attrRe.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                epgUrl = (a["url-tvg"] ?: a["x-tvg-url"] ?: "").split(',').first().trim()
            } else if (line.startsWith("#EXTINF")) {
                attrs = attrRe.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                val lastQuote = line.lastIndexOf('"')
                val comma = line.indexOf(',', if (lastQuote > 0) lastQuote else 0)
                name = (if (comma >= 0) line.substring(comma + 1).trim() else "").ifEmpty { attrs["tvg-name"] ?: "" }
                group = attrs["group-title"]?.ifEmpty { null } ?: "Sans catégorie"
                pending = true
            } else if (line.startsWith("#EXTGRP:") && pending) {
                group = line.substring(8).trim()
            } else if (!line.startsWith("#") && pending) {
                pending = false
                val low = line.lowercase()
                val id = "m" + hashId(line)
                val logo = attrs["tvg-logo"] ?: ""
                when {
                    low.contains("/series/") -> {
                        val m = seRe.find(name)
                        val title = m?.groupValues?.get(1)?.trim()?.ifEmpty { null } ?: name
                        val s = seriesMap.getOrPut(title) { Series("s" + hashId(title), title, logo, group, 0.0, "", 0) }
                        s.episodes.add(Episode(id, name, m?.groupValues?.get(2)?.toIntOrNull() ?: 1,
                            m?.groupValues?.get(3)?.toIntOrNull() ?: (s.episodes.size + 1), "", logo, "", line))
                    }
                    low.contains("/movie/") || Regex("\\.(mp4|mkv|avi|mov)(\\?|$)").containsMatchIn(low) ->
                        movies.add(Movie(id, name, logo, group, line, 0.0, 0))
                    else -> live.add(Channel(id, name, logo, group, line, null, attrs["tvg-id"] ?: "", 0,
                        attrs["catchup"] ?: attrs["catchup-type"] ?: "", attrs["catchup-days"]?.toIntOrNull() ?: 0,
                        attrs["catchup-source"] ?: ""))
                }
            }
        }
        live.forEachIndexed { i, c -> c.num = i + 1 }
        return Playlist(live, movies, seriesMap.values.toList(), epgUrl, null, System.currentTimeMillis())
    }
}

object Xtream {
    fun apiUrl(p: Profile, action: String = "", extra: String = "") =
        "${p.base}/player_api.php?username=${enc(p.username)}&password=${enc(p.password)}" +
            (if (action.isNotEmpty()) "&action=$action" else "") + extra

    /** Télécharge une section : "live" (compte + chaînes), "vod" (films) ou "series". */
    fun fetchSection(p: Profile, section: String): JSONObject {
        val out = JSONObject()
        when (section) {
            "live" -> {
                val info = Http.text(apiUrl(p), 30000)
                val ui = JSONObject(info).optJSONObject("user_info")
                if (ui == null || ui.optInt("auth", 1) == 0) throw Exception("Identifiants refusés par le serveur")
                out.put("info", info)
                out.put("lc", try { Http.text(apiUrl(p, "get_live_categories"), 60000) } catch (e: Exception) { "[]" })
                out.put("ls", Http.text(apiUrl(p, "get_live_streams"), 120000))
            }
            "vod" -> {
                out.put("vc", try { Http.text(apiUrl(p, "get_vod_categories"), 60000) } catch (e: Exception) { "[]" })
                out.put("vs", try { Http.text(apiUrl(p, "get_vod_streams"), 180000) } catch (e: Exception) { "[]" })
            }
            "series" -> {
                out.put("sc", try { Http.text(apiUrl(p, "get_series_categories"), 60000) } catch (e: Exception) { "[]" })
                out.put("ss", try { Http.text(apiUrl(p, "get_series"), 180000) } catch (e: Exception) { "[]" })
            }
        }
        return out
    }

    /** Télécharge toutes les listes brutes (mises en cache telles quelles). */
    fun fetchRaw(p: Profile): JSONObject {
        val out = JSONObject()
        val info = Http.text(apiUrl(p), 30000)
        val ui = JSONObject(info).optJSONObject("user_info")
        if (ui == null || ui.optInt("auth", 1) == 0) throw Exception("Identifiants refusés par le serveur")
        out.put("info", info)
        for ((k, a) in listOf("lc" to "get_live_categories", "ls" to "get_live_streams", "vc" to "get_vod_categories",
            "vs" to "get_vod_streams", "sc" to "get_series_categories", "ss" to "get_series")) {
            try { out.put(k, Http.text(apiUrl(p, a), 120000)) } catch (e: Exception) {
                if (k == "ls") throw e else out.put(k, "[]")
            }
        }
        return out
    }

    private fun arr(s: String?): JSONArray = try { JSONArray(s ?: "[]") } catch (e: Exception) { JSONArray() }
    private fun cats(s: String?): Map<String, String> {
        val a = arr(s); val m = HashMap<String, String>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { m[it.optString("category_id")] = it.optString("category_name") }
        return m
    }

    fun account(info: String?): Account? = try {
        val u = JSONObject(info ?: "").getJSONObject("user_info")
        val exp = u.optString("exp_date").toLongOrNull()
        Account(u.optInt("auth", 1), u.optString("status"), exp?.let { it * 1000 }, u.optInt("max_connections"), u.optInt("active_cons"))
    } catch (e: Exception) { null }

    fun parse(p: Profile, raw: JSONObject): Playlist {
        val b = p.base; val u = enc(p.username); val pw = enc(p.password)
        val lcn = cats(raw.optString("lc")); val vcn = cats(raw.optString("vc")); val scn = cats(raw.optString("sc"))
        val ls = arr(raw.optString("ls"))
        val live = ArrayList<Channel>(ls.length())
        for (i in 0 until ls.length()) {
            val s = ls.optJSONObject(i) ?: continue
            val sid = s.optLong("stream_id")
            live.add(Channel("x$sid", s.optString("name"), s.optString("stream_icon"), lcn[s.optString("category_id")] ?: "Sans catégorie",
                "$b/live/$u/$pw/$sid.ts", "$b/live/$u/$pw/$sid.m3u8", s.optString("epg_channel_id").let { if (it == "null") "" else it },
                s.optInt("num", i + 1).let { if (it <= 0) i + 1 else it },
                if (s.optInt("tv_archive") == 1) "xtream" else "", s.optInt("tv_archive_duration"), "", sid))
        }
        val vs = arr(raw.optString("vs"))
        val movies = ArrayList<Movie>(vs.length())
        for (i in 0 until vs.length()) {
            val s = vs.optJSONObject(i) ?: continue
            val sid = s.optLong("stream_id")
            movies.add(Movie("v$sid", s.optString("name"), s.optString("stream_icon"), vcn[s.optString("category_id")] ?: "Sans catégorie",
                "$b/movie/$u/$pw/$sid.${s.optString("container_extension").ifEmpty { "mp4" }}", s.optString("rating").toDoubleOrNull() ?: 0.0,
                s.optString("added").toLongOrNull() ?: 0, sid))
        }
        val ss = arr(raw.optString("ss"))
        val series = ArrayList<Series>(ss.length())
        for (i in 0 until ss.length()) {
            val s = ss.optJSONObject(i) ?: continue
            val sid = s.optLong("series_id")
            series.add(Series("sx$sid", s.optString("name"), s.optString("cover"), scn[s.optString("category_id")] ?: "Sans catégorie",
                s.optString("rating").toDoubleOrNull() ?: 0.0, s.optString("plot"), s.optString("last_modified").toLongOrNull() ?: 0, sid))
        }
        return Playlist(live, movies, series, "$b/xmltv.php?username=$u&password=$pw", account(raw.optString("info")), System.currentTimeMillis())
    }

    fun seriesInfo(p: Profile, s: Series): Pair<JSONObject, List<Episode>> {
        val r = JSONObject(Http.text(apiUrl(p, "get_series_info", "&series_id=${s.seriesId}")))
        val b = p.base; val u = enc(p.username); val pw = enc(p.password)
        val eps = ArrayList<Episode>()
        val e = r.optJSONObject("episodes")
        if (e != null) {
            val keys = e.keys()
            while (keys.hasNext()) {
                val season = keys.next()
                val list = e.optJSONArray(season) ?: continue
                for (i in 0 until list.length()) {
                    val x = list.optJSONObject(i) ?: continue
                    val info = x.optJSONObject("info")
                    eps.add(Episode("e" + x.optString("id"), x.optString("title"), season.toIntOrNull() ?: 1,
                        x.optString("episode_num").toIntOrNull() ?: (i + 1), info?.optString("plot") ?: "",
                        info?.optString("movie_image") ?: "", info?.optString("duration") ?: "",
                        "$b/series/$u/$pw/${x.optString("id")}.${x.optString("container_extension").ifEmpty { "mp4" }}"))
                }
            }
        }
        eps.sortWith(compareBy({ it.season }, { it.episode }))
        return Pair(r.optJSONObject("info") ?: JSONObject(), eps)
    }

    fun vodInfo(p: Profile, m: Movie): JSONObject = try {
        JSONObject(Http.text(apiUrl(p, "get_vod_info", "&vod_id=${m.vodId}"))).optJSONObject("info") ?: JSONObject()
    } catch (e: Exception) { JSONObject() }

    fun timeshiftUrl(p: Profile, c: Channel, pr: Programme): String {
        val cal = Calendar.getInstance().apply { timeInMillis = pr.start }
        val st = String.format("%04d-%02d-%02d:%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH), cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        val dur = ((pr.end - pr.start) / 60000).toInt().coerceAtLeast(1)
        return "${p.base}/timeshift/${enc(p.username)}/${enc(p.password)}/$dur/$st/${c.streamId}.ts"
    }
}

fun catchupUrl(p: Profile, c: Channel, pr: Programme): String {
    if (c.catchup == "xtream") return Xtream.timeshiftUrl(p, c, pr)
    val src = c.catchupSource.ifEmpty { "?utc={utc}&lutc={lutc}" }
    val now = System.currentTimeMillis()
    val map = mapOf("utc" to pr.start / 1000, "start" to pr.start / 1000, "lutc" to now / 1000, "utcend" to pr.end / 1000,
        "end" to pr.end / 1000, "duration" to (pr.end - pr.start) / 1000, "offset" to (now - pr.start) / 1000)
    val filled = Regex("\\$?\\{(\\w+)(?::[^}]*)?\\}").replace(src) { m -> map[m.groupValues[1]]?.toString() ?: "" }
    return if (filled.startsWith("http")) filled else c.url + filled
}

/** Guide horaire en mémoire + cache binaire compact. */
class Epg(val progs: HashMap<String, ArrayList<Programme>> = HashMap(), val names: HashMap<String, String> = HashMap(), var loaded: Long = 0) {
    private val index = HashMap<String, List<Programme>>()

    fun forChannel(c: Channel): List<Programme> {
        index[c.id]?.let { return it }
        var p: List<Programme>? = if (c.tvgId.isNotEmpty()) progs[c.tvgId] else null
        if (p == null) {
            val id = names[c.tvgId.lowercase()] ?: names[c.name.lowercase()]
            if (id != null) p = progs[id]
        }
        if (p == null && c.tvgId.isNotEmpty()) {
            val low = c.tvgId.lowercase()
            val k = progs.keys.firstOrNull { it.lowercase() == low }
            if (k != null) p = progs[k]
        }
        val r = p ?: emptyList()
        index[c.id] = r
        return r
    }

    fun nowNext(c: Channel): Pair<Programme?, Programme?> {
        val now = System.currentTimeMillis()
        val p = forChannel(c)
        val i = p.indexOfFirst { it.start <= now && it.end > now }
        return if (i < 0) Pair(null, p.firstOrNull { it.start > now }) else Pair(p[i], p.getOrNull(i + 1))
    }

    fun merge(o: Epg) { progs.putAll(o.progs); names.putAll(o.names); index.clear() }

    /** Chaînes dont on veut l'horaire (catégories gardées) : identifiants et noms, en minuscules. */
    class Want(val ids: Set<String>, val names: Set<String>) {
        companion object {
            fun of(live: List<Channel>) = Want(live.mapNotNull { it.tvgId.trim().lowercase().ifEmpty { null } }.toHashSet(), live.map { it.name.trim().lowercase() }.toHashSet())
        }
    }

    fun save(f: File) {
        DataOutputStream(GZIPOutputStream(f.outputStream().buffered(65536))).use { out ->
            out.writeInt(2); out.writeLong(loaded)
            out.writeInt(names.size)
            for ((k, v) in names) { out.writeUTF(k.take(200)); out.writeUTF(v.take(200)) }
            out.writeInt(progs.size)
            for ((k, list) in progs) {
                out.writeUTF(k.take(200)); out.writeInt(list.size)
                for (p in list) { out.writeLong(p.start); out.writeLong(p.end); out.writeUTF(p.title.take(300)); out.writeUTF(p.desc.take(600)) }
            }
        }
    }

    companion object {
        fun load(f: File): Epg? {
          return try {
            DataInputStream(GZIPInputStream(f.inputStream().buffered(65536))).use { inp ->
                if (inp.readInt() != 2) throw IllegalStateException("version")
                val e = Epg(loaded = inp.readLong())
                repeat(inp.readInt()) { e.names[inp.readUTF()] = inp.readUTF() }
                repeat(inp.readInt()) {
                    val k = inp.readUTF(); val n = inp.readInt(); val l = ArrayList<Programme>(n)
                    repeat(n) { l.add(Programme(inp.readLong(), inp.readLong(), inp.readUTF(), inp.readUTF())) }
                    e.progs[k] = l
                }
                e
            }
          } catch (ex: Exception) { null }
        }

        private val timeRe = Regex("(\\d{4})(\\d\\d)(\\d\\d)(\\d\\d)(\\d\\d)(\\d\\d)?\\s*([+-]\\d{4})?")
        fun time(s: String?): Long {
            val m = timeRe.find(s ?: return 0) ?: return 0
            val g = m.groupValues
            val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
            cal.clear()
            cal.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt())
            var t = cal.timeInMillis
            if (g[7].isNotEmpty()) {
                val sign = if (g[7][0] == '-') -1 else 1
                t -= sign * (g[7].substring(1, 3).toInt() * 60 + g[7].substring(3).toInt()) * 60000L
            }
            return t
        }

        /** Lecture en continu (supporte des guides de plusieurs centaines de Mo). */
        fun parse(input: InputStream, hours: Int, want: Want? = null): Epg {
            val wantedIds = HashSet<String>()
            val e = Epg(loaded = System.currentTimeMillis())
            val now = System.currentTimeMillis()
            val from = now - 8 * 3600_000L; val to = now + hours * 3600_000L
            val p = Xml.newPullParser()
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            p.setInput(input, null)
            var chId: String? = null
            var keep = false; var s = 0L; var en = 0L; var ch = ""; var title = ""; var desc = ""
            try {
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG) {
                        when (p.name) {
                            "channel" -> chId = p.getAttributeValue(null, "id")
                            "display-name" -> chId?.let { id ->
                                val n = p.nextText().trim().lowercase()
                                val ok = want == null || id.lowercase() in want.ids || n in want.names || n in want.ids
                                if (ok) { wantedIds.add(id); if (!e.names.containsKey(n)) e.names[n] = id }
                            }
                            "programme" -> {
                                s = time(p.getAttributeValue(null, "start")); en = time(p.getAttributeValue(null, "stop"))
                                ch = p.getAttributeValue(null, "channel") ?: ""; title = ""; desc = ""
                                keep = en >= from && s <= to && (want == null || ch in wantedIds || ch.lowercase() in want.ids)
                            }
                            "title" -> if (keep && title.isEmpty()) title = p.nextText()
                            "desc" -> if (keep && desc.isEmpty()) desc = p.nextText()
                        }
                    } else if (ev == XmlPullParser.END_TAG) {
                        when (p.name) {
                            "channel" -> chId = null
                            "programme" -> if (keep) e.progs.getOrPut(ch) { ArrayList() }.add(Programme(s, en, title.trim(), desc.trim().take(600)))
                        }
                    }
                    ev = p.next()
                }
            } catch (ex: Exception) { /* guide mal formé : on garde ce qui a été lu */ }
            for (l in e.progs.values) l.sortBy { it.start }
            return e
        }
    }
}
