package app.zapea.coeur.secrets

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val VERSION: Byte = 1
private const val NONCE = 12
private const val SCEAU = 16
private const val DEBUT = 1 + NONCE

/**
 * Chiffre les textes gardés sur l'appareil : version, nonce au hasard, puis texte chiffré et son sceau.
 * [empreintes] : clé venue d'une sauvegarde, pour que favoris et verrous retrouvent leurs chaînes.
 */
class Chiffre(
    cle: ByteArray,
    empreintes: ByteArray? = null,
) {
    private val hasard = SecureRandom()
    private val cleAes = SecretKeySpec(cle, "AES")

    /** Secrète : elle permettrait de deviner les adresses. */
    val cleEmpreinte: ByteArray = empreintes ?: hmac(SecretKeySpec(cle, HMAC), "zapea-empreinte")

    /** [usage] est scellé avec le texte : un secret d'un usage ne se lit pas comme un autre. */
    fun chiffrer(
        usage: String,
        clair: String,
    ): ByteArray {
        val nonce = ByteArray(NONCE).also(hasard::nextBytes)
        return byteArrayOf(VERSION) + nonce + moteur(Cipher.ENCRYPT_MODE, nonce, usage).doFinal(clair.toByteArray())
    }

    /** Nul si le secret est abîmé, d'un autre usage ou d'une autre clé. */
    fun dechiffrer(
        usage: String,
        secret: ByteArray,
    ): String? {
        if (secret.size < DEBUT + SCEAU || secret[0] != VERSION) return null
        val nonce = secret.copyOfRange(1, DEBUT)
        return try {
            String(moteur(Cipher.DECRYPT_MODE, nonce, usage).doFinal(secret, DEBUT, secret.size - DEBUT))
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    /** Repère stable pour rapprocher deux adresses, impossible à deviner sans la clé. */
    fun empreinte(repere: String): String =
        hmac(SecretKeySpec(cleEmpreinte, HMAC), repere).joinToString("") { "%02x".format(it) }

    private fun moteur(
        mode: Int,
        nonce: ByteArray,
        usage: String,
    ): Cipher {
        val moteur = Cipher.getInstance("AES/GCM/NoPadding")
        moteur.init(mode, cleAes, GCMParameterSpec(SCEAU * 8, nonce))
        moteur.updateAAD(byteArrayOf(VERSION) + usage.toByteArray())
        return moteur
    }

    private companion object {
        const val HMAC = "HmacSHA256"

        fun hmac(
            cle: SecretKeySpec,
            texte: String,
        ): ByteArray = Mac.getInstance(HMAC).apply { init(cle) }.doFinal(texte.toByteArray())
    }
}
