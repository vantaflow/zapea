package app.zapea.tv

import android.view.SurfaceView
import app.zapea.coeur.essai.Constat
import app.zapea.coeur.essai.Panne
import app.zapea.coeur.essai.TypePiste
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.lecture.SousTitre

/** Note ce qui est ouvert, et répond à la place d'une vraie vidéo. */
class FauxLecteur : Lecteur {
    val ouvertes = mutableListOf<String>()
    var fermetures = 0
        private set

    /** Vraie si deux flux ont été ouverts en même temps. */
    var doublee = false
        private set

    /** Panne immédiate pour cette adresse, ou nul. */
    var panne: (String) -> Panne? = { null }

    /** Vrai : la chaîne s'ouvre, mais ne montre rien. */
    var muette = false
    var ouvert = false
        private set
    private var dernier = Constat()
    private var suivi: (Constat) -> Unit = {}

    override fun ouvrir(
        adresse: String,
        surface: SurfaceView,
        sousTitres: (List<SousTitre>) -> Unit,
        changement: (Constat) -> Unit,
    ) {
        doublee = doublee || ouvert
        ouvert = true
        ouvertes += adresse
        suivi = changement
        val image = Constat(imageAffichee = true, enLecture = true, ratio = 16f / 9)
        emettre(if (muette) Constat() else Constat(panne = panne(adresse)).takeIf { it.panne != null } ?: image)
    }

    fun emettre(constat: Constat) {
        dernier = constat
        suivi(constat)
    }

    override fun choisir(
        type: TypePiste,
        rang: Int?,
    ) = Unit

    override fun constat(): Constat = dernier

    override fun fermer() {
        if (ouvert) fermetures++
        ouvert = false
    }
}
