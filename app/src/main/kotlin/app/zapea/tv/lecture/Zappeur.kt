package app.zapea.tv.lecture

import android.view.SurfaceView
import app.zapea.coeur.essai.Constat
import app.zapea.coeur.essai.Panne
import app.zapea.coeur.essai.TypePiste
import app.zapea.coeur.lecture.Vue
import app.zapea.coeur.lecture.Vues
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Donnees
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val PAUSE_MS = 200L
private const val VUES = "vues"
const val REPRISE = "reprise"
const val NON = "non"

/** Chaîne regardée et groupe où l'on zappe ; [groupe] nul : toute la liste. */
data class Regard(
    val chaine: Chaine,
    val groupe: String?,
) {
    fun enVue() = Vue(chaine.liste, groupe, chaine.trace)
}

sealed interface EtatLecture {
    data object Chargement : EtatLecture

    /** [ratio] à 0 : inconnu, ou radio. */
    data class Image(
        val ratio: Float,
    ) : EtatLecture

    /** [panne] nulle : les identifiants de la liste ne se lisent plus. */
    data class Echec(
        val panne: Panne?,
    ) : EtatLecture
}

data class Vision(
    val regard: Regard,
    val etat: EtatLecture = EtatLecture.Chargement,
)

/** Passe d'une chaîne à l'autre. Toute ouverture passe par [ouvrir]. À utiliser depuis le fil principal. */
class Zappeur(
    private val donnees: Donnees,
    private val lecteur: Lecteur,
    private val surface: SurfaceView,
    private val portee: CoroutineScope,
) {
    private val vision = MutableStateFlow<Vision?>(null)
    private val verrou = Mutex()
    private var ouverture: Job? = null
    private var vues: Vues? = null

    val etat: StateFlow<Vision?> = vision

    fun regarder(
        chaine: Chaine,
        groupe: String?,
    ) = demander { Regard(chaine, groupe) }

    fun zapper(suivante: Boolean) =
        demander { courant ->
            val depart = courant?.let { donnees.actuelle(it.chaine) } ?: return@demander null
            donnees.voisine(depart, courant.groupe, suivante)?.let { Regard(it, courant.groupe) }
        }

    fun derniereVue() = demander { courant -> vues().avantDe(courant?.enVue())?.let { retrouver(it) } }

    /** Rouvre la dernière chaîne vue. Faux si l'option est coupée ou si la chaîne n'existe plus. */
    suspend fun reprendre(): Boolean {
        if (donnees.reglage(REPRISE) == NON) return false
        val regard = vues().derniere?.let { retrouver(it) } ?: return false
        verrou.withLock { viser(regard) }
        return true
    }

    /** Chaînes de ce numéro : d'abord celles du groupe affiché, puis de la même liste, puis des autres. */
    suspend fun parNumero(numero: Int): List<Regard> {
        val courant = vision.value?.regard

        fun duGroupe(chaine: Chaine) = courant?.groupe != null && chaine.groupe == courant.groupe

        fun deLaListe(chaine: Chaine) = chaine.liste == courant?.chaine?.liste

        fun groupePour(chaine: Chaine): String? {
            val garder = deLaListe(chaine) && (courant?.groupe == null || duGroupe(chaine))
            return if (garder) courant?.groupe else chaine.groupe
        }
        val ordre = compareByDescending<Chaine> { deLaListe(it) }.thenByDescending { deLaListe(it) && duGroupe(it) }
        return donnees
            .parNumero(numero)
            .sortedWith(ordre)
            .map { Regard(it, groupePour(it)) }
    }

    /** Coupe image et son sans oublier la chaîne. */
    fun suspendre() {
        ouverture?.cancel()
        lecteur.fermer()
    }

    fun continuer() {
        vision.value?.let { viser(it.regard) }
    }

    fun fermer() {
        suspendre()
        vision.value = null
    }

    /** Une demande après l'autre : cinq appuis avancent de cinq chaînes. */
    private fun demander(cible: suspend (Regard?) -> Regard?): Job =
        portee.launch(Dispatchers.Main.immediate) {
            verrou.withLock { cible(vision.value?.regard)?.let(::viser) }
        }

    /** Coupe tout de suite, puis attend un instant : une touche maintenue n'ouvre que la dernière chaîne. */
    private fun viser(regard: Regard) {
        suspendre()
        vision.value = Vision(regard)
        ouverture =
            portee.launch(Dispatchers.Main.immediate) {
                delay(PAUSE_MS)
                ouvrir(regard)
            }
    }

    private suspend fun ouvrir(demande: Regard) {
        val chaine = donnees.actuelle(demande.chaine)
        if (chaine == null) {
            vision.value = Vision(demande, EtatLecture.Echec(Panne.RESEAU))
            return
        }
        val regard = demande.copy(chaine = chaine)
        val adresse = donnees.adresse(chaine.id)
        if (adresse == null) {
            vision.value = Vision(regard, EtatLecture.Echec(null))
            return
        }
        vision.value = Vision(regard)
        // Certaines listes ajoutent des options après « | », inconnues du lecteur.
        lecteur.ouvrir(adresse.substringBefore('|'), surface, changement = { observer(regard, it) })
    }

    private fun observer(
        regard: Regard,
        constat: Constat,
    ) {
        val imageIllisible = constat.pistes.any { it.type == TypePiste.IMAGE && !it.lisible }
        val panne = constat.panne ?: if (imageIllisible) Panne.FORMAT else null
        val avant = vision.value?.etat
        val etat =
            when {
                panne != null -> EtatLecture.Echec(panne)
                constat.commencee -> EtatLecture.Image(constat.ratio)
                else -> return
            }
        vision.value = Vision(regard, etat)
        if (panne != null) lecteur.fermer()
        if (etat is EtatLecture.Image && avant !is EtatLecture.Image) retenir(regard)
    }

    /** Une chaîne n'est « vue » qu'une fois arrivée : une chaîne en panne ne sera pas rouverte au démarrage. */
    private fun retenir(regard: Regard) {
        portee.launch(Dispatchers.Main.immediate) {
            val nouvelles = vues().voir(regard.enVue())
            vues = nouvelles
            donnees.regler(VUES, nouvelles.enTexte())
        }
    }

    private suspend fun vues(): Vues = vues ?: Vues.depuis(donnees.reglage(VUES)).also { vues = it }

    private suspend fun retrouver(vue: Vue): Regard? {
        val chaine = donnees.retrouver(vue.liste, vue.trace) ?: return null
        return Regard(chaine, vue.groupe?.let { chaine.groupe })
    }
}
