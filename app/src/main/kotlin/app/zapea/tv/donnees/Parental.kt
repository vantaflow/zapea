package app.zapea.tv.donnees

import android.os.SystemClock
import app.zapea.coeur.parental.Tentatives
import app.zapea.coeur.parental.codeJuste
import app.zapea.coeur.parental.empreinteCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.SecureRandom

internal const val CODE_PARENTAL = "parental_code"
private const val TENTATIVES = "parental_essais"
private const val SEL_OCTETS = 16

/** Preuve qu'un bon code vient d'être saisi. Rien d'autre dans l'application ne peut en fabriquer. */
sealed interface Accord

private class BonCode : Accord

sealed interface Reponse {
    class Bon(
        val accord: Accord,
    ) : Reponse

    data class Faux(
        val restantes: Int,
    ) : Reponse

    data class Attendre(
        val ms: Long,
    ) : Reponse
}

/** Ce qui est gardé à la place du code. */
internal fun empreinteNeuve(code: String): String {
    val sel = ByteArray(SEL_OCTETS).also { SecureRandom().nextBytes(it) }
    return empreinteCode(code, sel)
}

/** Code parental. [horloge] : temps écoulé depuis le démarrage de l'appareil, que personne ne peut régler. */
class Parental(
    private val donnees: Donnees,
    private val horloge: () -> Long = SystemClock::elapsedRealtime,
) {
    private val verrou = Mutex()

    suspend fun existe(): Boolean = donnees.reglage(CODE_PARENTAL) != null

    /** Temps avant le prochain essai permis, ou 0. */
    suspend fun attente(): Long = tentatives().attente(horloge())

    /** L'erreur est écrite avant la vérification : couper l'application au bon moment ne rend pas un essai. */
    suspend fun essayer(code: String): Reponse =
        withContext(Dispatchers.Default + NonCancellable) {
            verrou.withLock {
                val avant = tentatives()
                val attente = avant.attente(horloge())
                if (attente > 0) return@withLock Reponse.Attendre(attente)
                val apres = avant.compter(horloge())
                donnees.regler(TENTATIVES, apres.enTexte())
                val garde = donnees.reglage(CODE_PARENTAL)
                when {
                    garde != null && codeJuste(code, garde) -> {
                        donnees.regler(TENTATIVES, null)
                        Reponse.Bon(BonCode())
                    }
                    apres.bloqueA != null -> Reponse.Attendre(apres.attente(horloge()))
                    else -> Reponse.Faux(apres.restantes)
                }
            }
        }

    /** Premier code, ou nouveau code avec [accord]. Nul si un code existe déjà et qu'aucun accord n'est donné. */
    suspend fun choisir(
        code: String,
        accord: Accord?,
    ): Accord? =
        withContext(Dispatchers.Default + NonCancellable) {
            verrou.withLock {
                if (accord == null && existe()) return@withLock null
                donnees.regler(CODE_PARENTAL, empreinteNeuve(code))
                accord ?: BonCode()
            }
        }

    private suspend fun tentatives() = Tentatives.depuis(donnees.reglage(TENTATIVES))
}
