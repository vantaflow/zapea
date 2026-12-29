package app.zapea.tv.ecrans

import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.Trace
import app.zapea.tv.donnees.Commence
import app.zapea.tv.donnees.Titre
import app.zapea.tv.donnees.TitreTrouve

/**
 * Titre choisi ailleurs que dans la grille de sa catégorie. Ce n'est qu'un repère : tout est relu dans la base quand il
 * s'ouvre, verrou compris. En mémoire seulement : la clé d'un film M3U contient son nom.
 */
internal sealed interface Vise {
    val liste: Long

    /** Du film, ou de la série d'un épisode. */
    val trace: Trace
    val serie: Boolean

    /** L'écran d'où l'on vient le cachait : le code est demandé, même si la grille le montre maintenant. */
    val verrouille: Boolean

    /** Commencé : la vidéo part aussitôt, là où elle en est. */
    class Reprise(
        val commence: Commence,
    ) : Vise {
        override val liste get() = commence.liste
        override val trace: Trace
            get() = Trace(commence.titre, if (commence.titre == commence.cle) commence.empreinte else "")
        override val serie get() = commence.serie
        override val verrouille get() = commence.verrouille
    }

    /** Favori, ou trouvé par la recherche : sa fiche s'ouvre. [categorie] : où il a été trouvé, si on le sait. */
    class Fiche(
        override val liste: Long,
        override val trace: Trace,
        override val serie: Boolean,
        override val verrouille: Boolean,
        val categorie: Long? = null,
    ) : Vise
}

/** Pour un favori. */
internal fun Titre.vise() = Vise.Fiche(liste, trace, serie, verrouille)

internal fun TitreTrouve.vise() = Vise.Fiche(liste, trace, sorte == Sorte.SERIE, verrouille = false, categorie)

/** Le même titre, au nom près : de quoi demander le code avant de le chercher chez le fournisseur. */
internal fun Vise.sansNom() =
    Titre(
        id = 0,
        liste = liste,
        cle = trace.cle,
        empreinte = trace.empreinte,
        conteneur = "",
        ordre = 0,
        verrouille = true,
        nom = "",
        annee = null,
        note = null,
    )
