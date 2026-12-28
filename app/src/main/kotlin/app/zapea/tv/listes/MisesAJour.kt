package app.zapea.tv.listes

import android.database.SQLException
import app.zapea.coeur.listes.HEURE_MS
import app.zapea.coeur.listes.estEchue
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.CoffreIndisponible
import app.zapea.tv.donnees.Donnees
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

private const val DELAI = "delai_listes"
private const val DELAI_DEPART = 24
private val DELAIS_HEURES = listOf(6, 12, 24, 72)

/** Met les listes à jour, une seule fois à la fois chacune, même si l'écran se ferme. */
class MisesAJour(
    private val donnees: Donnees,
    private val importateur: Importateur,
    private val portee: CoroutineScope,
    private val guides: Guides? = null,
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    private val travaux = ConcurrentHashMap<Long, Job>()

    /** Listes dont les identifiants changent : le rattrapage ne doit pas les relancer avec les anciens. */
    private val enRessaisie = ConcurrentHashMap.newKeySet<Long>()

    private val lues = MutableStateFlow(emptyMap<Long, Int>())

    /** Nombre de chaînes déjà lues, pour chaque liste en cours de mise à jour. */
    val enCours: StateFlow<Map<Long, Int>> = lues

    @Synchronized
    fun lancer(
        liste: Long,
        fichier: (() -> InputStream)? = null,
    ): Job {
        travaux[liste]?.takeIf { it.isActive }?.let { return it }
        lues.update { it + (liste to 0) }
        val travail =
            portee.launch(start = CoroutineStart.LAZY) {
                importateur.importer(liste, fichier) { n -> lues.update { it + (liste to n) } }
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

    suspend fun arreterTout() = travaux.keys.toList().forEach { annuler(it) }

    /** Nouveaux identifiants, puis mise à jour tout de suite. Faux si l'appareil n'a pas pu les garder. */
    suspend fun ressaisir(
        liste: Long,
        acces: Acces,
        fichier: (() -> InputStream)? = null,
    ): Boolean {
        enRessaisie += liste
        try {
            annuler(liste)
            guides?.annulerListe(liste)
            donnees.remplacerAcces(liste, acces)
            donnees.guides.perimer(liste)
            lancer(liste, fichier)
            return true
        } catch (_: CoffreIndisponible) {
            return false
        } catch (_: SQLException) {
            return false
        } finally {
            enRessaisie -= liste
        }
    }

    /** Faux sans [accord] tant qu'un verrou existe : supprimer puis rajouter une liste ne doit pas les effacer. */
    suspend fun supprimer(
        liste: Long,
        accord: Accord? = null,
    ): Boolean {
        if (accord == null && donnees.nombreVerrous() > 0) return false
        annuler(liste)
        guides?.annulerListe(liste)
        donnees.supprimer(liste)
        return true
    }

    /** Met à jour, une par une, les listes dont le délai est écoulé. */
    suspend fun rattraper() {
        val delai = delaiHeures() * HEURE_MS
        donnees
            .listes()
            .filter { it.active && it.prete && !it.aRessaisir && it.type != TypeListe.FICHIER }
            .filter { estEchue(horloge(), it.historique, delai) }
            .forEach { if (it.id !in enRessaisie) lancer(it.id).join() }
    }

    suspend fun delaiHeures(): Int {
        val choisi = donnees.reglage(DELAI)?.toIntOrNull()
        return DELAIS_HEURES.firstOrNull { it == choisi } ?: DELAI_DEPART
    }

    /** Passe au délai suivant et le rend. */
    suspend fun changerDelai(): Int {
        val suivant = DELAIS_HEURES[(DELAIS_HEURES.indexOf(delaiHeures()) + 1) % DELAIS_HEURES.size]
        donnees.regler(DELAI, suivant.toString())
        return suivant
    }
}
