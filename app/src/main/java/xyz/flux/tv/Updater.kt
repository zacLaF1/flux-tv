package xyz.flux.tv

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** Mises à jour : compare avec la dernière version publiée sur GitHub, télécharge et lance l'installation. */
class Updater(private val act: MainActivity) {
    companion object {
        const val BASE = "https://github.com/zacLaF1/flux-tv/releases/download/latest"
    }
    var available: Int? = null
        private set
    var onChange: () -> Unit = {}

    val installed: Int get() = try {
        @Suppress("DEPRECATION")
        act.packageManager.getPackageInfo(act.packageName, 0).versionCode
    } catch (e: Exception) { 0 }

    val installedName: String get() = try { act.packageManager.getPackageInfo(act.packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }

    /** Adresse sans cache : GitHub et les réseaux gardent parfois l'ancienne version quelques minutes. */
    private fun fresh(name: String) = "$BASE/$name?t=${System.currentTimeMillis()}"

    /** Version publiée, avec 3 essais (juste après une publication, le fichier peut manquer quelques secondes). */
    private suspend fun remoteVersion(): Int? {
        repeat(3) { attempt ->
            val v = withContext(Dispatchers.IO) { try { Http.text(fresh("version.txt"), 15000).trim().toIntOrNull() } catch (e: Exception) { null } }
            if (v != null) return v
            kotlinx.coroutines.delay(3000L * (attempt + 1))
        }
        return null
    }

    /** Vérifie en arrière-plan. quiet = au démarrage (pas de message si tout est à jour). */
    fun check(quiet: Boolean) {
        act.scope.launch {
            val remote = remoteVersion()
            if (remote == null) { if (!quiet) act.toast("Impossible de vérifier les mises à jour (pas de connexion à GitHub). Réessaie dans un instant."); return@launch }
            available = if (remote > installed) remote else null
            onChange()
            if (available != null) {
                if (quiet) act.toast("⟳ Nouvelle version de Flux disponible : appuie sur « Mise à jour » en haut", 6000)
                else ask()
            } else if (!quiet) act.toast("Flux est à jour (version $installedName)")
        }
    }

    fun ask() {
        act.confirm("Nouvelle version de Flux disponible.\nTon abonnement, tes favoris et tes réglages sont gardés.\n\nLa télécharger et l’installer?", "Installer") { download() }
    }

    /** Fichier prêt, en attente de la permission d'installer : on reprend tout seul au retour. */
    private var pending: File? = null
    private var busy = false

    private fun download() {
        if (busy) return
        busy = true
        act.showLoading("Téléchargement de la mise à jour…")
        act.scope.launch {
            val f = File(act.getExternalFilesDir(null) ?: act.filesDir, "Flux-mise-a-jour.apk")
            var err = ""
            var ok = false
            // jusqu'à 3 essais : une coupure de Wi-Fi ou un fichier en cours de publication ne fait plus échouer la mise à jour
            for (attempt in 1..3) {
                if (attempt > 1) { act.showLoading("Téléchargement de la mise à jour… nouvel essai ($attempt/3)"); kotlinx.coroutines.delay(4000L * attempt) }
                err = withContext(Dispatchers.IO) { fetch(f) }
                if (err.isEmpty()) {
                    // le fichier doit être complet, lisible et plus récent que la version installée
                    val code = archiveVersion(f)
                    err = when {
                        code == null -> "fichier abîmé"
                        code <= installed -> "GitHub donne encore l’ancienne version"
                        else -> ""
                    }
                }
                if (err.isEmpty()) { ok = true; break }
            }
            act.hideLoading(); busy = false
            if (!ok) { f.delete(); act.toast("La mise à jour n’a pas pu être téléchargée ($err). Réessaie dans quelques minutes.", 7000); return@launch }
            install(f)
        }
    }

    /** Télécharge ; "" si tout est correct, sinon la raison. */
    private fun fetch(f: File): String {
        f.delete()
        return try {
            val c = Http.open(fresh("Flux-FireTV.apk"), 60000, gzip = false)
            try {
                if (c.responseCode !in 200..299) return "erreur ${c.responseCode}"
                val total = c.contentLength.toLong()
                var done = 0L; var lastPct = -1
                c.inputStream.use { inp ->
                    FileOutputStream(f).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) { lastPct = pct; act.runOnUiThread { act.showLoading("Téléchargement de la mise à jour… $pct %") } }
                            }
                        }
                    }
                }
                if (total > 0 && done != total) "téléchargement incomplet" else ""
            } finally { c.disconnect() }
        } catch (e: Exception) { "connexion coupée" }
    }

    private fun archiveVersion(f: File): Int? = try {
        @Suppress("DEPRECATION")
        act.packageManager.getPackageArchiveInfo(f.path, 0)?.versionCode
    } catch (e: Exception) { null }

    /** Au retour dans Flux (ex. : après avoir donné la permission) : on continue l'installation toute seule. */
    fun resume() {
        val f = pending ?: return
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) return
        pending = null
        if (f.exists()) install(f)
    }

    private fun install(f: File) {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            pending = f
            act.confirm("La Fire Stick doit autoriser Flux à installer des mises à jour (une seule fois).\n\nDans l’écran qui va s’ouvrir, active Flux, puis fais Retour : l’installation continuera toute seule.", "Ouvrir le réglage") {
                try {
                    act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
                } catch (e: Exception) {
                    act.toast("Va dans Paramètres → Ma Fire TV → Options pour les développeurs → Installer des applications inconnues, et active Flux. Reviens ensuite dans Flux.", 9000)
                }
            }
            return
        }
        try {
            val uri = if (Build.VERSION.SDK_INT >= 24) FileProvider.getUriForFile(act, "${act.packageName}.files", f) else Uri.fromFile(f)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            act.startActivity(i)
        } catch (e: Exception) {
            act.toast("Impossible d’ouvrir l’installation : ${e.message}")
        }
    }
}
