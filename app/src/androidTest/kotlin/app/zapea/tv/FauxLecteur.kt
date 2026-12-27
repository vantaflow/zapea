package app.zapea.tv

import android.view.SurfaceView
import app.zapea.coeur.essai.Constat
import app.zapea.coeur.essai.Panne
import app.zapea.tv.lecture.Lecteur

/** Note ce qui est ouvert, et répond à la place d'une vraie vidéo. */
class FauxLecteur : Lecteur {
    val ouvertes = mutableListOf<String>()
    var fermetures = 0
        private set

    /** Vraie si deux flux ont été ouverts en même temps. */
    var doublee = false
        private set
    var enPanne: (String) -> Boolean = { false }
    private var ouvert = false
    private var dernier = Constat()

    override fun ouvrir(
        adresse: String,
        surface: SurfaceView,
        sousTitres: (String) -> Unit,
        changement: (Constat) -> Unit,
    ) {
        doublee = doublee || ouvert
        ouvert = true
        ouvertes += adresse
        val image = Constat(imageAffichee = true, ratio = 16f / 9)
        dernier = if (enPanne(adresse)) Constat(panne = Panne.RESEAU) else image
        changement(dernier)
    }

    override fun constat(): Constat = dernier

    override fun fermer() {
        if (ouvert) fermetures++
        ouvert = false
    }
}
