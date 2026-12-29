package app.zapea.tv.lecture

import android.database.SQLException
import android.view.SurfaceView
import app.zapea.coeur.enregistrement.pauseSansImage
import app.zapea.coeur.guide.Fiche
import app.zapea.coeur.lecture.CauseArret
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Disponible
import app.zapea.coeur.lecture.Essais
import app.zapea.coeur.lecture.FORMES_RELECTURE
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Piste
import app.zapea.coeur.lecture.Revue
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.lecture.TypePiste
import app.zapea.coeur.lecture.Usage
import app.zapea.coeur.lecture.Vue
import app.zapea.coeur.lecture.Vues
import app.zapea.coeur.lecture.borner
import app.zapea.coeur.lecture.causeArret
import app.zapea.coeur.lecture.disponible
import app.zapea.coeur.lecture.finDemandee
import app.zapea.coeur.lecture.finie
import app.zapea.coeur.lecture.rejointLeDirect
import app.zapea.coeur.lecture.vers
import app.zapea.coeur.listes.EtatCompte
import app.zapea.coeur.listes.Moment
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Passage
import app.zapea.tv.donnees.VUES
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val PAUSE_MS = 200L
private const val SAUT_MS = 500L
private const val XTREAM = "xtream"

/** Chaîne regardée et endroit où l'on zappe : favoris, groupe, ou toute la liste si [groupe] est nul. */
data class Regard(
    val chaine: Chaine,
    val groupe: String?,
    val favoris: Boolean = false,
    /** Programme revu ; nul pour le direct. */
    val revue: Revue? = null,
    /** Trouvée verrouillée : son groupe n'est connu qu'une fois le code donné. */
    val aSituer: Boolean = false,
) {
    fun enVue() = Vue(chaine.liste, groupe, chaine.trace, favoris)
}

/** [chaine] : celle de cette vue, telle qu'elle est maintenant. On zappe au même endroit, s'il existe encore. */
internal fun Vue.regard(chaine: Chaine): Regard {
    if (favoris && chaine.favorite) return Regard(chaine, null, true)
    return Regard(chaine, chaine.groupe.takeIf { favoris || groupe != null })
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

    /** Un enregistrement vient de prendre la connexion : l'image reviendra de ce qu'il écrit. */
    data object VersFichier : EtatLecture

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
    val enPause: Boolean = false,
)

/** Fin d'une ouverture. [stable] : elle avait duré assez longtemps pour oublier les pannes d'avant. */
private class Arret(
    /** Nulle : rien n'est tombé en panne, la chaîne se rouvre aussitôt. */
    val panne: Panne?,
    val commencee: Boolean = false,
    val stable: Boolean = false,
    /** Endroit atteint, compté depuis l'ouverture. */
    val positionMs: Long = 0,
    /** La vidéo est arrivée au bout sans erreur. */
    val terminee: Boolean = false,
)

/**
 * Passe d'une chaîne à l'autre. Toute ouverture passe par [ouvrir], avec une place donnée par le [Gardien], sauf la
 * chaîne enregistrée : elle se lit dans [enCours], sans connexion. À utiliser depuis le fil principal.
 */
