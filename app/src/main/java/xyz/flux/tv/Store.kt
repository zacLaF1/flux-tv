package xyz.flux.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Réglages, profils, favoris, reprise de lecture : tout est gardé sur la Fire Stick. */
class Store(ctx: Context) {
    private val sp = ctx.getSharedPreferences("flux", Context.MODE_PRIVATE)

    var profiles: MutableList<Profile> = try {
        val a = JSONArray(sp.getString("profiles", "[]"))
        MutableList(a.length()) { Profile.from(a.getJSONObject(it)) }
    } catch (e: Exception) { mutableListOf() }
        private set

    fun saveProfiles() {
        val a = JSONArray(); profiles.forEach { a.put(it.toJson()) }
        sp.edit().putString("profiles", a.toString()).apply()
        Secret.setProfiles(profiles)
    }
    init {
        Secret.setProfiles(profiles)
        // anciennes versions : mot de passe enregistré en clair -> on le chiffre maintenant
        if (Regex("\"password\":\"[^\"]").containsMatchIn(sp.getString("profiles", "") ?: "")) saveProfiles()
    }

    var activeProfile: String
        get() = sp.getString("active", "") ?: ""
        set(v) { sp.edit().putString("active", v).apply() }

    private val favs: MutableSet<String> = HashSet(sp.getStringSet("favs", emptySet()) ?: emptySet())
    fun isFav(pid: String, type: String, id: String) = favs.contains("$pid:$type:$id")
    fun toggleFav(pid: String, type: String, id: String): Boolean {
        val k = "$pid:$type:$id"
        val on = if (favs.contains(k)) { favs.remove(k); false } else { favs.add(k); true }
        sp.edit().putStringSet("favs", HashSet(favs)).apply()
        return on
    }

    private val progress: JSONObject = try { JSONObject(sp.getString("progress", "{}")!!) } catch (e: Exception) { JSONObject() }
    fun getProgress(key: String): Pair<Long, Long>? = progress.optJSONObject(key)?.let { Pair(it.optLong("t"), it.optLong("d")) }
    fun setProgress(key: String, t: Long, d: Long) { progress.put(key, JSONObject().put("t", t).put("d", d)); saveProgress() }
    fun clearProgress(key: String) { progress.remove(key); saveProgress() }
    fun getString(key: String): String? = progress.optString(key, "").ifEmpty { null }
    fun setString(key: String, v: String) { progress.put(key, v); saveProgress() }
    fun hasProgressPrefix(prefix: String): Boolean { val k = progress.keys(); while (k.hasNext()) if (k.next().startsWith(prefix)) return true; return false }
    private fun saveProgress() { sp.edit().putString("progress", progress.toString()).apply() }

    var recent: MutableList<String> = (sp.getString("recent", "") ?: "").split('\n').filter { it.isNotEmpty() }.toMutableList()
        private set
    fun pushRecent(pid: String, id: String) {
        val k = "$pid|$id"; recent.remove(k); recent.add(0, k)
        while (recent.size > 40) recent.removeAt(recent.size - 1)
        sp.edit().putString("recent", recent.joinToString("\n")).apply()
    }
    fun recentFor(pid: String) = recent.filter { it.startsWith("$pid|") }.map { it.substringAfter('|') }

    var bufferSec: Int
        get() = sp.getInt("bufferSec", 3)
        set(v) { sp.edit().putInt("bufferSec", v).apply() }
    var epgHours: Int
        get() = sp.getInt("epgHours", 36)
        set(v) { sp.edit().putInt("epgHours", v).apply() }
    var latencyWarn: Int
        get() = sp.getInt("latencyWarn", 800)
        set(v) { sp.edit().putInt("latencyWarn", v).apply() }
    /** 0 = ajuster, 1 = remplir (étiré), 2 = zoom. */
    var aspect: Int
        get() = sp.getInt("aspect", 0)
        set(v) { sp.edit().putInt("aspect", v).apply() }
    /** Hauteur max de la vidéo (0 = automatique). */
    var maxHeight: Int
        get() = sp.getInt("maxHeight", 0)
        set(v) { sp.edit().putInt("maxHeight", v).apply() }
    /** Change de version (SD/HD/FHD/4K) tout seul selon la connexion. */
    var smartQuality: Boolean
        get() = sp.getBoolean("smartQuality", true)
        set(v) { sp.edit().putBoolean("smartQuality", v).apply() }
    /** Économie de données : toujours la version la plus légère. */
    var economy: Boolean
        get() = sp.getBoolean("economy", false)
        set(v) { sp.edit().putBoolean("economy", v).apply() }
    /** Mise à jour automatique du contenu, en jours (0 = jamais, seulement à la main). */
    fun refreshDays(section: String): Int = sp.getInt("refresh_$section", when (section) { "live" -> 1; else -> 7 })
    fun setRefreshDays(section: String, days: Int) { sp.edit().putInt("refresh_$section", days).apply() }

