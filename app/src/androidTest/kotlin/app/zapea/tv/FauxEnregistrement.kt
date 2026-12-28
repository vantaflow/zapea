package app.zapea.tv

import app.zapea.coeur.lecture.Usage
import app.zapea.tv.lecture.Gardien
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private const val ACCORD_MS = 10_000L

/** Demande une place comme le fera un enregistrement : hors de l'écran et du fil principal, jusqu'à [finir]. */
class FauxEnregistrement(
    gardien: Gardien,
    liste: Long,
) {
    private val reponse = CompletableDeferred<Boolean>()
    private val travail =
        CoroutineScope(Dispatchers.Default).launch {
            gardien.tenir(liste, Usage.ENREGISTREMENT, fermer = {}, sansPlace = { reponse.complete(false) }) {
                reponse.complete(true)
                awaitCancellation()
            }
        }

    /** Faux si la place est refusée. */
    suspend fun accorde(): Boolean = withTimeout(ACCORD_MS) { reponse.await() }

    suspend fun finir() = travail.cancelAndJoin()
}