class Zappeur(
    private val donnees: Donnees,
    private val lecteur: Lecteur,
    private val surface: SurfaceView,
    private val portee: CoroutineScope,
    private val enLigne: StateFlow<Boolean>,
    private val gardien: Gardien,
    private val enCours: StateFlow<EnCours?>,
    private val compte: suspend (Long) -> EtatCompte? = { null },
    private val rythme: Rythme = Rythme(),
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    private val vision = MutableStateFlow<Vision?>(null)
    private val verrou = Mutex()
    private var ouverture: Job? = null

    /** Rang de la dernière ouverture : une ancienne, qui finirait en retard, ne doit pas fermer la nouvelle. */
    private var derniereOuverture = 0
    private var vues: Vues? = null
    private var suspendu = false
    private val pause = MutableStateFlow(false)

    /** En pause avant une réouverture : à remettre dès la première image. */
    private var aFiger = false

    /** Heure visée par des appuis pas encore appliqués. */
    private var visee: Long? = null
    private var saut: Job? = null

    /** Bon code saisi pour la chaîne à l'écran, et pour elle seule. */
    private var permis: Accord? = null
    private val choix = ChoixPistes(lecteur)
    private val textes = MutableStateFlow(emptyList<SousTitre>())

    val etat: StateFlow<Vision?> = vision
    val sousTitres: StateFlow<List<SousTitre>> = textes

    init {
        portee.launch(Dispatchers.Main.immediate) { enCours.collect { if (it != null) passerAuFichier(it) } }
    }

    /** La connexion de l'image se ferme tout de suite, même si l'abonnement en permet d'autres. */
    private fun passerAuFichier(enregistree: EnCours) {
        val regard = vision.value?.regard ?: return
        if (regard.revue != null || !enregistree.concerne(regard.chaine)) return
        viser(regard)
        changer(EtatLecture.VersFichier)
    }

    fun regarder(
        chaine: Chaine,
        groupe: String?,
        favoris: Boolean = false,
    ) = regarder(Regard(chaine, groupe, favoris))

    fun regarder(regard: Regard) = demander { regard }

    /** La chaîne à l'écran vient d'être choisie ailleurs : le zapping suit ce nouvel endroit, sans rien couper. */
    fun situer(regard: Regard) {
        val courante = vision.value ?: return
        val ici = courante.regard.copy(groupe = regard.groupe, favoris = regard.favoris)
        if (ici == courante.regard) return
        vision.value = courante.copy(regard = ici)
        if (courante.etat is EtatLecture.Image) retenir(ici)
    }

    fun zapper(suivante: Boolean) =
        demander { courant ->
            if (courant == null) return@demander null
            // Chaîne disparue ou masquée entre-temps : on repart de sa place.
            val depart = donnees.actuelle(courant.chaine) ?: courant.chaine
            val voisine = donnees.voisine(depart, courant.groupe, suivante, courant.favoris)
            voisine?.let { Regard(it, courant.groupe, courant.favoris) }
        }

    fun derniereVue() = demander { courant -> vues().avantDe(courant?.enVue())?.let { retrouver(it) } }

    /** Rouvre la dernière chaîne vue. Faux si elle n'existe plus. */
    suspend fun reprendre(): Boolean {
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
        garderPlace()
        couper()
    }

    fun continuer() {
        suspendu = false
        reessayer()
    }

    fun reessayer() {
        vision.value?.let { viser(it.regard) }
    }

    /** Un verrou retiré : la chaîne reprend où elle en était. */
    fun relancer() {
        garderPlace()
        reessayer()
    }

    fun basculerPause() {
        val courante = vision.value ?: return
        if (courante.regard.revue == null || courante.etat !is EtatLecture.Image) return
        pause.value = !pause.value
        vision.value = courante.copy(enPause = pause.value)
        lecteur.pause(pause.value)
    }

    /** Heure du programme revu qui passe à l'écran, ou celle qui vient d'être visée. */
    fun heureRevue(): Long? {
        val revue = vision.value?.regard?.revue ?: return null
        return visee ?: (revue.depuis + lecteur.constat().positionMs)
    }

    /** Appuis cumulés : le fournisseur ne reçoit qu'une demande pour une suite d'appuis. */
    fun sauter(ecartMs: Long) {
        val revue = vision.value?.regard?.revue ?: return
        val heure = heureRevue() ?: return
        visee = revue.borner(heure + ecartMs, horloge())
        saut?.cancel()
        saut =
            portee.launch(Dispatchers.Main.immediate) {
                delay(SAUT_MS)
                visee?.let(::allerA)
            }
    }

    /** Dans le flux s'il le permet, sinon par une nouvelle demande, l'ancienne connexion fermée. */
    fun allerA(heure: Long) {
        saut?.cancel()
        visee = null
        val regard = vision.value?.regard ?: return
        val revue = regard.revue ?: return
        // Dans le flux, à la seconde ; le fournisseur, lui, ne connaît que les minutes.
        val position = revue.borner(heure, horloge()) - revue.depuis
        if (position >= 0 && lecteur.allerA(position)) return
        aFiger = pause.value
        viser(regard.copy(revue = revue.vers(heure, horloge())))
    }

    fun direct() {
        val regard = vision.value?.regard ?: return
        aFiger = false
        viser(regard.copy(revue = null))
    }

    /** Pour repartir du même endroit après une interruption. */
    private fun garderPlace() {
        val courante = vision.value ?: return
        val revue = courante.regard.revue ?: return
        val heure = heureRevue() ?: return
        aFiger = pause.value
        vision.value = courante.copy(regard = courante.regard.copy(revue = revue.vers(heure, horloge())))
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
        garderPlace()
        val regard = vision.value?.regard ?: return
        viser(regard.copy(chaine = regard.chaine.copy(verrouillee = true)))
    }

    /** Ce qui passe sur la chaîne à l'écran. Avec le bon code, le titre se voit comme l'image. */
    suspend fun fiche(instant: Long): Fiche? {
        val chaine = vision.value?.regard?.chaine ?: return null
        val actuelle = donnees.actuelle(chaine) ?: return null
        return donnees.guides.fiche(actuelle.id, instant, permis)
    }

    /** Un favori vient de changer : la chaîne à l'écran le sait, sans que la vidéo s'arrête. */
    suspend fun rafraichir() {
        val avant = vision.value?.regard ?: return
        val accord = permis
        val chaine = donnees.actuelle(avant.chaine, accord) ?: return
        val courant = vision.value ?: return
        // Le code a pu cesser de valoir entre-temps : le vrai nom ne doit pas revenir.
        if (permis === accord && courant.regard.enVue().memeChaine(avant.enVue())) {
            // Une mise à jour de la liste a pu la verrouiller : le titre du programme revu s'efface aussi.
            val cachee = chaine.verrouillee && accord == null
            val revue = courant.regard.revue?.let { if (cachee) it.copy(titre = null) else it }
            vision.value = courant.copy(regard = courant.regard.copy(chaine = chaine, revue = revue))
        }
    }

    fun fermer() {
        permis = null
        couper()
        vision.value = null
    }

    private fun couper() {
        ouverture?.cancel()
        saut?.cancel()
        visee = null
        pause.value = false
        lecteur.fermer()
        textes.value = emptyList()
    }

    /** Gardé tant qu'on reste sur la chaîne, même après une coupure. [rang] nul : aucune piste. */
    fun choisir(
        type: TypePiste,
        rang: Int?,
    ) {
        val fait = choix.choisir(type, rang, vision.value?.pistes.orEmpty())
        if (fait && type == TypePiste.TEXTE) textes.value = emptyList()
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
            choix.oublier()
            permis = null
            aFiger = false
        }
        // Sans le code, le vrai nom ne reste pas non plus à l'écran.
        val cachee = regard.chaine.verrouillee && permis == null
        val montre =
            if (cachee) {
                val revue = regard.revue?.copy(titre = null)
                regard.copy(chaine = regard.chaine.copy(nom = ""), revue = revue)
            } else {
                regard
            }
        vision.value = Vision(montre, format = avant?.format.takeIf { meme } ?: FormatImage.AJUSTE)
        if (suspendu) return
        ouverture =
            portee.launch(Dispatchers.Main.immediate) {
                delay(PAUSE_MS)
                suivre(montre)
            }
    }

    /** Une ouverture après l'autre, jusqu'à une panne définitive. Zapper annule tout, essais compris. */
    private suspend fun suivre(depart: Regard) {
        var demande = depart
        var essais = Essais()
        var ecritures = 1
        while (true) {
            if (attendreReseau()) essais = Essais()
            val arret = ouvrir(demande) ?: return
            if (arret.stable || arret.panne == null) essais = Essais()
            if (arret.panne == null) continue
            val enRevue = demande.revue != null
            demande = vision.value?.regard?.let { reprise(it, arret) } ?: return
            // Coupée pendant une pause : rien ne sert de rouvrir avant la reprise.
            pause.first { !it }
            if (enRevue && demande.revue == null) {
                // Le direct est rejoint : ce n'est pas une panne.
                essais = Essais()
                continue
            }
            if (!enLigne.value) continue
            // Une page à la place d'une vidéo : l'autre écriture de l'adresse marche peut-être, une seule fois.
            val autre = demande.revue != null && arret.panne == Panne.FORMAT && !arret.commencee
            if (autre && demande.chaine.relecture == XTREAM && ecritures++ < FORMES_RELECTURE) continue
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

    /** Ce qu'il faut rouvrir ; nul si le programme revu est arrivé au bout. */
    private fun reprise(
        regard: Regard,
        arret: Arret,
    ): Regard? {
        val revue = regard.revue ?: return regard
        val heure = revue.depuis + arret.positionMs
        if (arret.commencee && revue.rejointLeDirect(heure, horloge())) {
            val direct = regard.copy(revue = null)
            vision.value = vision.value?.copy(regard = direct, etat = EtatLecture.Chargement)
            return direct
        }
        if (arret.commencee && revue.finie(heure)) {
            changer(EtatLecture.Echec(CauseArret.FINIE))
            return null
        }
        val suite =
            if (arret.commencee) {
                revue.vers(heure, horloge())
            } else {
                // Rien n'est arrivé : ce fournisseur écrit peut-être ses adresses de l'autre façon.
                revue.copy(forme = (revue.forme + 1) % FORMES_RELECTURE)
            }
        return regard.copy(revue = suite).also { vision.value = vision.value?.copy(regard = it) }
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
        val libre = !chaine.verrouillee || accord != null
        val revue = demande.revue?.let { if (libre) completer(it, chaine, accord) else it.copy(titre = null) }
        val situee = if (demande.aSituer && libre) demande.copy(groupe = chaine.groupe, aSituer = false) else demande
        val regard = situee.copy(chaine = chaine, revue = revue)
        val format = donnees.formatImage(chaine.id)
        vision.value = vision.value?.copy(regard = regard, format = format)
        val refus = revue?.takeIf { libre }?.let { refusDe(it, chaine) }
        if (refus != null) {
            changer(EtatLecture.Echec(refus))
            return null
        }
        val enregistree = enCours.value?.takeIf { revue == null && it.concerne(chaine) }
        if (enregistree != null) return lireFichier(regard, enregistree, accord)
        val maintenant = horloge()
        val moment = revue?.let { Moment(it.depuis, it.finDemandee(maintenant), maintenant, it.forme) }
        val rang = ++derniereOuverture
        // La place d'abord : le verrou reste la dernière lecture avant d'ouvrir, et aucune adresse n'attend.
        return gardien.tenir(chaine.liste, Usage.LECTURE, { rendreVideo(rang) }, ::perdre) {
            when (val passage = donnees.passage(chaine.id, accord, moment)) {
                // Certaines listes ajoutent des options après « | », inconnues du lecteur.
                is Passage.Libre -> {
                    val adresse = passage.adresse.substringBefore('|')
                    lire(regard) { montrer, observer ->
                        lecteur.ouvrir(adresse, surface, montrer, observer, depuisLeDebut = regard.revue != null)
                    }
                }
                Passage.SansRelecture -> null.also { changer(EtatLecture.Echec(CauseArret.SANS_RELECTURE)) }
                Passage.Verrouille -> null.also { changer(EtatLecture.Verrou) }
                // Une chaîne ne mène jamais à un fichier.
                Passage.Illisible, is Passage.Enregistre ->
                    null.also { changer(EtatLecture.Echec(CauseArret.A_RESSAISIR)) }
            }
        }
    }

    /** Suit la chaîne dans ce qui s'écrit, de couture en couture, sans demander de place. Puis rend le direct. */
    private suspend fun lireFichier(
        regard: Regard,
        enregistree: EnCours,
        accord: Accord?,
    ): Arret? {
        // Une ancienne connexion, qui finirait en retard, ne doit pas fermer cette lecture.
        derniereOuverture++
        changer(EtatLecture.VersFichier)
        val video = enregistree.video.await()
        // Relu à chaque ouverture, et seulement ici : un verrou a pu arriver pendant l'attente.
        val passage = donnees.enregistrements.passage(enregistree.id, accord)
        if (passage == Passage.Verrouille || (regard.chaine.verrouillee && accord == null)) {
            changer(EtatLecture.Verrou)
            return null
        }
        var depuis = video?.takeIf { passage is Passage.Enregistre }?.direct()
        var sansImage = 0
        while (video != null && depuis != null) {
            val depart = depuis
            val arret =
                lire(regard, attend = true) { montrer, observer ->
                    lecteur.suivre(video, depart, surface, montrer, observer)
                }
            depuis = video.suiteDe(depart)
            // Un bout trop court pour donner une image n'est pas une panne, s'il a une suite ou si tout est fini.
            val bloquee = depuis == null && enCours.value?.id == enregistree.id
            if (!arret.terminee && bloquee) return arret
            sansImage = if (arret.commencee) 0 else sansImage + 1
            val pause = if (depuis == null) 0L else pauseSansImage(sansImage)
            if (pause > 0) {
                // Un flux fait de ruptures : plutôt que de refaire le lecteur à chacune, laisser venir et repartir près
                // du direct.
                changer(EtatLecture.VersFichier)
                delay(pause)
                depuis = video.direct()
            }
        }
        changer(EtatLecture.Chargement)
        // Il a déjà rendu sa connexion : le direct peut la reprendre.
        enCours.first { it?.id != enregistree.id }
        return Arret(panne = null)
    }

    /** Une ouverture plus récente a déjà fermé celle-ci : il ne reste qu'à attendre la coupure. */
    private suspend fun rendreVideo(rang: Int) {
        if (rang == derniereOuverture) lecteur.fermer()
        lecteur.attendreCoupure()
    }

    /** Place refusée, ou reprise par une autre connexion. Rien ne repart seul : ce serait la lui reprendre. */
    private fun perdre(par: Usage): Arret? {
        saut?.cancel()
        visee = null
        textes.value = emptyList()
        val regard = vision.value?.regard
        if (par == Usage.ENREGISTREMENT) {
            // C'est cette chaîne qui s'enregistre : elle se rouvre dans ce qu'il écrit.
            val enregistree = regard != null && regard.revue == null && enCours.value?.concerne(regard.chaine) == true
            if (enregistree) return Arret(panne = null)
            changer(EtatLecture.Echec(CauseArret.ENREGISTREMENT_EN_COURS))
        } else {
            permis = null
            vision.value = null
        }
        return null
    }

    /** Retrouve le programme dans le guide, une fois le code donné s'il en faut un. */
    private suspend fun completer(
        revue: Revue,
        chaine: Chaine,
        accord: Accord?,
    ): Revue {
        if (revue.titre != null) return revue
        val fiche = donnees.guides.fiche(chaine.id, revue.instant, accord)
        val programme = fiche.actuel?.programme ?: return revue
        val depuis = if (revue.depuis == revue.debut) programme.debut else revue.depuis
        return revue.copy(debut = programme.debut, fin = programme.fin, titre = programme.titre, depuis = depuis)
    }

    private fun refusDe(
        revue: Revue,
        chaine: Chaine,
    ): CauseArret? =
        when (disponible(chaine.relecture, chaine.relectureJours, revue.depuis, revue.fin, horloge())) {
            Disponible.OUI -> null
            Disponible.PAS_FINI -> CauseArret.PAS_FINI.takeUnless { revue.commencee }
            Disponible.TROP_ANCIEN -> CauseArret.TROP_ANCIEN
            Disponible.SANS_RELECTURE -> CauseArret.SANS_RELECTURE
        }

    /** [lancer] ouvre la vidéo. [attend] : elle attend sa suite, et un long silence n'est alors pas une panne. */
    private suspend fun lire(
        regard: Regard,
        attend: Boolean = false,
        lancer: (montrer: (List<SousTitre>) -> Unit, observer: (Constat) -> Unit) -> Unit,
    ): Arret =
        coroutineScope {
            val travail = coroutineContext.job
            val panne = CompletableDeferred<Panne>()
            var terminee = false
            val sort = MutableStateFlow(false)
            choix.rouvrir()
            var commencee = false
            var stable = false
            val observer: (Constat) -> Unit = observer@{ constat ->
                // Une ouverture annulée ou finie n'a plus rien à dire.
                if (!travail.isActive || panne.isCompleted) return@observer
                constat.arret?.let {
                    terminee = constat.terminee && constat.panne == null
                    panne.complete(it)
                    return@observer
                }
                sort.value = constat.commencee && constat.enLecture
                val etat = if (constat.commencee) EtatLecture.Image(constat.ratio) else null
                vision.value = vision.value?.let { it.copy(etat = etat ?: it.etat, pistes = constat.pistes) }
                if (constat.commencee && !commencee) {
                    commencee = true
                    retenir(regard)
                    if (aFiger) basculerPause()
                    aFiger = false
                }
                choix.remettre(constat.pistes)
            }
            val montrer: (List<SousTitre>) -> Unit = { if (travail.isActive) textes.value = it }
            lancer(montrer, observer)
            val garde =
                launch {
                    // En pause, le silence est voulu.
                    combine(sort, pause) { sortVraiment, arrete -> sortVraiment.takeIf { !arrete } }
                        .collectLatest { sortVraiment ->
                            if (sortVraiment == null) return@collectLatest
                            delay(if (sortVraiment) rythme.stableMs else rythme.silenceMs)
                            when {
                                sortVraiment -> stable = true
                                !attend -> panne.complete(Panne.RESEAU)
                            }
                        }
                }
            val cause = panne.await()
            garde.cancel()
            val position = lecteur.constat().positionMs
            // Tout de suite : l'essai suivant ne doit jamais ouvrir une seconde connexion.
            lecteur.fermer()
            textes.value = emptyList()
            Arret(cause, commencee, stable, position, terminee)
        }

    /** Une chaîne n'est « vue » qu'une fois arrivée : une chaîne en panne ne sera pas rouverte au démarrage. */
    private fun retenir(regard: Regard) {
        portee.launch(Dispatchers.Main.immediate) {
            val nouvelles = vues().voir(regard.enVue())
            vues = nouvelles
            try {
                donnees.regler(VUES, nouvelles.enTexte())
            } catch (_: SQLException) {
                // Mémoire pleine : la chaîne se regarde quand même.
            }
        }
    }

    private suspend fun vues(): Vues = vues ?: Vues.depuis(donnees.reglage(VUES)).also { vues = it }

    private suspend fun retrouver(vue: Vue): Regard? {
        val chaine = donnees.retrouver(vue.liste, vue.trace) ?: return null
        return vue.regard(chaine)
    }
}
