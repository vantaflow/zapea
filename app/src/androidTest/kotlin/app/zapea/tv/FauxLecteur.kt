package app.zapea.tv

import android.view.SurfaceView
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.TypePiste
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.lecture.SousTitre
import app.zapea.tv.lecture.VideoEcrite
import kotlinx.coroutines.Job

/** Note ce qui est ouvert, et répond à la place d'une vraie vidéo. */
class FauxLecteur : Lecteur {
    val ouvertes = mutableListOf<String>()

    /** Endroit demandé et liste d'origine, pour chaque ouverture. */
    val departs = mutableListOf<Long>()
    val origines = mutableListOf<String?>()

    /** Enregistrements suivis, et endroit de chaque départ. Ils n'ouvrent aucune connexion. */
    val suivies = mutableListOf<Pair<VideoEcrite, Long>>()
    var fermetures = 0
        private set

    /** Vraie si deux flux ont été ouverts en même temps, l'ancien pas encore coupé compris. */
    var doublee = false
        private set

    /** Les prochaines fermetures ne seront vraiment coupées qu'à la fin de ce travail. Nul : aussitôt. */
    var retard: Job? = null
    private var coupure: Job? = null

    /** Panne immédiate pour cette adresse, ou nul. */
    var panne: (String) -> Panne? = { null }

    /** À 0, une radio : du son, aucune image. */
    var ratio = 16f / 9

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
        depuisLeDebut: Boolean,
        departMs: Long,
        origine: String?,
    ) {
        doublee = doublee || ouvert || coupure?.isActive == true
        ouvert = true
        ouvertes += adresse
        departs += departMs
        origines += origine
        suivi = changement
        val debut = if (deplacable) departMs else 0
        val image = Constat(imageAffichee = true, enLecture = true, ratio = ratio, positionMs = debut)
        emettre(if (muette) Constat() else Constat(panne = panne(adresse)).takeIf { it.panne != null } ?: image)
    }

    /** Vrai : chaque bout de ce qui s'écrit finit aussitôt, trop court pour donner une image. */
    var boutsVides = false

    override fun suivre(
        video: VideoEcrite,
        depuis: Long,
        surface: SurfaceView,
        sousTitres: (List<SousTitre>) -> Unit,
        changement: (Constat) -> Unit,
    ) {
        fermer()
        suivies += video to depuis
        suivi = changement
        val image = Constat(imageAffichee = true, enLecture = true, ratio = ratio)
        emettre(if (boutsVides) Constat(terminee = true) else image)
    }

    fun emettre(constat: Constat) {
        dernier = constat
        suivi(constat)
    }

    /** Faux : le flux ne permet pas d'avancer, comme beaucoup de relectures. */
    var deplacable = false

    /** 0 : inconnue, comme en direct. */
    var dureeMs = 0L
    var enPause = false
        private set

    override fun pause(oui: Boolean) {
        enPause = oui
        emettre(dernier.copy(enLecture = !oui))
    }

    override fun allerA(positionMs: Long): Boolean {
        if (deplacable) emettre(dernier.copy(positionMs = positionMs))
        return deplacable
    }

    override fun choisir(
        type: TypePiste,
        rang: Int?,
    ) = Unit

    override fun constat(): Constat = dernier.copy(dureeMs = dureeMs, deplacable = deplacable)

    override fun fermer() {
        if (ouvert) {
            fermetures++
            coupure = retard
        }
        ouvert = false
    }

    override suspend fun attendreCoupure() {
        coupure?.join()
    }
}
