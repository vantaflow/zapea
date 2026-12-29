package app.zapea.tv.enregistrement

import android.database.SQLException
import android.os.SystemClock
import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.enregistrement.DUREE_MAX_MS
import app.zapea.coeur.enregistrement.RefusEnregistrement
import app.zapea.coeur.enregistrement.nomPartie
import app.zapea.coeur.enregistrement.placePourCommencer
import app.zapea.coeur.enregistrement.seGarde
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.lecture.Usage
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Inacheve
import app.zapea.tv.donnees.Inscrit
import app.zapea.tv.donnees.Passage
import app.zapea.tv.lecture.EnCours
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.lecture.VideoEcrite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

private const val NON_NOTE = "Enregistrement : écriture en base refusée"
private const val NON_EFFACE = "Enregistrement : fichier impossible à effacer"
private const val NON_RELU = "Enregistrement : fichier impossible à relire"

/** Entre deux regards sur l'écriture. */
private const val PAS_MS = 1_000L

/** Ce qu'une fermeture forcée peut faire oublier à la base ; les fichiers, eux, disent vrai. */
private const val NOTER_MS = 30_000L

/** Entre deux coutures notées : un flux qui ne ferait que cela écrirait sans cesse. */
private const val COUTURES_MS = 5_000L

/** Temps laissé à l'écran pour finir ce qu'il lisait, une fois l'enregistrement terminé. */
private const val RELECTURE_MS = 60_000L

/** [accord] : bon code, pour une chaîne verrouillée. [jusqua] : heure de la fin voulue, ou nul. */
class Ordre(
    val chaine: Chaine,
    val dossier: Dossier,
    val accord: Accord? = null,
    val jusqua: Long? = null,
)

sealed interface Depart {
    /** Le premier octet est écrit. */
    class Commence(
        val id: Long,
    ) : Depart

    class Refuse(
        val cause: CauseFin,
    ) : Depart

    /** Chaîne verrouillée : le code d'abord. */
    data object Code : Depart
}

/** [gardee] : il en reste quelque chose à regarder. */
class Fin(
    val id: Long,
    val cause: CauseFin,
    val gardee: Boolean,
)

/** Un enregistrement, de son inscription à la fermeture de ses fichiers. */
private class Seance(
    val inscrit: Inscrit,
    val chaine: Chaine,
    val ordre: Ordre,
    val ecriture: Ecriture,
    val captation: Captation,
) {
    val video = CompletableDeferred<VideoEcrite?>()
}

/**
 * Un seul enregistrement à la fois, dans [portee] : il continue quand l'écran se ferme. La connexion passe du direct à
 * lui, puis revient au direct, sans jamais en ouvrir deux.
 */
