package app.zapea.tv.lecture

import android.os.SystemClock
import android.view.SurfaceView
import app.zapea.coeur.lecture.CauseArret
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Essais
import app.zapea.coeur.lecture.FILM_MIN_MS
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Piste
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.lecture.TypePiste
import app.zapea.coeur.lecture.Usage
import app.zapea.coeur.lecture.aReprendre
import app.zapea.coeur.lecture.causeArret
import app.zapea.coeur.lecture.dureeSure
import app.zapea.coeur.lecture.filmFini
import app.zapea.coeur.lecture.finCroyable
import app.zapea.coeur.lecture.memeFilm
import app.zapea.coeur.lecture.positionSure
import app.zapea.coeur.listes.EtatCompte
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Passage
import app.zapea.tv.donnees.Video
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

/** Laisse à la connexion d'avant le temps de se fermer, et n'ouvre que le dernier film d'une suite d'appuis. */
private const val PAUSE_MS = 200L
private const val SAUT_MS = 500L

/** Viser la toute fin finirait le film au lieu de montrer ses dernières images. */
private const val AVANT_LA_FIN_MS = 1_000L

/** Film ou épisode à l'écran. */
data class Seance(
    val video: Video,
    /** Vide si le titre s'est verrouillé entre-temps. */
    val nom: String,
    val etat: EtatLecture = EtatLecture.Chargement,
    val pistes: List<Piste> = emptyList(),
    val format: FormatImage = FormatImage.AJUSTE,
    val enPause: Boolean = false,
    /** 0 : inconnue. */
    val dureeMs: Long = 0,
    /** Faux : ce film ne permet pas d'avancer, et se lit depuis le début. Nul tant que rien n'est à l'écran. */
    val avancer: Boolean? = null,
    /** Arrivé au bout : l'épisode suivant peut être proposé. */
    val finie: Boolean = false,
    /** Vrai si la suite peut partir seule. Faux après un visionnage trop court : des fichiers piégés boucleraient. */
    val enchainer: Boolean = false,
) {
    /** Ni nom ni clé : ils ne doivent se retrouver dans aucun journal. */
    override fun toString(): String = "Seance($etat, avancer=$avancer, finie=$finie)"
}

/** Fin d'une ouverture ; [panne] nulle : le film est arrivé au bout. */
private class Issue(
    val panne: Panne?,
    val commencee: Boolean,
    val stable: Boolean,
)

/**
 * Lit un film ou un épisode, et garde où il en est. Le verrou est relu à chaque ouverture, et l'adresse jamais
 * gardée. Chaque ouverture attend sa place du [Gardien]. À utiliser depuis le fil principal.
 */
