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

    /** Vérifie en arrière-plan. quiet = au démarrage (pas de message si tout est à jour). */
    fun check(quiet: Boolean) {
        act.scope.launch {
            val remote = withContext(Dispatchers.IO) {
                try { Http.text("$BASE/version.txt", 15000).trim().toIntOrNull() } catch (e: Exception) { null }
            }
            if (remote == null) { if (!quiet) act.toast("Impossible de vérifier les mises à jour (pas de connexion à GitHub)"); return@launch }
            available = if (remote > installed) remote else null
            onChange()
            if (available != null) {
                if (quiet) act.toast("⟳ Nouvelle version de Flux disponible : va dans « Mise à jour » dans le menu", 6000)
                else ask()
            } else if (!quiet) act.toast("Flux est à jour (version $installedName)")
        }
    }

    fun ask() {
        act.confirm("Nouvelle version de Flux disponible.\nTon abonnement, tes favoris et tes réglages sont gardés.\n\nLa télécharger et l’installer?", "Installer") { download() }
    }

    private fun download() {
        act.showLoading("Téléchargement de la mise à jour…")
        act.scope.launch {
            val f = File(act.getExternalFilesDir(null) ?: act.filesDir, "Flux-mise-a-jour.apk")
            val ok = withContext(Dispatchers.IO) {
                try {
                    val c = Http.open("$BASE/Flux-FireTV.apk", 60000)
                    try {
                        if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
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
                    } finally { c.disconnect() }
                    true
                } catch (e: Exception) { false }
            }
            act.hideLoading()
            if (!ok) { act.toast("Le téléchargement a échoué. Réessaie dans un instant."); return@launch }
            install(f)
        }
    }

    private fun install(f: File) {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            act.confirm("La Fire Stick doit autoriser Flux à installer des mises à jour.\n\nDans l’écran qui va s’ouvrir, active Flux, puis reviens et appuie encore sur « Mise à jour ».", "Ouvrir le réglage") {
                try {
                    act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
                } catch (e: Exception) {
                    act.toast("Va dans Paramètres → Ma Fire TV → Options pour les développeurs → Installer des applications inconnues, et active Flux.", 9000)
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
