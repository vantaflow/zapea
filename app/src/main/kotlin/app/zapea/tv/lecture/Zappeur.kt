package app.zapea.tv.lecture

import android.view.SurfaceView
import app.zapea.coeur.essai.Constat
import app.zapea.coeur.essai.Panne
import app.zapea.coeur.essai.Piste
import app.zapea.coeur.essai.TypePiste
import app.zapea.coeur.lecture.CauseArret
import app.zapea.coeur.lecture.Essais
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.lecture.Vue
import app.zapea.coeur.lecture.Vues
import app.zapea.coeur.lecture.causeArret
import app.zapea.coeur.lecture.retrouverPiste
import app.zapea.coeur.listes.EtatCompte
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Passage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val PAUSE_MS = 200L
private const val VUES = "vues"
const val REPRISE = "reprise"
const val NON = "non"

/** Chaîne regardée et endroit où l'on zappe : favoris, groupe, ou toute la liste si [groupe] est nul. */
data class Regard(
    val chaine: Chaine,
    val groupe: String?,
    val favoris: Boolean = false,
) {
    fun enVue() = Vue(chaine.liste, groupe, chaine.trace, favoris)
}

sealed interface EtatLecture {
    data object Chargement : EtatLecture

    /** [ratio] à 0 : inconnu, ou radio. */
    data class Image(
        val ratio: Float,
    ) : EtatLecture

    /** Nouvel essai annoncé, puis en cours. */
    data class Essai(
        val numero: Int,
        val sur: Int,
        val refus: Boolean,
    ) : EtatLecture

    /** La lecture reprendra seule au retour du réseau. */
    data object HorsLigne : EtatLecture

    /** Chaîne verrouillée : le code est attendu, rien n'est ouvert. */
    data object Verrou : EtatLecture

    data class Echec(
        val cause: CauseArret,
    ) : EtatLecture
}

data class Vision(
    val regard: Regard,
    val etat: EtatLecture = EtatLecture.Chargement,
    val pistes: List<Piste> = emptyList(),
    val format: FormatImage = FormatImage.AJUSTE,
)

/** Choix de l'utilisateur pour un type de piste ; [piste] nulle : aucune. */
private class ChoixPiste(
    val piste: Piste?,
    val rang: Int,
)

/** Fin d'une ouverture. [stable] : elle avait duré assez longtemps pour oublier les pannes d'avant. */
private class Arret(
    val panne: Panne,
    val commencee: Boolean,
    val stable: Boolean,
)