class Projecteur(
    private val donnees: Donnees,
    private val lecteur: Lecteur,
    private val surface: SurfaceView,
    private val portee: CoroutineScope,
    private val enLigne: StateFlow<Boolean>,
    private val gardien: Gardien,
    /** Faux derrière une autre application : aucune demande n'y ouvre de vidéo, d'où qu'elle vienne. */
    private val devant: () -> Boolean,
    /** Position, durée et fin de la vidéo : à écrire hors de la portée de l'écran. */
    private val garder: (Video, Long, Long, Boolean) -> Unit,
    /** Arrête les textes du catalogue en route, et rend la main une fois que c'est fait. */
    private val ceder: suspend () -> Unit = {},
    private val compte: suspend (Long) -> EtatCompte? = { null },
    private val rythme: Rythme = Rythme(),
    private val ecritureMs: Long = 10_000,
    private val horloge: () -> Long = SystemClock::elapsedRealtime,
) {
    private val seance = MutableStateFlow<Seance?>(null)
    private val textes = MutableStateFlow(emptyList<SousTitre>())
    private val pause = MutableStateFlow(false)
    private val choix = ChoixPistes(lecteur)
    private var ouverture: Job? = null

    /** Rang de la dernière ouverture : une ancienne, qui finirait en retard, ne doit pas fermer la nouvelle. */
    private var derniereOuverture = 0
    private var saut: Job? = null

    /** Endroit visé par des appuis pas encore appliqués. */
    private var visee: Long? = null

    /** Bon code donné pour cette vidéo, et pour elle seule. */
    private var permis: Accord? = null

    /** Dernier endroit connu : c'est là que se rouvre une vidéo coupée. */
    private var connue = 0L

    /** Vrai depuis la première image de cette ouverture : avant, il n'y a rien à garder. */
    private var commencee = false

    /** En dessous, rien n'est gardé : relu depuis le début faute de sauts, un film ne doit pas perdre sa place. */
    private var plancher = 0L

    /** Durée de la fiche, ou 0. Une vidéo bien plus courte n'est pas ce film, et n'écrit rien. */
    private var prevueMs = 0L

    /** Temps réellement passé à regarder cette vidéo. */
    private var regardeMs = 0L
    private var joueDepuis: Long? = null

    val etat: StateFlow<Seance?> = seance
    val sousTitres: StateFlow<List<SousTitre>> = textes

    /**
     * [accord] : bon code donné pour ce titre, s'il est verrouillé. Il ne vaut plus pour la vidéo suivante.
     * [dureeFicheMs] : durée annoncée par sa fiche, 0 si elle ne la dit pas.
     */
    fun regarder(
        video: Video,
        nom: String,
        departMs: Long = 0,
        accord: Accord? = null,
        dureeFicheMs: Long = 0,
    ) {
        couper()
        choix.oublier()
        permis = accord
        regardeMs = 0
        prevueMs = dureeFicheMs
        plancher = 0
        ouvrirA(positionSure(departMs, 0), Seance(video, nom))
    }

    /** Après une panne : là où elle s'est arrêtée, ou depuis le début. */
    fun reessayer(depuisLeDebut: Boolean = false) {
        val courante = seance.value ?: return
        val ou = if (depuisLeDebut) 0 else position()
        couper()
        if (depuisLeDebut) plancher = 0
        ouvrirA(ou, Seance(courante.video, courante.nom, format = courante.format))
    }

    private fun ouvrirA(
        positionMs: Long,
        nouvelle: Seance,
    ) {
        // Demandée juste avant de passer derrière : elle est oubliée, avec le code donné pour elle.
        if (!devant()) return fermer()
        connue = positionMs
        seance.value = nouvelle
        ouverture =
            portee.launch(Dispatchers.Main.immediate) {
                ceder()
                delay(PAUSE_MS)
                suivre()
            }
    }

    /** Endroit à l'écran, ou celui qui vient d'être visé. */
    fun position(): Long = visee ?: if (commencee) lecteur.constat().positionMs else connue

    fun basculerPause() {
        val courante = seance.value?.takeIf { it.etat is EtatLecture.Image } ?: return
        pause.value = !pause.value
        seance.value = courante.copy(enPause = pause.value)
        lecteur.pause(pause.value)
        if (pause.value) noter()
    }

    /** Appuis cumulés : le fournisseur ne reçoit qu'une demande pour une suite d'appuis. */
    fun sauter(ecartMs: Long) {
        val courante = seance.value ?: return
        if (!commencee || courante.avancer == false) return
        visee = borner(position() + ecartMs, courante.dureeMs)
        saut?.cancel()
        saut =
            portee.launch(Dispatchers.Main.immediate) {
                delay(SAUT_MS)
                visee?.let(::allerA)
            }
    }

    fun allerA(positionMs: Long) {
        saut?.cancel()
        visee = null
        val courante = seance.value ?: return
        if (!commencee) return
        if (lecteur.allerA(borner(positionMs, courante.dureeMs))) {
            plancher = 0
            noter()
        } else {
            seance.value = courante.copy(avancer = false)
        }
    }

    private fun borner(
        positionMs: Long,
        dureeMs: Long,
    ) = positionSure(positionMs, maxOf(0, dureeMs - AVANT_LA_FIN_MS))

    /** Gardé tant qu'on reste sur cette vidéo, même après une coupure. [rang] nul : aucune piste. */
    fun choisir(
        type: TypePiste,
        rang: Int?,
    ) {
        val fait = choix.choisir(type, rang, seance.value?.pistes.orEmpty())
        if (fait && type == TypePiste.TEXTE) textes.value = emptyList()
    }

    /** Pour cette vidéo seulement. */
    fun changerFormat(format: FormatImage) {
        seance.value = seance.value?.copy(format = format)
    }

    /** À appeler aussi dès que l'application passe derrière une autre : l'accord ne survit pas. */
    fun fermer() {
        couper()
        permis = null
        seance.value = null
    }

    private fun couper() {
        noter()
        compterLeTemps(false)
        commencee = false
        ouverture?.cancel()
        saut?.cancel()
        visee = null
        pause.value = false
        lecteur.fermer()
        textes.value = emptyList()
    }

    /** Une ouverture après l'autre, jusqu'à la fin ou une panne définitive. */
    private suspend fun suivre() {
        var essais = Essais()
        while (true) {
            if (attendreReseau()) essais = Essais()
            val issue = ouvrir() ?: return
            if (issue.panne == null) return finir()
            if (issue.stable) essais = Essais()
            // Coupée pendant une pause : rien ne sert de rouvrir avant la reprise.
            pause.first { !it }
            // Sans sauts, elle repartirait du début : mieux vaut le dire que recommencer le film à son insu.
            val perdue = seance.value?.avancer == false && aReprendre(connue, 0)
            if (!perdue && !enLigne.value) continue
            val suite = if (perdue) null else essais.suivant(issue.panne, issue.commencee, rythme)
            if (suite == null) {
                arreter(issue.panne, attendre = perdue)
                essais = Essais()
            } else {
                essais = suite.first
                val essai = suite.second
                changer(EtatLecture.Essai(essai.numero, essai.sur, essai.refus))
                delay(essai.attenteMs)
            }
        }
    }

    private fun finir() {
        val enchainer = regardeMs >= FILM_MIN_MS && arriveeAuBout()
        val fin = EtatLecture.Echec(CauseArret.FINIE)
        seance.value = seance.value?.copy(etat = fin, finie = true, enchainer = enchainer)
    }

    /** Vrai s'il a fallu attendre. */
    private suspend fun attendreReseau(): Boolean {
        if (enLigne.value) return false
        changer(EtatLecture.HorsLigne)
        enLigne.first { it }
        changer(EtatLecture.Chargement)
        return true
    }

    /** Dit la cause, puis ne rend la main que si le réseau était en fait tombé. [attendre] : jamais. */
    private suspend fun arreter(
        panne: Panne,
        attendre: Boolean,
    ) {
        val refus = panne == Panne.REFUS || panne == Panne.COMPLET
        val liste = seance.value?.video?.liste
        val cause = causeArret(panne, if (refus && liste != null) compte(liste) else null)
        changer(EtatLecture.Echec(cause))
        if (attendre || cause != CauseArret.MUETTE) awaitCancellation()
        enLigne.first { !it }
    }

    private fun changer(etat: EtatLecture) {
        seance.value = seance.value?.copy(etat = etat)
    }

    /** Prend une place, ouvre la vidéo et attend qu'elle s'arrête. Nul si elle ne peut pas être ouverte. */
    private suspend fun ouvrir(): Issue? {
        val video = seance.value?.video ?: return null
        val rang = ++derniereOuverture
        return gardien.tenir(video.liste, Usage.LECTURE, { rendreVideo(rang) }, ::perdre) { passer(video) }
    }

    /** Garde où en est une vidéo interrompue, puis attend la coupure. Une ouverture plus récente l'a déjà fait. */
    private suspend fun rendreVideo(rang: Int) {
        if (rang == derniereOuverture) {
            noter()
            compterLeTemps(false)
            commencee = false
            lecteur.fermer()
        }
        lecteur.attendreCoupure()
    }

    /** Place refusée, ou reprise par une autre connexion. Rien ne repart seul : ce serait la lui reprendre. */
    private fun perdre(par: Usage): Issue? {
        saut?.cancel()
        visee = null
        textes.value = emptyList()
        if (par == Usage.ENREGISTREMENT) {
            changer(EtatLecture.Echec(CauseArret.ENREGISTREMENT_EN_COURS))
        } else {
            permis = null
            seance.value = null
        }
        return null
    }

    /** Relit le verrou, puis lit la vidéo. */
    private suspend fun passer(video: Video): Issue? {
        val passage = donnees.films.passage(video, permis)
        if (passage is Passage.Libre) return lire(passage)
        if (passage == Passage.Verrouille) {
            // Le nom ne reste pas non plus à l'écran.
            seance.value = Seance(video, nom = "", etat = EtatLecture.Verrou)
        } else {
            val aRessaisir = donnees.acces(video.liste) == null
            changer(EtatLecture.Echec(if (aRessaisir) CauseArret.A_RESSAISIR else CauseArret.ABSENTE))
        }
        return null
    }

    private suspend fun lire(passage: Passage.Libre): Issue =
        coroutineScope {
            val travail = coroutineContext.job
            val fin = CompletableDeferred<Panne?>()
            val sort = MutableStateFlow(false)
            val depart = connue
            var stable = false
            choix.rouvrir()
            val observer: (Constat) -> Unit = observer@{ constat ->
                // Une ouverture annulée ou finie n'a plus rien à dire.
                if (!travail.isActive || fin.isCompleted) return@observer
                val lu = lecteur.constat()
                if (commencee && lu.positionMs > 0) connue = lu.positionMs
                val arret = constat.arret
                if (lu.filmFini() || arret != null) {
                    fin.complete(if (lu.filmFini()) null else arret)
                    return@observer
                }
                sort.value = constat.commencee && constat.enLecture
                compterLeTemps(sort.value)
                if (constat.commencee && !commencee) commencer(lu, depart)
                montrer(constat, lu)
                choix.remettre(constat.pistes)
            }
            lecteur.ouvrir(
                adresse = passage.adresse,
                surface = surface,
                sousTitres = { if (travail.isActive) textes.value = it },
                changement = observer,
                depuisLeDebut = true,
                departMs = depart,
                origine = passage.origine,
            )
            val gardes =
                listOf(
                    launch {
                        // En pause, le silence est voulu.
                        combine(sort, pause) { sortVraiment, arrete -> sortVraiment.takeIf { !arrete } }
                            .collectLatest { sortVraiment ->
                                if (sortVraiment == null) return@collectLatest
                                delay(if (sortVraiment) rythme.stableMs else rythme.silenceMs)
                                if (sortVraiment) stable = true else fin.complete(Panne.RESEAU)
                            }
                    },
                    launch {
                        while (true) {
                            delay(ecritureMs)
                            if (sort.value) noter()
                        }
                    },
                )
            val panne = fin.await()
            gardes.forEach { it.cancel() }
            noter(finie = panne == null)
            val issue = Issue(panne, commencee, stable)
            commencee = false
            compterLeTemps(false)
            // Tout de suite : l'essai suivant ne doit jamais ouvrir une seconde connexion.
            lecteur.fermer()
            textes.value = emptyList()
            issue
        }

    /** Première image. Un serveur sans sauts a ignoré l'endroit demandé : la place gardée reste la bonne. */
    private fun commencer(
        lu: Constat,
        depart: Long,
    ) {
        commencee = true
        connue = lu.positionMs
        if (!lu.deplacable) plancher = maxOf(plancher, depart)
    }

    private fun montrer(
        constat: Constat,
        lu: Constat,
    ) {
        val courante = seance.value ?: return
        val etat = if (constat.commencee) EtatLecture.Image(constat.ratio) else courante.etat
        val duree = dureeSure(lu.dureeMs, lu.positionMs)
        val avancer = if (commencee) lu.deplacable else courante.avancer
        seance.value = courante.copy(etat = etat, pistes = constat.pistes, dureeMs = duree, avancer = avancer)
    }

    private fun compterLeTemps(joue: Boolean) {
        val maintenant = horloge()
        joueDepuis?.let { regardeMs += maintenant - it }
        joueDepuis = maintenant.takeIf { joue }
    }

    /** Écrit où en est la vidéo, si elle a montré quelque chose. Après une erreur, le dernier endroit connu. */
    private fun noter(finie: Boolean = false) {
        val video = seance.value?.video ?: return
        if (!commencee) return
        val lu = lecteur.constat()
        val ici = visee ?: lu.positionMs
        if (ici > 0) connue = ici
        if (connue < plancher || !memeFilm(lu.dureeMs, prevueMs)) return
        garder(video, connue, lu.dureeMs, finie && arriveeAuBout())
    }

    /** Le lecteur s'arrête aussi après un message du fournisseur, ou un flux coupé : ce n'est pas la fin du film. */
    private fun arriveeAuBout() = connue >= plancher && finCroyable(connue, prevueMs)
}
