package app.zapea.tv.lecture

import android.graphics.Bitmap
import android.view.SurfaceView
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.TypePiste

/** Texte, ou image déjà dessinée par la chaîne. Place et taille sont des parts de l'image, de 0 à 1. */
class SousTitre(
    val texte: String? = null,
    val image: Bitmap? = null,
    val gauche: Float = 0f,
    val haut: Float = 0f,
    val largeur: Float = 1f,
    val hauteur: Float = 0f,
)

/** Seul contact de l'application avec un moteur vidéo. À utiliser depuis le fil principal. */
interface Lecteur {
    /**
     * Ferme la lecture précédente, puis ouvre [adresse] une seule fois : les nouveaux essais sont décidés ailleurs.
     * [depuisLeDebut] : une relecture ou un film part de son début, pas du direct ; [departMs] : ou de cet endroit,
     * si le flux le permet. [origine] : adresse de la liste, qui dit si la vidéo peut être à la maison ; nulle,
     * c'est [adresse] elle-même qui le dit.
     * [sousTitres] reçoit ce qu'il faut afficher, [changement] chaque nouvelle observation, jusqu'à la fermeture.
     */
    fun ouvrir(
        adresse: String,
        surface: SurfaceView,
        sousTitres: (List<SousTitre>) -> Unit = {},
        changement: (Constat) -> Unit = {},
        depuisLeDebut: Boolean = false,
        departMs: Long = 0,
        origine: String? = null,
    )

    /**
     * Comme [ouvrir], pour ce qui est déjà écrit : aucune connexion. Lit [video] à partir de [depuis], attend la suite
     * si elle s'écrit encore, et se dit finie à la fin ou à la première couture.
     */
    fun suivre(
        video: VideoEcrite,
        depuis: Long,
        surface: SurfaceView,
        sousTitres: (List<SousTitre>) -> Unit = {},
        changement: (Constat) -> Unit = {},
    )

    fun pause(oui: Boolean)

    /** Faux si ce flux ne permet pas d'aller à cet endroit. */
    fun allerA(positionMs: Long): Boolean

    /** [rang] parmi les pistes de ce type, dans l'ordre du constat. Nul : aucune. */
    fun choisir(
        type: TypePiste,
        rang: Int?,
    )

    /** Ce qui a été observé depuis l'ouverture, sans jamais l'adresse. */
    fun constat(): Constat

    /** Arrête tout de suite image et son, sans attendre que la connexion soit coupée. */
    fun fermer()

    /** Rend la main une fois coupée la connexion de la dernière vidéo fermée. */
    suspend fun attendreCoupure()
}
