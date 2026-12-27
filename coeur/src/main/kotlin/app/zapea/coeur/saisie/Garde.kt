package app.zapea.coeur.saisie

import java.security.MessageDigest
import java.security.SecureRandom

const val VALIDITE_MS = 600_000L
private const val ERREURS_MAX = 5
private const val CHIFFRES = 6
private val FORME = Regex("\\d{$CHIFFRES}")

enum class Fermeture { CODES_FAUX, EXPIRE, UTILISE, QUITTE }

enum class Essai { BON, FAUX, FERME }

fun codeAuHasard(): String = SecureRandom().nextInt(1_000_000).toString().padStart(CHIFFRES, '0')

/** Code à usage unique : cinq erreurs en tout, quel que soit le téléphone, et dix minutes. */
class Garde(
    private val code: String,
    private val horloge: () -> Long,
) {
    private val ouverteA = horloge()
    private var erreurs = 0
    private var fin: Fermeture? = null

    /** Nulle tant que le code peut encore servir. */
    @Synchronized
    fun fermeture(): Fermeture? {
        if (fin == null && horloge() - ouverteA >= VALIDITE_MS) fin = Fermeture.EXPIRE
        return fin
    }

    /** [consommer] : un bon code ne servira plus. Un code absent ou sans six chiffres est refusé sans être compté. */
    @Synchronized
    fun essayer(
        propose: String?,
        consommer: Boolean,
    ): Essai {
        if (fermeture() != null) return Essai.FERME
        if (propose == null || !propose.matches(FORME)) return Essai.FAUX
        if (!MessageDigest.isEqual(propose.toByteArray(), code.toByteArray())) {
            if (++erreurs >= ERREURS_MAX) fin = Fermeture.CODES_FAUX
            return Essai.FAUX
        }
        if (consommer) fin = Fermeture.UTILISE
        return Essai.BON
    }

    @Synchronized
    fun fermer(raison: Fermeture) {
        if (fermeture() == null) fin = raison
    }
}
