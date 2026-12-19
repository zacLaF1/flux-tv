package xyz.flux.tv

import android.annotation.TargetApi
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Protection des infos de l'abonnement :
 * - le mot de passe (et un lien M3U, qui contient souvent les identifiants) est chiffré sur la Fire Stick
 *   avec une clé gardée par Android, qui ne peut pas sortir de l'appareil;
 * - tout texte affiché à l'écran, mis dans une alerte ou dans le rapport de plantage est masqué
 *   (nom d'utilisateur, mot de passe, liens de flux).
 */
object Secret {
    @Volatile private var words: List<String> = emptyList()

    /** À appeler quand la liste des abonnements change : ces mots seront masqués partout. */
    fun setProfiles(ps: List<Profile>) {
        words = ps.flatMap { listOf(it.username, it.password) }.filter { it.length >= 3 }.distinct().sortedByDescending { it.length }
    }

    private val query = Regex("(?i)\\b(username|password|user|pass|pwd|token)=([^&\\s\"'<>]+)")
    private val path = Regex("/(live|movie|series|timeshift)/([^/\\s]+)/([^/\\s]+)/")

    /** Le même texte, sans les identifiants. */
    fun mask(s: String?): String {
        if (s.isNullOrEmpty()) return ""
        var r = query.replace(s) { "${it.groupValues[1]}=•••" }
        r = path.replace(r) { "/${it.groupValues[1]}/•••/•••/" }
        for (w in words) r = r.replace(w, "•••")
        return r
    }

    private const val ALIAS = "flux-abonnement"

    /** Texte chiffré, ou null si l'appareil ne le permet pas (Android 5) : on garde alors le texte tel quel. */
    fun encrypt(plain: String): String? {
        if (plain.isEmpty() || Build.VERSION.SDK_INT < 23) return null
        return try { enc23(plain) } catch (e: Throwable) { null }
    }
    /** null si ce n'est pas un texte chiffré par Flux ou s'il ne peut plus être lu. */
    fun decrypt(s: String): String? {
        if (!s.startsWith("v1:") || Build.VERSION.SDK_INT < 23) return null
        return try { dec23(s) } catch (e: Throwable) { null }
    }

    @TargetApi(23)
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return g.generateKey()
    }
    @TargetApi(23)
    private fun enc23(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return "v1:" + Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }
    @TargetApi(23)
    private fun dec23(s: String): String {
        val parts = s.split(':'); require(parts.size == 3)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[1], Base64.NO_WRAP)))
        return String(c.doFinal(Base64.decode(parts[2], Base64.NO_WRAP)), Charsets.UTF_8)
    }
}
