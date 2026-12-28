package app.zapea.tv.listes

import android.database.SQLException
import app.zapea.coeur.listes.HEURE_MS
import app.zapea.coeur.listes.estEchue
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.CoffreIndisponible
import app.zapea.tv.donnees.DELAI_LISTES
import app.zapea.tv.donnees.Donnees
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private const val DELAI_DEPART = 24
private val DELAIS_HEURES = listOf(6, 12, 24, 72)

/** Met les listes à jour, une seule fois à la fois chacune, même si l'écran se ferme. */
class MisesAJour(
    private val donnees: Donnees,
    private val importateur: Importateur,
    private val portee: CoroutineScope,
    private val guides: Guides? = null,
    private val catalogues: Catalogues? = null,
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    private val travaux = ConcurrentHashMap<Long, Job>()

    /** Listes dont les identifiants changent : le rattrapage ne doit pas les relancer avec les anciens. */
    private val enRessaisie = ConcurrentHashMap.newKeySet<Long>()

    private val arrets = AtomicInteger()
    private val lues = MutableStateFlow(emptyMap<Long, Int>())

    /** Nombre de chaînes déjà lues, pour chaque liste en cours de mise à jour. */
    val enCours: StateFlow<Map<Long, Int>> = lues

    @Synchronized
    fun lancer(
        liste: Long,
        fichier: (() -> InputStream)? = null,
        nouvelAcces: Boolean = false,
    ): Job {
        travaux[liste]?.takeIf { it.isActive }?.let { return it }
        lues.update { it + (liste to 0) }
        val travail =
            portee.launch(start = CoroutineStart.LAZY) {
                val bilan = importateur.importer(liste, fichier) { n -> lues.update { it + (liste to n) } }
                // L'adresse du guide vient de changer avec la liste : un essai fait avec l'ancienne ne compte pas.
                if (nouvelAcces && bilan is Bilan.Reussi) guides?.reprendre(liste)
            }
        travaux[liste] = travail
        travail.invokeOnCompletion {
            if (travaux.remove(liste, travail)) lues.update { it - liste }
        }
        travail.start()
        return travail
    }

    suspend fun annuler(liste: Long) {
        travaux[liste]?.cancelAndJoin()
    }

    /** Arrête aussi le rattrapage en cours, qui lancerait sinon la liste suivante. */
    suspend fun arreterTout() {
        arrets.incrementAndGet()
        catalogues?.arreter()
        travaux.keys.toList().forEach { annuler(it) }
    }

    /** Désactivée, une liste ne garde aucune connexion ouverte. */
    suspend fun activer(
        liste: Long,
        active: Boolean,
    ) {
        if (!active) {
            annuler(liste)
            guides?.annulerListe(liste)
        }
        sansCatalogue(liste) { donnees.activer(liste, active) }
    }

    /** Aucun film de la liste ne se charge pendant [action] : un ancien compte écrirait dans le nouveau. */
    private suspend fun sansCatalogue(
        liste: Long,
        action: suspend () -> Unit,
    ) = if (catalogues == null) action() else catalogues.sansChargement(liste, action)

    /**
     * Nouveaux identifiants, puis mise à jour tout de suite. Faux si l'appareil n'a pas pu les garder, ou sans
     * [accord] s'il en faut un : ce qui est verrouillé dans une autre liste arriverait ici sans verrou.
     */
    suspend fun ressaisir(
        liste: Long,
        acces: Acces,
        fichier: (() -> InputStream)? = null,
        accord: Accord? = null,
    ): Boolean {
        if (accord == null && donnees.accordRequis()) return false
        enRessaisie += liste
        try {
            annuler(liste)
            guides?.annulerListe(liste)
            sansCatalogue(liste) { donnees.remplacerAcces(liste, acces) }
            lancer(liste, fichier, nouvelAcces = true)
            return true
        } catch (_: CoffreIndisponible) {
            return false
        } catch (_: SQLException) {
            return false
        } finally {
            enRessaisie -= liste
        }
    }

    /** Faux sans [accord] s'il en faut un : supprimer puis rajouter une liste ne doit pas les effacer. */
    suspend fun supprimer(
        liste: Long,
        accord: Accord? = null,
    ): Boolean {
        if (accord == null && donnees.accordRequis()) return false
        annuler(liste)
        guides?.annulerListe(liste)
        sansCatalogue(liste) { donnees.supprimer(liste) }
        return true
    }

    /** Met à jour, une par une, les listes échues. [lie] : l'annuler arrête aussi ce qu'il a lancé. */
    suspend fun rattraper(lie: Boolean = false) {
        val depart = arrets.get()
        val delai = delaiHeures() * HEURE_MS
        val echues =
            donnees
                .listes()
                .filter { it.active && it.prete && !it.aRessaisir && it.type != TypeListe.FICHIER }
                .filter { estEchue(horloge(), it.historique, delai) }
        for (liste in echues) {
            if (arrets.get() != depart) return
            if (liste.id in enRessaisie) continue
            val demandee = travaux[liste.id]?.isActive == true
            lancer(liste.id).attendre(lie && !demandee)
        }
    }

    suspend fun delaiHeures(): Int {
        val choisi = donnees.reglage(DELAI_LISTES)?.toIntOrNull()
        return DELAIS_HEURES.firstOrNull { it == choisi } ?: DELAI_DEPART
    }

    /** Passe au délai suivant et le rend. */
    suspend fun changerDelai(): Int {
        val suivant = DELAIS_HEURES[(DELAIS_HEURES.indexOf(delaiHeures()) + 1) % DELAIS_HEURES.size]
        donnees.regler(DELAI_LISTES, suivant.toString())
        return suivant
    }
}

/** Attend la fin. [lie] : une annulation de l'attente annule aussi ce travail. */
internal suspend fun Job.attendre(lie: Boolean) =
    try {
        join()
    } catch (e: CancellationException) {
        if (lie) cancel()
        throw e
    }
