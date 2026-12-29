package app.zapea.tv.donnees

import app.zapea.coeur.lecture.aMarquerVu
import app.zapea.coeur.lecture.aReprendre
import app.zapea.coeur.lecture.dureeSure
import app.zapea.coeur.lecture.positionSure
import app.zapea.coeur.listes.Episode
import app.zapea.coeur.listes.Trace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Films commencés relus au plus : les plus anciens ne se montrent plus. */
private const val COMMENCES_MAX = 100

/** Un film rangé partout ne doit pas faire recharger tout le catalogue. */
private const val CATEGORIES_MAX = 3

/** [dureeMs] à 0 : inconnue. */
data class Avancement(
    val positionMs: Long,
    val dureeMs: Long,
    val vu: Boolean,
) {
    /** Vrai s'il faut proposer « Reprendre à… », même pour un film déjà vu qu'on regarde de nouveau. */
    val aReprendre: Boolean get() = aReprendre(positionMs, dureeMs)
}

/** Rang de l'épisode à proposer : le premier commencé, sinon celui qui suit le dernier vu, sinon le premier. */
fun aRegarder(avancements: List<Avancement?>): Int {
    val commence = avancements.indexOfFirst { it?.aReprendre == true }
    if (commence >= 0) return commence
    val suivant = avancements.indexOfLast { it?.vu == true } + 1
    return if (suivant < avancements.size) suivant else 0
}

/** Où en est chaque film et chaque épisode, sur cette télé. */
class DonneesPositions internal constructor(
    private val requetes: RequetesPositions,
    private val coffre: Coffre,
    private val horloge: () -> Long,
) {
    private val ecritures = MutableStateFlow(0)

    /** Change à chaque position gardée. */
    val changements: StateFlow<Int> = ecritures

    /** Nul si la vidéo n'a jamais été commencée. Ne dit que des durées : aucun verrou à demander. */
    suspend fun avancement(video: Video): Avancement? {
        val empreinte = if (video.episode == null) video.titre.empreinte else ""
        val ligne = requetes.position(video.liste, video.episode ?: video.titre.cle, empreinte)
        return ligne?.let { Avancement(it.position, it.duree, it.vu) }
    }

    /** Celui de chaque épisode de la fiche, dans le même ordre ; nul pour ceux jamais commencés. */
    suspend fun avancements(
        serie: Titre,
        episodes: List<Episode>,
    ): List<Avancement?> {
        val lignes = requetes.avancements(serie.liste, serie.cle)
        val exactes = lignes.associateBy { Trace(it.cle, it.empreinte) }
        val parAdresse = lignes.filter { it.empreinte.isNotEmpty() }.associateBy { it.empreinte }
        // Le nom seul ne suffit que si l'ancienne adresse a quitté la liste, comme pour un film.
        val presentes = episodes.mapTo(mutableSetOf()) { Trace(it.cle, it.empreinte) }
        val parNom = exactes.filterKeys { it !in presentes }.values.associateBy { it.cle }
        return episodes.map {
            val ligne = exactes[Trace(it.cle, it.empreinte)] ?: parAdresse[it.empreinte] ?: parNom[it.cle]
            ligne?.let { trouvee -> Avancement(trouvee.position, trouvee.duree, trouvee.vu) }
        }
    }

    /** Films et épisodes à reprendre, les plus récents d'abord. Un titre verrouillé y est sans son nom. */
    suspend fun commences(nombre: Int): List<Commence> {
        val lus = requetes.commences(COMMENCES_MAX)
        return lus.filter { aReprendre(it.position, it.duree) }.take(nombre)
    }

    /** Nulle s'il n'y en a pas, ou si le titre est verrouillé et que l'[accord] manque. */
    suspend fun affiche(
        commence: Commence,
        accord: Accord? = null,
    ): String? =
        withContext(Dispatchers.IO) {
            val ligne = requetes.affiche(commence.liste, commence.cle, commence.empreinte)
            val permise = ligne?.takeIf { accord != null || !it.verrouille }
            permise?.affiche?.let { coffre.lire()?.dechiffrer(AFFICHE, it) }
        }

    /** Où recharger ce film quand son catalogue n'est plus gardé ; aucune si sa catégorie a disparu. */
    suspend fun categories(commence: Commence): List<Long> =
        requetes.categories(commence.liste, commence.cle, commence.empreinte, CATEGORIES_MAX)

    /** Lève une erreur de la base si la mémoire est pleine. [finie] : le lecteur est arrivé au bout. */
    suspend fun garder(
        video: Video,
        positionMs: Long,
        dureeMs: Long,
        finie: Boolean,
    ) {
        val duree = dureeSure(dureeMs, positionMs)
        val position = positionSure(positionMs, duree)
        // Une durée annoncée puis démentie : ce qui vient de finir n'est pas ce film.
        val finCrue = finie && (dureeMs <= 0 || duree > 0)
        requetes.garder(AGarder(video, position, duree, aMarquerVu(position, duree, finCrue), horloge()))
        ecritures.update { it + 1 }
    }
}