    /** Catégories gardées pour une liste et une section ("live", "vod", "series"). Vide = tout garder. */
    fun keepCats(pid: String, section: String): Set<String> =
        sp.getString("keep_${pid}_$section", null)?.let { s -> try { JSONArray(s).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } } catch (e: Exception) { null } } ?: emptySet()
    fun setKeepCats(pid: String, section: String, cats: Set<String>) {
        val a = JSONArray(); cats.sorted().forEach { a.put(it) }
        sp.edit().putString("keep_${pid}_$section", if (cats.isEmpty()) null else a.toString()).apply()
    }
    var notify: Boolean
        get() = sp.getBoolean("notify", true)
        set(v) { sp.edit().putBoolean("notify", v).apply() }
    var userAgent: String
        get() = sp.getString("ua", "") ?: ""
        set(v) { sp.edit().putString("ua", v).apply(); Http.userAgent = v.ifEmpty { Http.DEFAULT_UA } }
}

class Repo(private val ctx: Context, private val store: Store) {
    private val dir get() = File(ctx.filesDir, "cache").apply { mkdirs() }
    private fun f(p: Profile, kind: String) = File(dir, "${p.id}-$kind")

    /** Date de la dernière mise à jour d'une section ("live", "vod", "series"), ou null. */
    fun lastUpdate(p: Profile, section: String): Long? {
        val file = if (p.type == "xtream") f(p, "pl-$section") else f(p, "pl-m3u")
        return if (file.exists()) file.lastModified() else null
    }

    private fun due(file: java.io.File, days: Int, forced: Boolean): Boolean =
        forced || !file.exists() || (days > 0 && System.currentTimeMillis() - file.lastModified() > days * 86400_000L)

    private fun withEpg(p: Profile, pl: Playlist) =
        if (p.epgUrl.isNotEmpty()) Playlist(pl.live, pl.movies, pl.series, p.epgUrl, pl.account, pl.loaded) else pl

    private fun srcFile(p: Profile, section: String) = if (p.type == "xtream") f(p, "pl-$section") else f(p, "pl-m3u")
    private fun daysFor(p: Profile, section: String) =
        if (p.type == "xtream") store.refreshDays(section)
        else listOf("live", "vod", "series").map { store.refreshDays(it) }.filter { it > 0 }.minOrNull() ?: 0

    /** Une liste est déjà sur la Fire Stick pour cette section. */
    fun hasCache(p: Profile, section: String) = srcFile(p, section).exists()
    /** La section doit être mise à jour selon les Réglages. */
    fun isDue(p: Profile, section: String) = due(srcFile(p, section), daysFor(p, section), false)

    /** Les catégories gardées (Réglages), en texte pour reconnaître la copie filtrée qui leur correspond. */
    private fun keepTag(p: Profile, section: String): String {
        val secs = if (p.type == "xtream") listOf(section) else listOf("live", "vod", "series")
        val parts = secs.map { s -> store.keepCats(p.id, s).sorted().joinToString("\u0001") }
        return if (parts.all { it.isEmpty() }) "" else secs.zip(parts).joinToString("\u0002") { "${it.first}=${it.second}" }
    }
    private fun applyKeep(p: Profile, pl: Playlist): Playlist {
        fun keep(section: String) = store.keepCats(p.id, section)
        val kl = keep("live"); val kv = keep("vod"); val ks = keep("series")
        return Playlist(
            // si le fournisseur a renommé les catégories gardées, on garde tout plutôt que d'afficher une liste vide
            if (kl.isEmpty()) pl.live else pl.live.filter { it.group in kl }.ifEmpty { pl.live },
            if (kv.isEmpty()) pl.movies else pl.movies.filter { it.group in kv }.ifEmpty { pl.movies },
            if (ks.isEmpty()) pl.series else pl.series.filter { it.group in ks }.ifEmpty { pl.series },
            pl.epgUrl, pl.account, pl.loaded,
        )
    }

    /**
     * Charge une section : "live" (chaînes + compte), "vod" (films) ou "series".
     * Une liste M3U contient tout : elle est chargée en entier peu importe la section.
     * forced : télécharge maintenant. stale : utilise la liste enregistrée même si une mise à jour est due
     * (la mise à jour se fait ensuite en arrière-plan). Seules les catégories gardées sont retournées.
     */
    fun loadSection(p: Profile, section: String, forced: Boolean, stale: Boolean = false): Playlist {
        val src = srcFile(p, section)
        val tag = keepTag(p, section)
        val fetch = forced || !src.exists() || (!stale && isDue(p, section))
        val view = f(p, "view-" + (if (p.type == "xtream") section else "m3u"))
        if (!fetch && tag.isNotEmpty()) PlaylistCache.load(view, src, tag)?.let { return withEpg(p, it) }
        val full = loadFull(p, section, fetch)
        if (tag.isEmpty()) return withEpg(p, full)
        val kept = applyKeep(p, full)
        PlaylistCache.save(view, kept, src, tag)
        return withEpg(p, kept)
    }

    /** Toutes les catégories d'une section (même celles qui ne sont pas gardées), pour les Réglages. */
    fun allGroups(p: Profile, section: String): List<Pair<String, Int>> {
        if (!srcFile(p, section).exists()) return emptyList()
        val full = loadFull(p, section, false)
        val names = when (section) { "live" -> full.live.map { it.group }; "vod" -> full.movies.map { it.group }; else -> full.series.map { it.group } }
        val m = LinkedHashMap<String, Int>(); for (g in names) m[g] = (m[g] ?: 0) + 1
        return m.entries.map { it.key to it.value }
    }

