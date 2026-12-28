package app.zapea.tv.listes

import android.database.SQLException
import android.os.SystemClock
import app.zapea.coeur.guide.Connues
import app.zapea.coeur.guide.LecteurXmltv
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.estEchue
import app.zapea.tv.donnees.CoffreIndisponible
import app.zapea.tv.donnees.DELAI_GUIDE_MS
import app.zapea.tv.donnees.Donnees
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private const val PLACE_MAX = 150_000_000L
private const val PART_DU_LIBRE = 3
private const val DEBIT_PENDANT_VIDEO = 1_000_000L
private const val PAUSE_MS = 100L
private const val PAUSES_MAX = 150

/** Ce que fait la vidéo : beaucoup de comptes n'acceptent qu'une connexion, et le guide passe après. */
enum class Occupation { LIBRE, OUVERTURE, IMAGE, REFUSEE }

sealed interface BilanGuides {
    data class Reussi(
        val programmes: Int,
        val ignores: Int,
    ) : BilanGuides

    data class Echec(
        val raison: CauseEchec,
    ) : BilanGuides
}

/** Charge les guides, un seul à la fois, en laissant la priorité à la vidéo. */
class Guides(
    private val donnees: Donnees,
    private val telechargement: Telechargement,
    private val noter: (String, Throwable?) -> Unit,
    private val enLigne: () -> Boolean,
    private val portee: CoroutineScope,
    /** Place libre sur l'appareil, en octets. */
    private val libre: () -> Long,
    private val attenteMs: Long = 10_000,
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    private val travaux = ConcurrentHashMap<Long, Job>()
    private val interrompus = ConcurrentHashMap.newKeySet<Long>()
    private val lus = MutableStateFlow(emptyMap<Long, Int>())
    private val video = MutableStateFlow(Occupation.LIBRE)
    private val unSeulRattrapage = Mutex()
    private val arrets = AtomicInteger()
    private val unSeulChargement = Mutex()

    /** Nombre de programmes gardés jusqu'ici, pour chaque guide en cours de chargement. */
    val enCours: StateFlow<Map<Long, Int>> = lus

    fun lecture(occupation: Occupation) {
        video.value = occupation
        if (occupation == Occupation.REFUSEE) {
            // Notre connexion est peut-être celle de trop : elle est rendue avant le nouvel essai de la vidéo.
            travaux.forEach { (guide, travail) ->
                interrompus += guide
                travail.cancel()
            }
        } else if (occupation == Occupation.LIBRE) {
            interrompus.toList().forEach { if (interrompus.remove(it)) lancer(it) }
        }
    }

    /** Suit les listes tant que l'application vit : une liste ajoutée ou mise à jour fait charger son guide. */
    fun demarrer() {
        portee.launch {
            donnees.changements.collectLatest {
                delay(attenteMs)
                rattraper()
            }
        }
    }

    @Synchronized
    fun lancer(guide: Long): Job {
        travaux[guide]?.takeIf { it.isActive }?.let { return it }
        lus.update { it + (guide to 0) }
        val travail =
            portee.launch(start = CoroutineStart.LAZY) {
                // Un seul à la fois, avant même d'ouvrir une connexion.
                unSeulChargement.withLock { charger(guide) { n -> lus.update { it + (guide to n) } } }
            }
        travaux[guide] = travail
        travail.invokeOnCompletion { if (travaux.remove(guide, travail)) lus.update { it - guide } }
        travail.start()
        return travail
    }

    suspend fun annuler(guide: Long) {
        interrompus -= guide
        travaux[guide]?.cancelAndJoin()
    }

    /** La liste va être supprimée, désactivée ou changer de compte : ses connexions s'arrêtent d'abord. */
    suspend fun annulerListe(liste: Long) {
        // Le rattrapage passerait sinon au guide suivant de la même liste. Le prochain changement le relance.
        arrets.incrementAndGet()
        donnees.guides.deListe(liste).forEach { annuler(it) }
    }

    /** Arrête aussi le rattrapage en cours. */
    suspend fun arreterTout() {
        arrets.incrementAndGet()
        interrompus.clear()
        travaux.keys.toList().forEach { annuler(it) }
    }

    /** La liste a changé d'adresse ou d'identifiants : son guide est repris sans attendre. */
    suspend fun reprendre(liste: Long) {
        annulerListe(liste)
        donnees.guides.perimer(liste)
        portee.launch { rattraper() }
    }

    /** Nul si l'appareil n'a pas pu garder l'adresse. */
    suspend fun ajouter(adresse: String): Long? =
        try {
            donnees.guides.ajouter(adresse)
        } catch (_: CoffreIndisponible) {
            null
        } catch (_: SQLException) {
            null
        }

    suspend fun retirer(guide: Long) {
        annuler(guide)
        donnees.guides.retirer(guide)
    }

    /** Charge, un par un, les guides de plus de 24 heures. Une chaîne qui s'ouvre passe d'abord. */
    suspend fun rattraper(lie: Boolean = false) =
        unSeulRattrapage.withLock {
            val depart = arrets.get()
            // Sans les chaînes, un guide paraîtrait vide et ne serait repris que le lendemain.
            val vides = donnees.listes().filter { it.prete && it.active && it.historique.importee == null }
            val attendues = vides.map { it.id }.toSet()
            val uneArrive = vides.any { !it.aRessaisir && it.historique.echec == null }
            val echus =
                donnees.guides
                    .suivis()
                    .filter { if (it.liste == null) !uneArrive else it.liste !in attendues }
                    .filter { estEchue(horloge(), it.historique, DELAI_GUIDE_MS) }
            for (guide in echus) {
                video.first { v -> v == Occupation.LIBRE || v == Occupation.IMAGE }
                if (arrets.get() != depart) break
                val demande = travaux[guide.id]?.isActive == true
                lancer(guide.id).attendre(lie && !demande)
            }
        }

    private suspend fun charger(
        guide: Long,
        avancement: (Int) -> Unit,
    ): BilanGuides {
        // Noté d'avance : même un arrêt brutal fait attendre avant de recommencer.
        donnees.guides.noterEchec(guide, CauseEchec.COUPEE)
        val bilan =
            bilan("Guide") {
                val source = donnees.guides.source(guide) ?: throw EchecLecture(CauseEchec.A_RESSAISIR)
                val connues = connues(source.liste)
                // Une part égale pour chacun : le premier chargé prendrait sinon la place de tous les autres.
                val nombre = maxOf(1, donnees.guides.suivis().size)
                val place = minOf(PLACE_MAX / nombre, libre() / PART_DU_LIBRE)
                telechargement.lire(source.adresse, source.origine) { recu ->
                    val lecteur = LecteurXmltv(FluxPoli(recu.flux), connues)
                    val gardes =
                        donnees.guides.importer(guide, place, lecteur.programmes(), lecteur::bilan, avancement)
                    BilanGuides.Reussi(gardes, lecteur.bilan().ignores)
                }
            }
        if (bilan is BilanGuides.Echec) donnees.guides.noterEchec(guide, bilan.raison)
        return bilan
    }

    /** Lit tout le guide sans rien enregistrer. */
    suspend fun tester(adresse: String): BilanGuides =
        bilan("Essai du guide") {
            val connues = connues(null)
            telechargement.lire(adresse) { recu ->
                val lecteur = LecteurXmltv(FluxPoli(recu.flux), connues)
                val nombre = lecteur.programmes().count()
                if (nombre == 0) throw EchecLecture(CauseEchec.VIDE)
                BilanGuides.Reussi(nombre, lecteur.bilan().ignores)
            }
        }

    private suspend fun connues(liste: Long?): Connues = Connues(donnees.guides.connues(liste), horloge())

    private suspend fun bilan(
        quoi: String,
        action: suspend () -> BilanGuides.Reussi,
    ): BilanGuides {
        val debut = SystemClock.elapsedRealtime()
        return try {
            action().also {
                val secondes = (SystemClock.elapsedRealtime() - debut) / 1_000
                noter("$quoi : ${it.programmes} programmes, ${it.ignores} ignorés, $secondes s", null)
            }
        } catch (e: IOException) {
            echec(quoi, e)
        } catch (e: SQLException) {
            echec(quoi, e)
        } catch (e: CoffreIndisponible) {
            echec(quoi, e)
        } catch (e: IllegalStateException) {
            echec(quoi, e)
        }
    }

    private suspend fun echec(
        quoi: String,
        erreur: Exception,
    ): BilanGuides {
        val raison = causeDe(erreur, enLigne)
        noter("$quoi : échec $raison", erreur.takeIf { it !is EchecLecture })
        return BilanGuides.Echec(raison)
    }

    /** Ralentit pendant une vidéo, et s'arrête un moment quand une chaîne s'ouvre. */
    private inner class FluxPoli(
        flux: InputStream,
    ) : FilterInputStream(flux) {
        private var debut = SystemClock.elapsedRealtime()
        private var recus = 0L

        override fun read(): Int {
            val un = ByteArray(1)
            return if (read(un, 0, 1) < 0) -1 else un[0].toInt() and 0xff
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            var pauses = 0
            while (video.value == Occupation.OUVERTURE && pauses++ < PAUSES_MAX) Thread.sleep(PAUSE_MS)
            if (video.value == Occupation.IMAGE) {
                val attendu = recus * 1_000 / DEBIT_PENDANT_VIDEO
                val avance = attendu - (SystemClock.elapsedRealtime() - debut)
                if (avance > 0) Thread.sleep(minOf(avance, 1_000))
            } else {
                debut = SystemClock.elapsedRealtime()
                recus = 0
            }
            return super.read(b, off, len).also { recus += maxOf(it, 0) }
        }
    }
}
