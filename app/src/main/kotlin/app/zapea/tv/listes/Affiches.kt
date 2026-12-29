package app.zapea.tv.listes

import android.graphics.Bitmap
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Commence
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Titre

const val HAUTEUR_AFFICHE = 360
private const val CACHE_OCTETS = 16 * 1024 * 1024

/** Celle d'une fiche, montrée sur les deux tiers de la hauteur : en petit format, elle serait floue. */
private const val HAUTEUR_GRANDE = 720
private const val CACHE_GRANDES_OCTETS = 4 * 1024 * 1024

/** Affiches réduites, sans transparence : deux fois moins de mémoire, donc deux fois plus d'écrans gardés. */
class Affiches(
    private val donnees: Donnees,
    telechargement: Telechargement = telechargementImages(),
) {
    private val vignettes =
        Vignettes(donnees, telechargement, CACHE_OCTETS) { reduire(it, HAUTEUR_AFFICHE, Bitmap.Config.RGB_565) }

    private val grandes =
        Vignettes(donnees, telechargement, CACHE_GRANDES_OCTETS) {
            reduire(it, HAUTEUR_GRANDE, Bitmap.Config.ARGB_8888)
        }

    /** Nulle si elle manque ou ne se lit pas. Titre verrouillé sans [accord] : rien n'est même demandé. */
    suspend fun charger(
        titre: Titre,
        accord: Accord? = null,
        grande: Boolean = false,
    ): Bitmap? {
        val adresse = donnees.films.affiche(titre, accord) ?: return null
        return (if (grande) grandes else vignettes).charger(titre.liste, adresse)
    }

    /** Déjà en mémoire, petite ou grande : rien n'est demandé. Même règle pour un titre verrouillé. */
    suspend fun gardee(
        titre: Titre,
        accord: Accord? = null,
    ): Bitmap? {
        val adresse = donnees.films.affiche(titre, accord) ?: return null
        return grandes.gardee(adresse) ?: vignettes.gardee(adresse)
    }

    /** Celle d'un film commencé, gardée avec sa position. Verrouillé : rien n'est même demandé. */
    suspend fun charger(commence: Commence): Bitmap? {
        val adresse = donnees.positions.affiche(commence) ?: return null
        return vignettes.charger(commence.liste, adresse)
    }
}
