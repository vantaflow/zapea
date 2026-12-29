package app.zapea.tv.listes

import android.graphics.Bitmap
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Commence
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Titre

const val HAUTEUR_AFFICHE = 360
private const val CACHE_OCTETS = 16 * 1024 * 1024

/** Affiches réduites, sans transparence : deux fois moins de mémoire, donc deux fois plus d'écrans gardés. */
class Affiches(
    private val donnees: Donnees,
    telechargement: Telechargement = telechargementImages(),
) {
    private val vignettes =
        Vignettes(donnees, telechargement, CACHE_OCTETS) { reduire(it, HAUTEUR_AFFICHE, Bitmap.Config.RGB_565) }

    /** Nulle si elle manque ou ne se lit pas. Titre verrouillé sans [accord] : rien n'est même demandé. */
    suspend fun charger(
        titre: Titre,
        accord: Accord? = null,
    ): Bitmap? {
        val adresse = donnees.films.affiche(titre, accord) ?: return null
        return vignettes.charger(titre.liste, adresse)
    }

    /** Celle d'un film commencé, gardée avec sa position. Verrouillé : rien n'est même demandé. */
    suspend fun charger(commence: Commence): Bitmap? {
        val adresse = donnees.positions.affiche(commence) ?: return null
        return vignettes.charger(commence.liste, adresse)
    }
}
