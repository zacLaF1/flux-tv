package xyz.flux.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.InetAddress
import java.net.URL

class Alert(val key: String, val level: Int, val title: String, var msg: String, val at: Long = System.currentTimeMillis())

data class HealthResult(
    val at: Long, val osOnline: Boolean, val internet: Boolean?, val dnsMs: Long?, val dnsError: String?,
    val serverOk: Boolean?, val serverMs: Long?, val jitter: Long, val status: Int, val serverError: String?, val account: Account?,
)

/** Surveillance continue : internet, DNS, latence du serveur, compte, et flux en cours. */
class Health(private val ctx: Context, private val app: FluxApp) {
    companion object { const val INFO = 1; const val WARN = 2; const val BAD = 3; const val OK = 0 }

    val alerts = LinkedHashMap<String, Alert>()
    val log = ArrayList<Alert>()
    val history = ArrayList<Pair<Long, Long?>>()
    var last: HealthResult? = null
    var lastAccount: Account? = null
    var lastStream: StreamStats? = null
    var onChange: () -> Unit = {}
    var onToast: (String) -> Unit = {}
    var streamSource: () -> FluxPlayer? = { null }
    var currentName: () -> String = { "cette chaîne" }
    var currentUrl: () -> String = { "" }
    /** Nombre de flux que Flux ouvre lui-même (direct, film, multi-écran, enregistrements). */
    var ownStreams: () -> Int = { 0 }
    private var connsCount = 0
    private var serverFails = 0
    /** Dernière fois que Flux jouait quelque chose : le serveur met un moment à oublier une connexion fermée. */
    private var ownAt = 0L
    private var slowCount = 0
    private val scope = CoroutineScope(Dispatchers.Main)
    private var loop: Job? = null
    private var nm: NotificationManager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("alerts", "Alertes de connexion", NotificationManager.IMPORTANCE_HIGH))
    }

    fun start() {
        if (loop != null) return
        loop = scope.launch {
            while (true) {
                check()
                // un premier échec : on revérifie vite pour confirmer avant d'alerter
                delay(if (worst() >= WARN || serverFails == 1) 8000 else 25000)
            }
        }
        scope.launch { while (true) { checkStream(); delay(2000) } }
    }

    fun checkNow() { scope.launch { check() } }

    private suspend fun check() {
        val p = app.profile ?: return
        val r = withContext(Dispatchers.IO) { probe(p, currentUrl()) }
        last = r
        r.account?.let { lastAccount = it }
        history.add(Pair(r.at, if (r.serverOk == true) r.serverMs else null))
        while (history.size > 40) history.removeAt(0)
        evaluate(r)
        onChange()
    }

    private fun timed(url: String, readBody: Boolean): Triple<Int, Long, String?> {
        val t0 = System.currentTimeMillis()
        return try {
            val c = Http.open(url, 8000)
            val code = c.responseCode
            val ms = System.currentTimeMillis() - t0
            val body = if (readBody && code in 200..299) try { Http.stream(c).bufferedReader().use { it.readText() } } catch (e: Exception) { null } else null
            c.disconnect()
            Triple(code, ms, body)
        } catch (e: Exception) {
            Triple(-1, System.currentTimeMillis() - t0, if (e is java.net.SocketTimeoutException) "délai dépassé" else (e.javaClass.simpleName + ": " + (e.message ?: "")))
        }
    }

    private fun internetOk(): Boolean {
        for (u in listOf("https://www.google.com/generate_204", "https://1.1.1.1/", "https://www.amazon.com/")) {
            if (timed(u, false).first > 0) return true
        }
        return false
    }

    private fun osOnline(): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        return cm.activeNetworkInfo?.isConnected == true
    }

    private fun probe(p: Profile, streamUrl: String): HealthResult {
        val now = System.currentTimeMillis()
        if (!osOnline()) return HealthResult(now, false, false, null, null, null, null, 0, 0, null, null)
        val target = streamUrl.ifEmpty { if (p.type == "xtream") p.server else p.url }
        val host = try { URL(target).host } catch (e: Exception) { "" }
        var dnsMs: Long? = null; var dnsErr: String? = null
        if (host.isNotEmpty()) {
            val t0 = System.currentTimeMillis()
            try { InetAddress.getByName(host); dnsMs = System.currentTimeMillis() - t0 } catch (e: Exception) { dnsErr = e.javaClass.simpleName }
        }
        var serverOk: Boolean? = null; var ms: Long? = null; var jitter = 0L; var status = 0; var err: String? = null; var acct: Account? = null
        if (dnsErr == null) {
            val url = if (p.type == "xtream") Xtream.apiUrl(p) else try { val u = URL(target); "${u.protocol}://${u.authority}/" } catch (e: Exception) { "" }
            if (url.isNotEmpty()) {
                val tries = ArrayList<Long>()
                for (i in 0 until 3) {
                    val (code, t, body) = timed(url, p.type == "xtream" && i == 0)
                    if (code < 0) { err = body; break }
                    status = code; tries.add(t)
                    if (i == 0 && body != null) acct = try {
                        val u = JSONObject(body).getJSONObject("user_info")
                        Account(u.optInt("auth", 1), u.optString("status"), u.optString("exp_date").toLongOrNull()?.let { it * 1000 },
                            u.optInt("max_connections"), u.optInt("active_cons"))
                    } catch (e: Exception) { null }
                }
                serverOk = tries.isNotEmpty()
                if (tries.isNotEmpty()) { ms = tries.min(); jitter = tries.max() - tries.min() }
            }
        }
        val internet = if (dnsErr != null || serverOk == false) internetOk() else true
        return HealthResult(now, true, internet, dnsMs, dnsErr, serverOk, ms, jitter, status, err, acct)
    }

    private fun evaluate(r: HealthResult) {
        val warn = app.store.latencyWarn
        if (!r.osOnline || r.internet == false) {
            raise("offline", BAD, "Plus d’internet", if (!r.osOnline) "La Fire Stick n’est plus connectée au réseau." else "Ton internet ne répond pas. Vérifie ton routeur ou ton Wi-Fi.", true)
            listOf("server", "dns", "latency").forEach { resolve(it, true) }
            return
        }
        resolve("offline")
        if (r.dnsError != null) raise("dns", BAD, "Adresse du serveur introuvable", "Le nom du serveur de ton fournisseur ne se résout plus (${r.dnsError}). Il a peut-être changé d’adresse.", true) else resolve("dns")
        serverFails = if (r.serverOk == false) serverFails + 1 else 0
        if (r.serverOk == false && serverFails >= 2) raise("server", BAD, "Le serveur IPTV ne répond pas", "Ton internet marche, mais le serveur de ton fournisseur ne répond pas (${r.serverError ?: "erreur"}). Panne chez eux, probablement.", true)
        else if (r.serverOk == true) {
            resolve("server")
            when {
                r.status == 401 || r.status == 403 -> raise("auth", BAD, "Accès refusé par le serveur", "Le serveur répond « ${r.status} ». Abonnement suspendu ou adresse IP bloquée.", true)
                r.status >= 500 -> raise("auth", BAD, "Erreur du serveur", "Le serveur répond avec une erreur ${r.status}. Panne de leur côté.", true)
                else -> resolve("auth")
            }
            val ms = r.serverMs ?: 0
            if (ms > warn) slowCount++ else slowCount = 0
            if (slowCount >= 2) raise("latency", if (ms > warn * 2.5) BAD else WARN, "Serveur lent", "Le serveur prend $ms ms à répondre (normal : moins de ${warn / 2} ms). Attends-toi à des coupures.", ms > warn * 2.5)
            else if (slowCount == 0) resolve("latency")
            if (r.jitter > 600) raise("jitter", WARN, "Connexion instable", "Le temps de réponse varie beaucoup (±${r.jitter} ms).") else resolve("jitter")
        }
        val a = r.account
        if (a != null) {
            val now = System.currentTimeMillis()
            when {
                a.auth == 0 -> raise("acct", BAD, "Identifiants refusés", "Le serveur n’accepte plus ton nom d’utilisateur et ton mot de passe.", true)
                a.status.isNotEmpty() && a.status != "Active" -> raise("acct", BAD, "Abonnement inactif", "Statut du compte : « ${a.status} ».", true)
                a.exp != null && a.exp < now -> raise("acct", BAD, "Abonnement expiré", "Ton abonnement a expiré le ${Fmt.date(a.exp)}.", true)
                a.exp != null && a.exp - now < 7 * 86400_000L -> {
                    val d = ((a.exp - now) / 86400_000L + 1).toInt()
                    raise("acct", WARN, "Abonnement bientôt expiré", "Il te reste $d jour${if (d > 1) "s" else ""} (fin le ${Fmt.date(a.exp)}).", true)
                }
                else -> resolve("acct")
            }
            // Le serveur compte aussi ce que Flux joue en ce moment : on ne garde que les AUTRES appareils.
            val own = ownStreams()
            if (own > 0) ownAt = now
            val others = (a.active - own).coerceAtLeast(0)
            // pendant 2 min après la fin d'une chaîne ou d'un film, le serveur la compte encore : pas d'alerte
            val full = a.maxConn > 0 && others > 0 && others + maxOf(own, 1) > a.maxConn && now - ownAt > 120_000
            connsCount = if (full) connsCount + 1 else 0
            // deux mesures de suite : après un changement de chaîne, l'ancienne connexion reste comptée quelques secondes
            if (connsCount >= 2) raise("conns", WARN, if (others == 1) "Un autre appareil utilise ton compte" else "$others autres appareils utilisent ton compte",
                "Connexions : ${a.active}/${a.maxConn} au total, dont $own pour Flux. Une chaîne pourrait refuser de jouer tant que l’autre appareil regarde.")
            else if (connsCount == 0) resolve("conns")
        }
    }

    private fun checkStream() {
        val st = streamSource()?.stats()
        lastStream = st
        if (st == null || !st.active) { listOf("stall", "weak", "frames").forEach { resolve(it, true) }; onChange(); return }
        if (st.stalls2m >= 3) raise("stall", if (st.stalls2m >= 6) BAD else WARN, "Le flux coupe souvent", "${st.stalls2m} coupures dans les 2 dernières minutes sur ${currentName()}. ${cause()}")
        else if (st.stalls2m == 0) resolve("stall", true)
        if (st.playing && st.buffer < 0.6f && st.kbps in 1L..1499L) raise("weak", WARN, "Débit trop faible", "La chaîne arrive à ${"%.1f".format(st.kbps / 1000f)} Mb/s seulement. ${cause()}")
        else if (st.buffer > 1.5f) resolve("weak", true)
        if (st.total > 300 && st.dropped.toFloat() / st.total > 0.1f) raise("frames", WARN, "La Fire Stick a de la misère à suivre", "${st.dropped * 100 / st.total} % des images sont perdues. Ferme le multi-écran ou baisse la qualité.")
        onChange()
    }

    fun cause(): String {
        val r = last ?: return ""
        return when {
            r.serverOk == true && (r.serverMs ?: 0) > app.store.latencyWarn -> "Le serveur est lent : le problème vient probablement de ton fournisseur."
            r.serverOk == true -> "Le serveur répond bien : ça peut être la chaîne elle-même ou ton Wi-Fi."
            else -> ""
        }
    }

    fun streamError(msg: String?) = raise("dead", BAD, "Chaîne hors service", "${currentName()} ne répond pas après 3 essais (${msg ?: "?"}). ${cause()}")
    fun streamOk() = resolve("dead", true)
    fun channelChanged() = listOf("dead", "stall", "weak", "frames").forEach { resolve(it, true) }

    fun raise(key: String, level: Int, title: String, msg0: String, notify: Boolean = false) {
        val msg = Secret.mask(msg0)     // jamais d'identifiants dans une alerte ou une notification
        val prev = alerts[key]
        if (prev != null && prev.level == level && prev.title == title) { prev.msg = msg; onChange(); return }
        val a = Alert(key, level, title, msg)
        alerts[key] = a
        log.add(0, a); while (log.size > 80) log.removeAt(log.size - 1)
        onToast((if (level == BAD) "⛔ " else "⚠ ") + title)
        if (notify && app.store.notify) notify(title, msg, key.hashCode())
        onChange()
    }

    fun resolve(key: String, quiet: Boolean = false) {
        val a = alerts.remove(key) ?: return
        val secs = (System.currentTimeMillis() - a.at) / 1000
        log.add(0, Alert(key, OK, "Réglé : ${a.title}", "Problème terminé après ${if (secs < 60) "$secs s" else Fmt.dur(secs)}."))
        if (!quiet) {
            onToast("✓ ${a.title} : réglé")
            if (a.level == BAD && key in listOf("offline", "server", "dns") && app.store.notify) notify("Connexion rétablie", "${a.title} : c’est réglé.", key.hashCode())
        }
        onChange()
    }

    fun worst(): Int = alerts.values.maxOfOrNull { it.level } ?: 0

    private fun notify(title: String, msg: String, id: Int) {
        try {
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, "alerts") else Notification.Builder(ctx)
            b.setSmallIcon(R.drawable.ic_launcher).setContentTitle("Flux · $title").setContentText(msg)
                .setStyle(Notification.BigTextStyle().bigText(msg)).setAutoCancel(true)
            nm.notify(id, b.build())
        } catch (e: Exception) { }
    }
}
