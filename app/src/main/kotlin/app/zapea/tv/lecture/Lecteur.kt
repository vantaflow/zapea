package app.zapea.tv.lecture

import android.view.SurfaceView
import app.zapea.coeur.essai.Constat

/** Seul contact de l'application avec un moteur vidéo. À utiliser depuis le fil principal. */
interface Lecteur {
    /** Ferme la lecture précédente, puis ouvre [adresse]. [sousTitres] reçoit chaque texte à afficher. */
    fun ouvrir(
        adresse: String,
        surface: SurfaceView,
        sousTitres: (String) -> Unit = {},
    )

    /** Ce qui a été observé depuis l'ouverture, sans jamais l'adresse. */
    fun constat(): Constat

    fun fermer()
}