class Enregistreur(
    private val donnees: Donnees,
    private val gardien: Gardien,
    private val enLigne: StateFlow<Boolean>,
    private val portee: CoroutineScope,
    private val noter: (String, Throwable?) -> Unit,
    /** Demande à Android de garder l'application en vie tant que [actif] est vrai. Faux s'il refuse. */
    private val veiller: () -> Boolean,
    /** Tous ceux que cet appareil connaît, présents ou non. */
    private val dossiers: () -> List<Dossier>,
    private val rythme: Rythme = Rythme(),
    private val dureeMaxMs: Long = DUREE_MAX_MS,
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    private val unSeul = Mutex()
    private val visible = MutableStateFlow<EnCours?>(null)
    private val travaille = MutableStateFlow(false)
    private val finie = MutableStateFlow<Fin?>(null)

    /** Écritures dont les fichiers sont encore ouverts, avec leur dossier. */
    private val ouvertes = MutableStateFlow(emptyMap<Ecriture, Dossier>())

    @Volatile
    private var seance: Seance? = null

    /** Raison d'un arrêt demandé, par la personne ou par l'application, même avant la séance. La première compte. */
    private val voulue = AtomicReference<CauseFin?>(null)

    val enCours: StateFlow<EnCours?> = visible

    /** Plus long que [enCours] : du premier contrôle réussi à la dernière écriture en base. */
    val actif: StateFlow<Boolean> = travaille

    /** Dernière fin, y compris un refus après l'ouverture de la connexion, ou ce que [reparer] a trouvé. */
    val derniere: StateFlow<Fin?> = finie

    /** Rend la main au premier octet écrit, ou au refus. Quitter l'écran pendant ce temps n'arrête rien. */
    suspend fun demarrer(ordre: Ordre): Depart {
        val depart = CompletableDeferred<Depart>()
        // Un refus se dit une fois tout rangé : un nouvel essai peut suivre aussitôt.
        val travail = portee.launch { depart.complete(enregistrer(ordre, depart)) }
        // Une erreur imprévue ne doit pas faire attendre pour toujours.
        travail.invokeOnCompletion { depart.complete(Depart.Refuse(CauseFin.INTERROMPU)) }
        return depart.await()
    }

    /** Sans effet s'il n'y en a pas. La fin arrive ensuite dans [derniere]. */
    fun arreter(cause: CauseFin = CauseFin.ARRETE) {
        if (!travaille.value) return
        // D'abord le retenir : la séance qui se prépare le verra, et une séance déjà là se voit juste après.
        voulue.compareAndSet(null, cause)
        seance?.let { portee.launch { it.captation.couper() } }
    }

    /**
     * Le support monté à [chemin] s'en va. Ses fichiers se ferment aussitôt, même en cours d'écriture ou de lecture :
     * un seul encore ouvert, et Android fermerait l'application de force.
     */
    fun libererSupport(chemin: String) {
        val siennes = ouvertes.value.filterValues { it.repere == chemin || it.repere.startsWith("$chemin/") }.keys
        // La raison d'abord : l'écriture qui échoue en donnerait une autre.
        if (seance?.ecriture in siennes) arreter(CauseFin.SUPPORT)
        siennes.forEach { ecriture -> portee.launch(Dispatchers.IO) { fermer(ecriture) } }
    }

    /**
     * À l'ouverture de l'application : dit pourquoi s'est arrêté ce qu'une fermeture forcée a laissé sans fin. Son
     * support absent, c'est lui qui est parti. Ce que contiennent vraiment les fichiers remplace ce qui était noté.
     */
    suspend fun reparer() =
        unSeul.withLock {
            val courante = seance?.inscrit?.id
            val restes = donnees.enregistrements.inacheves().filter { it.id != courante }
            if (restes.isEmpty()) return@withLock
            withContext(Dispatchers.IO) {
                val presents = dossiers().filter { it.present() }
                restes.forEach { reste -> reparer(reste, presents.firstOrNull { it.repere == reste.dossier }) }
            }
        }

    private suspend fun reparer(
        reste: Inacheve,
        dossier: Dossier?,
    ) {
        val enregistrements = donnees.enregistrements
        if (dossier == null) {
            enregistrements.clore(reste, CauseFin.SUPPORT)
            finie.value = Fin(reste.id, CauseFin.SUPPORT, gardee = reste.octets > 0)
            return
        }
        try {
            // Une partie a pu s'ouvrir juste avant l'arrêt, sans être notée.
            val relue = Relue(dossier, reste.nom, Int.MAX_VALUE, emptyList())
            val (parties, octets) = relue.use { it.trouvees to it.octets }
            if (octets > 0) {
                enregistrements.clore(reste, CauseFin.INTERROMPU, parties, octets)
            } else {
                effacer(dossier, reste.id, reste.nom, parties)
            }
            finie.value = Fin(reste.id, CauseFin.INTERROMPU, gardee = octets > 0)
        } catch (e: IOException) {
            // Support abîmé : la prochaine ouverture essaiera de nouveau.
            noter(NON_RELU, e)
        }
    }

    /** [depart] reçoit le premier octet. Rend ce qu'il y a à dire à la fin, s'il n'est jamais venu. */
    private suspend fun enregistrer(
        ordre: Ordre,
        depart: CompletableDeferred<Depart>,
    ): Depart {
        val refus =
            unSeul.withLock {
                val trouve = controler(ordre)
                if (trouve == null) {
                    voulue.set(null)
                    travaille.value = true
                }
                trouve
            }
        return refus ?: occuper(ordre, depart)
    }

    /** Range ensuite, dans tous les cas. Un second, refusé avant, ne touche pas à celui qui continue. */
    private suspend fun occuper(
        ordre: Ordre,
        depart: CompletableDeferred<Depart>,
    ): Depart =
        try {
            val nouvelle = unSeul.withLock { preparer(ordre) }
            mener(nouvelle, depart)
        } catch (e: RefusEnregistrement) {
            Depart.Refuse(e.raison)
        } finally {
            seance = null
            travaille.value = false
        }

    /** Ce qui se sait sans connexion : un refus ici ne coupe pas l'image. */
    private suspend fun controler(ordre: Ordre): Depart? {
        if (travaille.value) return Depart.Refuse(CauseFin.DEJA_EN_COURS)
        when (passage(ordre)) {
            is Passage.Libre -> Unit
            Passage.Verrouille -> return Depart.Code
            else -> return Depart.Refuse(CauseFin.ABSENTE)
        }
        val cause =
            withContext(Dispatchers.IO) {
                when {
                    !ordre.dossier.present() -> CauseFin.SUPPORT
                    !placePourCommencer(ordre.dossier.placeLibre()) -> CauseFin.PLACE
                    else -> null
                }
            }
        return cause?.let { Depart.Refuse(it) }
    }

    /** Relu à chaque connexion : la liste a pu changer, et un verrou se poser. */
    private suspend fun passage(ordre: Ordre): Passage {
        val chaine = donnees.actuelle(ordre.chaine, ordre.accord) ?: return Passage.Illisible
        return donnees.passage(chaine.id, ordre.accord)
    }

    /** Inscrit l'enregistrement avant son premier octet. Un refus ici n'a encore rien coupé. */
    private suspend fun preparer(ordre: Ordre): Seance {
        if (!veiller()) throw RefusEnregistrement(CauseFin.ANDROID)
        val chaine = donnees.actuelle(ordre.chaine, ordre.accord) ?: throw RefusEnregistrement(CauseFin.ABSENTE)
        val inscrit =
            try {
                val titre = titre(chaine, ordre.accord)
                donnees.enregistrements.inscrire(chaine.id, titre, ordre.dossier.repere)
            } catch (e: SQLException) {
                noter(NON_NOTE, e)
                throw RefusEnregistrement(CauseFin.ECRITURE)
            }
        if (inscrit == null) throw RefusEnregistrement(CauseFin.ABSENTE)
        val ecriture = Ecriture(ordre.dossier, inscrit.nom, horloge = SystemClock::elapsedRealtime)
        ouvertes.update { it + (ecriture to ordre.dossier) }
        val captation = Captation({ passage(ordre) }, ecriture, enLigne, rythme, noter = noter)
        return Seance(inscrit, chaine, ordre, ecriture, captation).also { seance = it }
    }

    private suspend fun titre(
        chaine: Chaine,
        accord: Accord?,
    ): String? {
        val fiche = donnees.guides.fiche(chaine.id, horloge(), accord)
        return fiche.actuel?.programme?.titre
    }

    private suspend fun mener(
        seance: Seance,
        depart: CompletableDeferred<Depart>,
    ): Depart {
        var cause = CauseFin.INTERROMPU
        var issue: Depart = Depart.Refuse(cause)
        try {
            // Arrêté pendant qu'il se préparait : rien ne s'annonce, et l'image ne se coupe pas.
            if (voulue.get() == null) cause = recevoir(seance, depart)
        } finally {
            issue = withContext(NonCancellable) { finir(seance, voulue.get() ?: cause) }
        }
        return issue
    }

    /** L'annonce d'abord : l'écran ferme sa connexion. Puis une place, pour toute la durée, coupures comprises. */
    private suspend fun recevoir(
        seance: Seance,
        depart: CompletableDeferred<Depart>,
    ): CauseFin =
        coroutineScope {
            val captation = seance.captation
            val chaine = seance.chaine
            visible.value = EnCours(seance.inscrit.id, chaine.liste, chaine.trace, captation.coupee, seance.video)
            val suivi = launch { surveiller(seance, depart) }
            try {
                gardien.tenir(chaine.liste, Usage.ENREGISTREMENT, captation::couper, { CauseFin.DEJA_EN_COURS }) {
                    captation.capter()
                }
            } finally {
                suivi.cancel()
            }
        }

    /** Annonce le premier octet, garde en base où en est l'écriture, et arrête à l'heure. */
    private suspend fun surveiller(
        seance: Seance,
        depart: CompletableDeferred<Depart>,
    ) = coroutineScope {
        launch {
            seance.captation.commencee.first { it }
            seance.video.complete(seance.ecriture)
            depart.complete(Depart.Commence(seance.inscrit.id))
        }
        val debut = SystemClock.elapsedRealtime()
        var notee = EtatEcriture()
        var noteeA = debut
        while (true) {
            delay(PAS_MS)
            val maintenant = SystemClock.elapsedRealtime()
            if (maintenant - debut >= dureeMaxMs) arreter(CauseFin.DUREE)
            val jusqua = seance.ordre.jusqua
            if (jusqua != null && horloge() >= jusqua) arreter()
            val etat = seance.ecriture.etat()
            val attente =
                when {
                    etat.parties != notee.parties -> 0
                    etat.coutures.size != notee.coutures.size -> COUTURES_MS
                    else -> NOTER_MS
                }
            if (etat != notee && maintenant - noteeA >= attente) {
                garder(seance, etat, null)
                notee = etat
                noteeA = maintenant
            }
        }
    }

    /** L'ordre compte : la place est déjà rendue, et l'écran ne doit apprendre la fin qu'une fois le direct permis. */
    private suspend fun finir(
        seance: Seance,
        recue: CauseFin,
    ): Depart {
        visible.value = null
        val cause = withContext(Dispatchers.IO) { terminer(seance.ecriture, recue) }
        val etat = seance.ecriture.etat()
        val id = seance.inscrit.id
        val commencee = etat.octets > 0
        seance.video.complete(seance.ecriture.takeIf { commencee })
        val gardee = seGarde(cause, etat.octets)
        val dossier = seance.ordre.dossier
        val effacee =
            !gardee && withContext(Dispatchers.IO) { effacer(dossier, id, seance.inscrit.nom, etat.parties) }
        if (!effacee) garder(seance, etat, cause)
        finie.value = Fin(id, cause, gardee)
        fermerPlusTard(seance.ecriture, aussitot = cause == CauseFin.SUPPORT)
        return when {
            commencee -> Depart.Commence(id)
            cause == CauseFin.VERROUILLEE -> Depart.Code
            else -> Depart.Refuse(cause)
        }
    }

    /** Un arrêt voulu dont les derniers octets n'ont pas pu être garantis n'est plus une fin normale. */
    private fun terminer(
        ecriture: Ecriture,
        recue: CauseFin,
    ): CauseFin =
        try {
            ecriture.finir()
            recue
        } catch (e: ArretEcriture) {
            if (recue == CauseFin.ARRETE || recue == CauseFin.TERMINEE || recue == CauseFin.DUREE) e.raison else recue
        }

    private suspend fun garder(
        seance: Seance,
        etat: EtatEcriture,
        cause: CauseFin?,
    ) {
        try {
            donnees.enregistrements.noter(seance.inscrit.id, etat.parties, etat.octets, etat.coutures, cause)
        } catch (e: SQLException) {
            // Mémoire pleine : les fichiers restent, et l'ouverture suivante les retrouvera.
            noter(NON_NOTE, e)
        }
    }

    /** Les fichiers d'abord : une ligne sans fichier vaut mieux qu'un fichier que plus rien ne connaît. */
    private suspend fun effacer(
        dossier: Dossier,
        id: Long,
        nom: String,
        parties: Int,
    ): Boolean =
        try {
            for (rang in 1..parties) dossier.effacer(nomPartie(nom, rang))
            donnees.enregistrements.effacer(id)
            true
        } catch (e: IOException) {
            noter(NON_EFFACE, e)
            false
        } catch (e: SQLException) {
            noter(NON_NOTE, e)
            false
        }

    /** L'écran lit peut-être encore les dernières secondes. */
    private fun fermerPlusTard(
        ecriture: Ecriture,
        aussitot: Boolean,
    ) {
        portee.launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) {
            try {
                if (!aussitot) delay(RELECTURE_MS)
            } finally {
                fermer(ecriture)
            }
        }
    }

    private fun fermer(ecriture: Ecriture) {
        ecriture.close()
        ouvertes.update { it - ecriture }
    }
}
