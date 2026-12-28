package app.zapea.coeur.sauvegarde

import app.zapea.coeur.secrets.pbkdf2
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.text.Normalizer
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

const val ITERATIONS = 600_000
const val MOT_DE_PASSE_MIN = 8
const val SAUVEGARDE_MAX = 300_000_000L
val ITERATIONS_PERMISES = 100_000..2_000_000

private const val FORMAT: Short = 1
private const val SEL = 16
private const val EN_TETE = 30
private val SIGNATURE = "ZAPEASAV".toByteArray()

/** [REFUSE] : mot de passe faux ou fichier abîmé, impossible à distinguer. */
enum class CauseSauvegarde { ETRANGER, PLUS_RECENT, REFUSE, TROP_GROS, COUPE, EMPLACEMENT, ENREGISTREMENT }

/** Sans message ni cause d'origine : ils pourraient citer le contenu. */
class EchecSauvegarde(
    val raison: CauseSauvegarde,
) : IOException()

/** Signature, format, itérations et sel. Scellé avec chaque bloc. */
internal class EnTete(
    val octets: ByteArray,
) {
    private val lu = ByteBuffer.wrap(octets)
    private val iterations: Int get() = lu.getInt(SIGNATURE.size + 2)

    /** À appeler avant tout calcul : un fichier piégé pourrait demander des heures de travail. */
    fun verifier() {
        val format = lu.getShort(SIGNATURE.size)
        val raison =
            when {
                !octets.copyOf(SIGNATURE.size).contentEquals(SIGNATURE) || format < 1 -> CauseSauvegarde.ETRANGER
                format > FORMAT -> CauseSauvegarde.PLUS_RECENT
                iterations !in ITERATIONS_PERMISES -> CauseSauvegarde.REFUSE
                else -> null
            }
        if (raison != null) throw EchecSauvegarde(raison)
    }

    fun cle(
        motDePasse: String,
        avancer: () -> Unit,
    ): SecretKey {
        // Un même « é » peut s'écrire de deux façons selon le clavier.
        val secret = Normalizer.normalize(motDePasse, Normalizer.Form.NFC).toByteArray()
        if (secret.isEmpty()) throw EchecSauvegarde(CauseSauvegarde.REFUSE)
        val sel = octets.copyOfRange(EN_TETE - SEL, EN_TETE)
        return SecretKeySpec(pbkdf2(secret, sel, iterations, avancer = avancer), "AES")
    }

    companion object {
        /** [hasard] remplit le sel, neuf à chaque fichier : une clé ne sert donc jamais deux fois. */
        fun neuf(
            iterations: Int,
            hasard: (ByteArray) -> Unit,
        ): EnTete {
            require(iterations in ITERATIONS_PERMISES)
            val sel = ByteArray(SEL).also(hasard)
            val octets = ByteBuffer.allocate(EN_TETE).put(SIGNATURE).putShort(FORMAT)
            octets.putInt(iterations).put(sel)
            return EnTete(octets.array())
        }

        fun lire(flux: InputStream): EnTete {
            val octets = ByteArray(EN_TETE)
            try {
                DataInputStream(flux).readFully(octets)
            } catch (_: EOFException) {
                throw EchecSauvegarde(CauseSauvegarde.ETRANGER)
            }
            return EnTete(octets).also { it.verifier() }
        }
    }
}
