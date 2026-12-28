package app.zapea.tv.listes

import android.graphics.Bitmap
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Donnees

const val COTE_LOGO = 96
private const val CACHE_OCTETS = 8 * 1024 * 1024

/** Logos des chaînes, réduits. */
class Logos(
    private val donnees: Donnees,
    telechargement: Telechargement = telechargementImages(),
) {
    private val vignettes =
        Vignettes(donnees, telechargement, CACHE_OCTETS) { reduire(it, COTE_LOGO, Bitmap.Config.ARGB_8888) }

    /** Nul s'il n'y a pas de logo, ou s'il ne peut pas être lu. */
    suspend fun charger(chaine: Chaine): Bitmap? {
        val adresse = donnees.details(chaine.id)?.logo ?: return null
        return vignettes.charger(chaine.liste, adresse)
    }
}
