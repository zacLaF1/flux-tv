package xyz.flux.tv

import org.json.JSONObject

data class Profile(
    val id: String, val type: String, val name: String,
    val url: String = "", val server: String = "", val username: String = "", val password: String = "",
    val epgUrl: String = "",
) {
    /** Le mot de passe et le lien M3U sont chiffrés (voir Secret) ; en clair seulement si l'appareil ne le permet pas. */
    fun toJson(): JSONObject {
        val o = JSONObject().put("id", id).put("type", type).put("name", name)
            .put("server", server).put("username", username).put("epgUrl", epgUrl)
        val pe = Secret.encrypt(password); if (pe != null) o.put("password_enc", pe).put("password", "") else o.put("password", password)
        val ue = Secret.encrypt(url); if (ue != null) o.put("url_enc", ue).put("url", "") else o.put("url", url)
        return o
    }

    val base: String get() = server.trimEnd('/')

    companion object {
        fun from(o: JSONObject) = Profile(
            o.optString("id"), o.optString("type"), o.optString("name"),
            Secret.decrypt(o.optString("url_enc")) ?: o.optString("url"),
            o.optString("server"), o.optString("username"),
            Secret.decrypt(o.optString("password_enc")) ?: o.optString("password"), o.optString("epgUrl"),
        )
    }
}

data class Channel(
    val id: String, val name: String, val logo: String, val group: String,
    val url: String, val alt: String?, val tvgId: String, var num: Int,
    val catchup: String = "", val catchupDays: Int = 0, val catchupSource: String = "", val streamId: Long = 0,
)

data class Movie(
    val id: String, val name: String, val logo: String, val group: String, val url: String,
    val rating: Double, val added: Long, val vodId: Long = 0,
)

data class Episode(
    val id: String, val name: String, val season: Int, val episode: Int,
    val plot: String, val logo: String, val duration: String, val url: String,
)

data class Series(
    val id: String, val name: String, val logo: String, val group: String,
    val rating: Double, val plot: String, val added: Long, val seriesId: Long = 0,
    val episodes: MutableList<Episode> = mutableListOf(),
)

data class Programme(val start: Long, val end: Long, val title: String, val desc: String) {
    fun isLive(now: Long = System.currentTimeMillis()) = start <= now && end > now
    fun progress(now: Long = System.currentTimeMillis()): Float =
        ((now - start).toFloat() / (end - start).coerceAtLeast(1)).coerceIn(0f, 1f)
}

data class Account(val auth: Int, val status: String, val exp: Long?, val maxConn: Int, val active: Int)

class Playlist(
    val live: List<Channel>, val movies: List<Movie>, val series: List<Series>,
    val epgUrl: String, val account: Account?, val loaded: Long,
) {
    companion object { val EMPTY = Playlist(emptyList(), emptyList(), emptyList(), "", null, 0) }
}

/** Média lisible par le lecteur plein écran (film, épisode, enregistrement). */
data class Vod(val id: String, val title: String, val url: String, val series: Series? = null, val episode: Episode? = null)
