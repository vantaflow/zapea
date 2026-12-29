package app.zapea.tv.donnees

import app.zapea.coeur.listes.Trace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Un favori rangé partout ne doit pas faire recharger tout le catalogue. */
private const val CATEGORIES_MAX = 3

/**
 * Films et séries favoris, copiés du catalogue avec leurs verrous : ils se montrent et se protègent même une fois leur
 * catégorie purgée. Partent avec leur liste, ou avec son compte.
 */
class DonneesFavoris internal constructor(
    private val requetes: RequetesPositions,
    private val coffre: Coffre,
    private val horloge: () -> Long,
) {
    private val ecritures = MutableStateFlow(0)

    /** Change à chaque favori posé ou retiré. */
    val changements: StateFlow<Int> = ecritures

    /** Favoris des listes actives. [serie] : séries seulement, ou films seulement ; nul : les deux. */
    suspend fun nombre(serie: Boolean? = null): Int = requetes.nombreFavoris(serie)

    /**
     * Le dernier ajouté d'abord. Un titre verrouillé y a sa place, sans nom, ni année, ni note. L'ordre rendu n'est
     * pas celui d'une catégorie : pour ouvrir l'un d'eux, passer par [DonneesCatalogue.titre].
     */
    suspend fun page(
        serie: Boolean?,
        depuis: Int,
        nombre: Int,
    ): List<Titre> = requetes.pageFavoris(serie, depuis, nombre)

    /** Place de [titre] dans [page], ou nulle s'il n'est plus favori. */
    suspend fun rang(
        serie: Boolean?,
        titre: Titre,
    ): Int? = requetes.rangFavori(serie, titre.liste, titre.cle, titre.empreinte)

    /** Vrai aussi pour un film M3U renommé ou déplacé depuis. */
    suspend fun est(titre: Titre): Boolean = requetes.favori(titre.liste, titre.cle, titre.empreinte) != null

    /** Faux si le catalogue ne garde plus ce titre : il n'y a rien à copier. */
    suspend fun poser(titre: Titre): Boolean {
        val pose = requetes.poserFavori(titre.liste, titre.cle, titre.empreinte, horloge())
        ecritures.update { it + 1 }
        return pose
    }

    suspend fun retirer(titre: Titre) {
        requetes.retirerFavori(titre.liste, titre.cle, titre.empreinte)
        ecritures.update { it + 1 }
    }

    /** Nulle s'il n'y en a pas, ou si le favori est verrouillé et que l'[accord] manque. */
    suspend fun affiche(
        titre: Titre,
        accord: Accord? = null,
    ): String? =
        withContext(Dispatchers.IO) {
            val ligne = requetes.afficheFavori(titre.liste, titre.cle, titre.empreinte)
            val permise = ligne?.takeIf { accord != null || !it.verrouille }
            permise?.affiche?.let { coffre.lire()?.dechiffrer(AFFICHE, it) }
        }

    /** Où recharger ce titre quand le catalogue ne le garde plus ; aucune si sa catégorie a disparu. */
    suspend fun categories(
        liste: Long,
        trace: Trace,
    ): List<Long> = requetes.categoriesFavori(liste, trace.cle, trace.empreinte, CATEGORIES_MAX)
}
