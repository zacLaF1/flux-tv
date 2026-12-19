package xyz.flux.tv

/**
 * Qualité intelligente : reconnaît les versions d'une même chaîne (SD, HD, FHD, 4K)
 * pour passer de l'une à l'autre selon la connexion.
 */
object Quality {
    const val SD = 1; const val HD = 2; const val FHD = 3; const val UHD = 4
    val names = mapOf(SD to "SD", HD to "HD", FHD to "Full HD", UHD to "4K")

    private val tagRe = Regex(
        "(?i)(?<![\\p{L}\\p{N}])(4k|uhd|fhd|full\\s?hd|hd|sd|hevc|h\\.?265|h\\.?264|2160p?|1080p?|720p?|576p?|540p?|480p?|\\d{2,3}\\s?fps|50fps|60fps)(?![\\p{L}\\p{N}])"
    )
    private val superRe = Regex("[ʰᴴᴰᵁᶠˢᴷ⁴]+")

    // expressions préparées une seule fois : les recompiler à chaque chaîne gelait l'appli avec de grosses listes
    private fun words(vararg w: String) = Regex("(?<![\\p{L}\\p{N}])(" + w.joinToString("|") { Regex.escape(it) } + ")(?![\\p{L}\\p{N}])")
    private val uhdRe = words("4k", "uhd", "2160", "2160p")
    private val fhdRe = words("fhd", "full hd", "fullhd", "1080", "1080p")
    private val sdRe = words("sd", "480", "480p", "576", "576p", "540p")
    private val hdRe = words("hd", "720", "720p")
    private val emptyBrRe = Regex("\\(\\s*\\)|\\[\\s*\\]")
    private val trailRe = Regex("[\\s\\-_|:•]+$")
    private val spaceRe = Regex("\\s+")
    private val levels = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Niveau de qualité d'après le nom (0 = inconnu). */
    fun level(name: String): Int = levels[name] ?: computeLevel(name).also { if (levels.size < 200_000) levels[name] = it }
    private fun computeLevel(name: String): Int {
        val n = name.lowercase()
        return when {
            uhdRe.containsMatchIn(n) || name.contains("ᵁᴴᴰ") || name.contains("⁴ᴷ") -> UHD
            fhdRe.containsMatchIn(n) || name.contains("ᶠᴴᴰ") -> FHD
            sdRe.containsMatchIn(n) || name.contains("ˢᴰ") -> SD
            hdRe.containsMatchIn(n) || name.contains("ʰᴰ") || name.contains("ᴴᴰ") -> HD
            else -> 0
        }
    }

    /** Niveau utilisé pour comparer (une chaîne sans étiquette compte comme HD). */
    fun eff(c: Channel) = level(c.name).let { if (it == 0) HD else it }

    /** Nom de base sans les étiquettes de qualité : « CA| Super Écran FHD » → « ca| super écran ». */
    fun base(name: String): String =
        name.replace(superRe, " ").replace(tagRe, " ").replace(emptyBrRe, " ").replace(trailRe, "").replace(spaceRe, " ").trim().lowercase()

    fun buildIndex(live: List<Channel>): HashMap<String, List<Channel>> {
        val m = HashMap<String, ArrayList<Channel>>()
        for (c in live) { val b = base(c.name); if (b.length >= 3) m.getOrPut(b) { ArrayList() }.add(c) }
        val out = HashMap<String, List<Channel>>()
        for ((b, l) in m) {
            // au moins deux qualités différentes, sinon ce n'est pas une variante (doublons, chaînes régionales…)
            if (l.size > 1 && l.map { eff(it) }.distinct().size > 1) out[b] = l.sortedByDescending { eff(it) }
        }
        return out
    }
}