    /** Liste complète (toutes catégories), depuis le fournisseur ou depuis la copie compacte. */
    private fun loadFull(p: Profile, section: String, fetch: Boolean): Playlist {
        if (p.type != "xtream") return loadM3u(p, fetch)
        val file = f(p, "pl-$section"); val bin = f(p, "bin-$section")
        if (fetch) {
            try {
                val raw = Xtream.fetchSection(p, section)
                file.writeText(raw.toString())
                val pl = Xtream.parse(p, raw)
                PlaylistCache.save(bin, pl, file)
                return pl
            } catch (e: Exception) {
                // pas de réseau : on garde l'ancienne liste
                if (!file.exists()) { if (section == "live") throw e else return Playlist.EMPTY }
            }
        }
        PlaylistCache.load(bin, file)?.let { return it }
        val pl = Xtream.parse(p, JSONObject(file.readText()))
        PlaylistCache.save(bin, pl, file)
        return pl
    }

    private fun loadM3u(p: Profile, fetch: Boolean): Playlist {
        val file = f(p, "pl-m3u"); val bin = f(p, "bin-m3u")
        if (fetch) {
            try {
                val text = Http.text(p.url, 180000)
                file.writeText(text)
                val pl = M3uParser.parse(text)
                PlaylistCache.save(bin, pl, file)
                return pl
            } catch (e: Exception) { if (!file.exists()) throw e }
        }
        PlaylistCache.load(bin, file)?.let { return it }
        val pl = M3uParser.parse(file.readText())
        PlaylistCache.save(bin, pl, file)
        return pl
    }

    /** Oublie le guide enregistré (ex. : les catégories gardées ont changé). */
    fun dropEpg(p: Profile) { f(p, "epg").delete() }

    /** Guide déjà enregistré (n'importe quel âge), ou null. */
    fun cachedEpg(p: Profile): Epg? = f(p, "epg").takeIf { it.exists() }?.let { Epg.load(it) }
    /** Le guide enregistré a plus de 12 h (ou n'existe pas) : il faut le retélécharger. */
    fun epgStale(p: Profile): Boolean = f(p, "epg").let { !it.exists() || System.currentTimeMillis() - it.lastModified() > 12 * 3600_000L }

    /**
     * Charge la liste. Chaque section se met à jour selon son propre intervalle (Réglages),
     * ou tout de suite si elle est forcée : force = tout, only = une seule section.
     */
    fun loadPlaylist(p: Profile, force: Boolean, only: String? = null): Playlist {
        val pl = if (p.type == "xtream") {
            val raw = JSONObject()
            for (section in listOf("live", "vod", "series")) {
                val file = f(p, "pl-$section")
                val part = if (due(file, store.refreshDays(section), force || only == section)) {
                    try { Xtream.fetchSection(p, section).also { file.writeText(it.toString()) } }
                    catch (e: Exception) { if (file.exists()) JSONObject(file.readText()) else if (section == "live") throw e else JSONObject() }   // pas de réseau : on garde l'ancienne liste
                } else JSONObject(file.readText())
                val keys = part.keys(); while (keys.hasNext()) { val k = keys.next(); raw.put(k, part.get(k)) }
            }
            Xtream.parse(p, raw)
        } else {
            // une liste M3U contient tout : elle suit l'intervalle le plus court des trois
            val file = f(p, "pl-m3u")
            val days = listOf("live", "vod", "series").map { store.refreshDays(it) }.filter { it > 0 }.minOrNull() ?: 0
            val text = if (due(file, days, force || only != null)) {
                try { Http.text(p.url, 180000).also { file.writeText(it) } } catch (e: Exception) { if (file.exists()) file.readText() else throw e }
            } else file.readText()
            M3uParser.parse(text)
        }
        return if (p.epgUrl.isNotEmpty()) Playlist(pl.live, pl.movies, pl.series, p.epgUrl, pl.account, pl.loaded) else pl
    }

    fun loadEpg(p: Profile, url: String, force: Boolean, want: Epg.Want? = null): Epg {
        val cache = f(p, "epg")
        if (!force && cache.exists() && System.currentTimeMillis() - cache.lastModified() < 6 * 3600_000L) Epg.load(cache)?.let { return it }
        val all = Epg(loaded = System.currentTimeMillis())
        for (u in url.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            try {
                val c = Http.open(u, 180000)
                try { all.merge(Epg.parse(Http.stream(c), store.epgHours, want)) } finally { c.disconnect() }
            } catch (e: Exception) { if (url.split(',').size == 1) throw e }
        }
        all.save(cache)
        return all
    }

    fun clear() { dir.deleteRecursively() }
    /** Efface les fichiers d'une liste supprimée. */
    fun clearProfile(p: Profile) { dir.listFiles()?.filter { it.name.startsWith("${p.id}-") }?.forEach { it.delete() } }
}
