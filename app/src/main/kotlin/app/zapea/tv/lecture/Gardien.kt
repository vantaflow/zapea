package app.zapea.tv.lecture

import app.zapea.coeur.lecture.Tenue
import app.zapea.coeur.lecture.Usage
import app.zapea.coeur.lecture.aFermer
import app.zapea.coeur.listes.Abonnement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val LENTE = "Connexion lente à se fermer"

/** Connexion vidéo ouverte. Jamais donnée à l'appelant : une annulation, juste après, la perdrait. */
private class Place(
    override val abonnement: Abonnement,
    override val usage: Usage,
) : Tenue {
    /** Reprise par cet usage, ou nul si elle finit d'elle-même. Le premier qui le dit l'emporte. */
    val depart = CompletableDeferred<Usage?>()

    /** Finie une fois la connexion vraiment coupée. */
    val rendue = Job()

    /** Vrai si [demande] doit attendre qu'elle soit rendue. */
    fun gene(demande: Place): Boolean =
        abonnement == demande.abonnement || (usage == Usage.LECTURE && demande.usage == Usage.LECTURE)
}

/**
 * Seul à dire si une connexion vidéo peut s'ouvrir (D-39) : jamais plus que l'abonnement n'en permet. Un seul pour
 * toute l'application. Une place est une connexion ouverte, rendue une fois la connexion coupée.
 */
class Gardien(
    private val abonnement: suspend (Long) -> Abonnement,
    private val noter: (String, Throwable?) -> Unit,
    /** Une fermeture bloquée ne doit pas priver de toute vidéo. */
    private val attenteMs: Long = 2_000,
) {
    private val unSeul = Mutex()

    /** Dans l'ordre d'ouverture. */
    private val places = MutableStateFlow(emptyList<Place>())

    /** Vrai tant qu'une connexion vidéo est ouverte, pour regarder ou pour enregistrer. */
    val occupe: Flow<Boolean> = places.map { it.isNotEmpty() }.distinctUntilChanged()

    /**
     * Ferme ce qui se regarde, et rend la main une fois tout coupé : la dernière position de chaque vidéo est alors en
     * route. Comme pour une vidéo remplacée par une autre, rien ne repart seul. Un enregistrement continue.
     */
    suspend fun arreterLectures() =
        unSeul.withLock {
            val lectures = places.value.filter { it.usage == Usage.LECTURE }
            lectures.forEach { it.depart.complete(Usage.LECTURE) }
            withTimeoutOrNull(attenteMs) { lectures.forEach { it.rendue.join() } } ?: noter(LENTE, null)
        }

    /**
     * Fait [action] avec une place, une fois fermé ce qu'elle remplace. [fermer] coupe la connexion et ne rend la main
     * qu'une fois coupée : appelé quelle que soit la fin de [action], sur le fil de l'appelant, et avant de rendre la
     * place. [sansPlace] : place refusée, ou reprise par cet usage. Jamais l'un dans l'autre.
     */
    suspend fun <R> tenir(
        liste: Long,
        usage: Usage,
        fermer: suspend () -> Unit,
        sansPlace: (par: Usage) -> R,
        action: suspend () -> R,
    ): R {
        val place = prendre(liste, usage) ?: return sansPlace(Usage.ENREGISTREMENT)
        val fait =
            try {
                coroutineScope {
                    val travail = coroutineContext.job
                    place.depart.invokeOnCompletion { travail.cancel() }
                    Result.success(action())
                }
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (!place.depart.isCompleted) throw e
                null
            } finally {
                withContext(NonCancellable) { rendre(place, fermer) }
            }
        // Annulée pendant sa fermeture : une autre vidéo est peut-être déjà demandée, rien ne doit plus être dit.
        currentCoroutineContext().ensureActive()
        val par = place.depart.await() ?: return checkNotNull(fait).getOrThrow()
        return sansPlace(par)
    }

    /** Nulle si des enregistrements occupent tout. Rien ne suspend entre l'inscription de la place et son retour. */
    private suspend fun prendre(
        liste: Long,
        usage: Usage,
    ): Place? =
        unSeul.withLock {
            val demandee = Place(abonnement(liste), usage)
            // Celles qui partent déjà ne font jamais refuser, mais il faut les attendre.
            val (partantes, tenues) = places.value.partition { it.depart.isCompleted }
            val cedees = aFermer(tenues, demandee) ?: return@withLock null
            cedees.forEach { it.depart.complete(usage) }
            val attendues = (partantes.filter { it.gene(demandee) } + cedees).toSet()
            withTimeoutOrNull(attenteMs) { attendues.forEach { it.rendue.join() } } ?: noter(LENTE, null)
            places.update { it - attendues + demandee }
            demandee
        }

    /** Ne prend pas le verrou : celui qui le tient attend justement cette place. */
    private suspend fun rendre(
        place: Place,
        fermer: suspend () -> Unit,
    ) {
        place.depart.complete(null)
        try {
            withTimeoutOrNull(attenteMs) { fermer() } ?: noter(LENTE, null)
        } finally {
            places.update { it - place }
            place.rendue.complete()
        }
    }
}