/** Passe d'une chaîne à l'autre. Toute ouverture passe par [ouvrir]. À utiliser depuis le fil principal. */
class Zappeur(
    private val donnees: Donnees,
    private val lecteur: Lecteur,
    private val surface: SurfaceView,
    private val portee: CoroutineScope,
    private val enLigne: StateFlow<Boolean>,
    private val compte: suspend (Long) -> EtatCompte? = { null },
    private val rythme: Rythme = Rythme(),
) {
    private val vision = MutableStateFlow<Vision?>(null)
    private val verrou = Mutex()
    private var ouverture: Job? = null
    private var vues: Vues? = null
    private var suspendu = false

    /** Bon code saisi pour la chaîne à l'écran, et pour elle seule. */
    private var permis: Accord? = null
    private val choix = mutableMapOf<TypePiste, ChoixPiste>()
    private val textes = MutableStateFlow(emptyList<SousTitre>())

    val etat: StateFlow<Vision?> = vision
    val sousTitres: StateFlow<List<SousTitre>> = textes

    fun regarder(
        chaine: Chaine,
        groupe: String?,
        favoris: Boolean = false,
    ) = demander { Regard(chaine, groupe, favoris) }

    fun zapper(suivante: Boolean) =
        demander { courant ->
            if (courant == null) return@demander null
            // Chaîne disparue ou masquée entre-temps : on repart de sa place.
            val depart = donnees.actuelle(courant.chaine) ?: courant.chaine
            val voisine = donnees.voisine(depart, courant.groupe, suivante, courant.favoris)
            voisine?.let { Regard(it, courant.groupe, courant.favoris) }
        }

    fun derniereVue() = demander { courant -> vues().avantDe(courant?.enVue())?.let { retrouver(it) } }

    /** Rouvre la dernière chaîne vue. Faux si l'option est coupée ou si la chaîne n'existe plus. */
    suspend fun reprendre(): Boolean {
        if (donnees.reglage(REPRISE) == NON) return false
        val regard = vues().derniere?.let { retrouver(it) } ?: return false
        withContext(Dispatchers.Main.immediate) { verrou.withLock { viser(regard) } }
        return true
    }

    /** Chaînes de ce numéro : d'abord celles du groupe affiché, puis de la même liste, puis des autres. */
    suspend fun parNumero(numero: Int): List<Regard> {
        val courant = vision.value?.regard

        fun duGroupe(chaine: Chaine) = courant?.groupe != null && chaine.groupe == courant.groupe

        fun deLaListe(chaine: Chaine) = chaine.liste == courant?.chaine?.liste

        fun regardPour(chaine: Chaine): Regard {
            if (courant?.favoris == true) {
                return if (chaine.favorite) Regard(chaine, null, true) else Regard(chaine, chaine.groupe)
            }
            val garder = deLaListe(chaine) && (courant?.groupe == null || duGroupe(chaine))
            return Regard(chaine, if (garder) courant?.groupe else chaine.groupe)
        }
        val ordre = compareByDescending<Chaine> { deLaListe(it) }.thenByDescending { deLaListe(it) && duGroupe(it) }
        return donnees
            .parNumero(numero)
            .sortedWith(ordre)
            .map { regardPour(it) }
    }

    /** Coupe image et son sans oublier la chaîne. Rien ne s'ouvre plus avant [continuer], même une demande en route. */
    fun suspendre() {
        suspendu = true
        permis = null
        couper()
    }

    fun continuer() {
        suspendu = false
        reessayer()
    }

    fun reessayer() {
        vision.value?.let { viser(it.regard) }
    }

    /** Un bon code vient d'être saisi pour la chaîne à l'écran. */
    fun autoriser(accord: Accord) {
        // Code validé juste quand l'application passait derrière une autre : il sera redemandé.
        if (suspendu) return
        permis = accord
        reessayer()
    }

    /** Un verrou vient d'être posé : la chaîne à l'écran redemande le code. */
    fun verifier() {
        permis = null
        val regard = vision.value?.regard ?: return
        viser(regard.copy(chaine = regard.chaine.copy(verrouillee = true)))
    }

    fun fermer() {
        permis = null
        couper()
        vision.value = null
    }

    private fun couper() {
        ouverture?.cancel()
        lecteur.fermer()
        textes.value = emptyList()
    }

    /** Gardé tant qu'on reste sur la chaîne, même après une coupure. [rang] nul : aucune piste. */
    fun choisir(
        type: TypePiste,
        rang: Int?,
    ) {
        val toutes = vision.value?.pistes.orEmpty()
        val pistes = toutes.filter { it.type == type }
        choix[type] = ChoixPiste(rang?.let { pistes.getOrNull(it) ?: return }, rang ?: 0)
        lecteur.choisir(type, rang)
        if (type == TypePiste.TEXTE) textes.value = emptyList()
    }

    fun changerFormat(format: FormatImage) {
        val courante = vision.value ?: return
        vision.value = courante.copy(format = format)
        portee.launch(Dispatchers.Main.immediate) {
            withContext(NonCancellable) {
                // La liste a pu changer depuis l'ouverture.
                donnees.actuelle(courante.regard.chaine)?.let { donnees.reglerFormat(it.id, format) }
            }
        }
    }

    /** Une demande après l'autre : cinq appuis avancent de cinq chaînes. */
    private fun demander(cible: suspend (Regard?) -> Regard?): Job =
        portee.launch(Dispatchers.Main.immediate) {
            verrou.withLock { cible(vision.value?.regard)?.let(::viser) }
        }

    /** Coupe tout de suite, puis attend un instant : une touche maintenue n'ouvre que la dernière chaîne. */
    private fun viser(regard: Regard) {
        couper()
        val avant = vision.value
        val meme = regard.enVue().memeChaine(avant?.regard?.enVue())
        if (!meme) {
            choix.clear()
            permis = null
        }
        // Sans le code, le vrai nom ne reste pas non plus à l'écran.
        val cachee = regard.chaine.verrouillee && permis == null
        val montre = if (cachee) regard.copy(chaine = regard.chaine.copy(nom = "")) else regard
        vision.value = Vision(montre, format = avant?.format.takeIf { meme } ?: FormatImage.AJUSTE)
        if (suspendu) return
        ouverture =
            portee.launch(Dispatchers.Main.immediate) {
                delay(PAUSE_MS)
                suivre(montre)
            }
    }

    /** Une ouverture après l'autre, jusqu'à une panne définitive. Zapper annule tout, essais compris. */
    private suspend fun suivre(demande: Regard) {
        var essais = Essais()
        while (true) {
            if (attendreReseau()) essais = Essais()
            val arret = ouvrir(demande) ?: return
            if (arret.stable) essais = Essais()
            if (!enLigne.value) continue
            val suite = essais.suivant(arret.panne, arret.commencee, rythme)
            if (suite == null) {
                arreter(arret.panne)
                essais = Essais()
            } else {
                essais = suite.first
                val essai = suite.second
                changer(EtatLecture.Essai(essai.numero, essai.sur, essai.refus))
                delay(essai.attenteMs)
            }
        }
    }

    /** Vrai s'il a fallu attendre. */
    private suspend fun attendreReseau(): Boolean {
        if (enLigne.value) return false
        changer(EtatLecture.HorsLigne)
        enLigne.first { it }
        changer(EtatLecture.Chargement)
        return true
    }

    /** Dit la cause, puis ne rend la main que si le réseau était en fait tombé. */
    private suspend fun arreter(panne: Panne) {
        val refus = panne == Panne.REFUS || panne == Panne.COMPLET
        val regard = vision.value?.regard
        val reponse = if (refus && regard != null) compte(regard.chaine.liste) else null
        val cause = causeArret(panne, reponse)
        changer(EtatLecture.Echec(cause))
        if (cause != CauseArret.MUETTE) awaitCancellation()
        enLigne.first { !it }
    }

    private fun changer(etat: EtatLecture) {
        vision.value = vision.value?.copy(etat = etat)
    }

    /** Ouvre la chaîne et attend qu'elle s'arrête. Nul si elle ne peut pas être ouverte du tout. */
    private suspend fun ouvrir(demande: Regard): Arret? {
        val accord = permis
        val chaine = donnees.actuelle(demande.chaine, accord)
        if (chaine == null) {
            changer(EtatLecture.Echec(CauseArret.ABSENTE))
            return null
        }
        val regard = demande.copy(chaine = chaine)
        val format = donnees.formatImage(chaine.id)
        vision.value = vision.value?.copy(regard = regard, format = format)
        return when (val passage = donnees.passage(chaine.id, accord)) {
            // Certaines listes ajoutent des options après « | », inconnues du lecteur.
            is Passage.Libre -> lire(regard, passage.adresse.substringBefore('|'))
            Passage.Verrouille -> null.also { changer(EtatLecture.Verrou) }
            Passage.Illisible -> null.also { changer(EtatLecture.Echec(CauseArret.A_RESSAISIR)) }
        }
    }

    private suspend fun lire(
        regard: Regard,
        adresse: String,
    ): Arret =
        coroutineScope {
            val travail = coroutineContext.job
            val panne = CompletableDeferred<Panne>()
            val sort = MutableStateFlow(false)
            val restaurer = choix.keys.toMutableSet()
            var commencee = false
            var stable = false
            val observer: (Constat) -> Unit = observer@{ constat ->
                // Une ouverture annulée ou finie n'a plus rien à dire.
                if (!travail.isActive || panne.isCompleted) return@observer
                constat.arret?.let {
                    panne.complete(it)
                    return@observer
                }
                sort.value = constat.commencee && constat.enLecture
                val etat = if (constat.commencee) EtatLecture.Image(constat.ratio) else null
                vision.value = vision.value?.let { it.copy(etat = etat ?: it.etat, pistes = constat.pistes) }
                if (constat.commencee && !commencee) {
                    commencee = true
                    retenir(regard)
                }
                restaurer.removeAll(restaurer.filter { restaurerChoix(it, constat.pistes) }.toSet())
            }
            val montrer: (List<SousTitre>) -> Unit = { if (travail.isActive) textes.value = it }
            lecteur.ouvrir(adresse, surface, montrer, observer)
            val garde =
                launch {
                    sort.collectLatest { sortVraiment ->
                        delay(if (sortVraiment) rythme.stableMs else rythme.silenceMs)
                        if (sortVraiment) stable = true else panne.complete(Panne.RESEAU)
                    }
                }
            val cause = panne.await()
            garde.cancel()
            // Tout de suite : l'essai suivant ne doit jamais ouvrir une seconde connexion.
            lecteur.fermer()
            textes.value = emptyList()
            Arret(cause, commencee, stable)
        }

    /** Remet, après une coupure, la langue choisie. Faux tant que ces pistes ne sont pas connues. */
    private fun restaurerChoix(
        type: TypePiste,
        pistes: List<Piste>,
    ): Boolean {
        val duType = pistes.filter { it.type == type }
        val voulu = choix[type] ?: return true
        if (duType.isEmpty()) return false
        val rang = voulu.piste?.let { retrouverPiste(duType, it, voulu.rang) ?: return true }
        lecteur.choisir(type, rang)
        return true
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
        if (vue.favoris && chaine.favorite) return Regard(chaine, null, true)
        return Regard(chaine, chaine.groupe.takeIf { vue.favoris || vue.groupe != null })
    }
}
