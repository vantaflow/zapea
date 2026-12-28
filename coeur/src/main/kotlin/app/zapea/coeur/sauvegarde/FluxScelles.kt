package app.zapea.coeur.sauvegarde

import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal const val BLOC = 64 * 1024
internal const val SCEAU = 16
private const val NONCE = 12
private const val RANG_NUMERO = 7
private const val RANG_FIN = 11

/** Le numéro du bloc et sa marque de fin : un bloc déplacé, répété ou coupé ne s'ouvre plus. */
internal fun nonce(
    numero: Int,
    dernier: Boolean,
): ByteArray {
    val octets = ByteBuffer.allocate(NONCE).putInt(RANG_NUMERO, numero)
    return octets.put(RANG_FIN, if (dernier) 1 else 0).array()
}

private fun moteur(
    mode: Int,
    cle: SecretKey,
    nonce: ByteArray,
    enTete: ByteArray,
): Cipher {
    val moteur = Cipher.getInstance("AES/GCM/NoPadding")
    moteur.init(mode, cle, GCMParameterSpec(SCEAU * 8, nonce))
    moteur.updateAAD(enTete)
    return moteur
}

internal fun sceller(
    cle: SecretKey,
    nonce: ByteArray,
    enTete: ByteArray,
    clair: ByteArray,
    taille: Int = clair.size,
): ByteArray = moteur(Cipher.ENCRYPT_MODE, cle, nonce, enTete).doFinal(clair, 0, taille)

/** Fermer sans [terminer] laisse un fichier sans fin, donc refusé à la lecture. */
internal class SortieScellee(
    private val sortie: OutputStream,
    private val cle: SecretKey,
    private val enTete: ByteArray,
) : OutputStream() {
    private val clair = ByteArray(BLOC)
    private var taille = 0
    private var numero = 0

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        var fait = 0
        while (fait < len) {
            // Un bloc plein attend la suite : lui seul saura s'il est le dernier.
            if (taille == BLOC) envoyer(dernier = false)
            val morceau = minOf(BLOC - taille, len - fait)
            b.copyInto(clair, taille, off + fait, off + fait + morceau)
            taille += morceau
            fait += morceau
        }
    }

    fun terminer() = envoyer(dernier = true)

    private fun envoyer(dernier: Boolean) {
        sortie.write(sceller(cle, nonce(numero, dernier), enTete, clair, taille))
        numero++
        taille = 0
    }
}

/** Ne livre un octet qu'une fois son bloc contrôlé, et ne finit que sur un bloc marqué comme dernier. */
internal class EntreeScellee(
    private val flux: InputStream,
    private val cle: SecretKey,
    private val enTete: ByteArray,
    private var reste: Long = SAUVEGARDE_MAX,
) : InputStream() {
    private val scelle = ByteArray(BLOC + SCEAU)
    private var clair = ByteArray(0)
    private var position = 0
    private var numero = 0
    private var fini = false

    /** Premier octet du bloc à venir, lu d'avance pour reconnaître la fin. */
    private var avance = -2

    override fun read(): Int {
        val un = ByteArray(1)
        return if (read(un, 0, 1) < 0) -1 else un[0].toInt() and 0xff
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        if (len == 0) return 0
        while (position == clair.size) {
            if (fini) return -1
            charger()
        }
        val morceau = minOf(len, clair.size - position)
        clair.copyInto(b, off, position, position + morceau)
        position += morceau
        return morceau
    }

    private fun charger() {
        if (avance == -2) avance = flux.read()
        var taille = 0
        if (avance >= 0) scelle[taille++] = avance.toByte()
        while (taille in 1 until scelle.size) {
            val lus = flux.read(scelle, taille, scelle.size - taille)
            if (lus < 0) break
            taille += lus
        }
        avance = if (taille == scelle.size) flux.read() else -1
        if (taille < SCEAU) refuser()
        reste -= taille
        if (reste < 0) throw EchecSauvegarde(CauseSauvegarde.TROP_GROS)
        val dernier = avance < 0
        clair =
            try {
                moteur(Cipher.DECRYPT_MODE, cle, nonce(numero, dernier), enTete).doFinal(scelle, 0, taille)
            } catch (_: GeneralSecurityException) {
                throw EchecSauvegarde(CauseSauvegarde.REFUSE)
            }
        position = 0
        numero++
        fini = dernier
    }
}
