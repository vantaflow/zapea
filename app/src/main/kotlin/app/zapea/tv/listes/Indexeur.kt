package app.zapea.tv.listes

import android.database.SQLException
import android.os.SystemClock
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.HEURE_MS
import app.zapea.coeur.listes.Sorte
import app.zapea.tv.donnees.AvancementIndex
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.INDEX_DEPUIS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Une catégorie lue depuis moins d'un jour n'est pas redemandée. */
private const val FRAICHE_MS = 24 * HEURE_MS

/** Pause après chaque catégorie, aussi longue que sa lecture : le fournisseur ne voit jamais une rafale. */
private const val PAUSE_MIN_MS = 500L
private const val PAUSE_MAX_MS = 5_000L

/** Attente après une demande de la personne, qui passe devant. */
private const val APRES_PERSONNE_MS = 5_000L
private const val ECHECS_MAX = 3

/** Bien moins que les 999 valeurs permises par requête sur les anciens Android. */
private const val SAUTEES_MAX = 500

/** Textes lus en un passage. Au-delà, le fournisseur envoie autre chose qu'un catalogue. */
private const val CARACTERES_MAX = 64_000_000L
private const val PANNE = "Recherche : écriture refusée"

/** Place libre à avoir pour commencer, puis à laisser aux autres applications. */
const val INDEX_LIBRE_DEPART = 300_000_000L
private const val LIBRE_MIN = 200_000_000L

enum class Marche {
    ARRETEE,
    EN_COURS,

    /** Une vidéo est ouverte, l'application est derrière une autre, ou l'attente qui suit n'est pas finie. */
    EN_PAUSE,
    HORS_LIGNE,
}

/**
 * Recherche complète, à dire à l'écran. [connues] : catégories déjà lues un jour ; [faites] : lues dans le passage en
 * cours. [titres] : tout ce qui se cherche. [sautees] : illisibles dans ce passage.
 */
data class EtatIndex(
    val categories: Int = 0,
    val connues: Int = 0,
    val faites: Int = 0,
    val titres: Int = 0,
    /** Date de la catégorie lue il y a le plus longtemps. */
    val date: Long? = null,
    val sautees: Int = 0,
    val marche: Marche = Marche.ARRETEE,
    /** Ce qui a arrêté la préparation. [CauseEchec.ENREGISTREMENT] : plus assez de place. */
    val cause: CauseEchec? = null,
    /** Arrêtée avant la fin depuis l'ouverture de l'application, par la personne ou par [cause]. */
    val interrompue: Boolean = false,
) {
    /** Vrai si tout ce que les comptes actifs proposent peut se chercher. */
    val complet: Boolean get() = categories in 1..connues
}

/**
 * Prépare la recherche dans tout le catalogue, à la demande de la personne : une catégorie après l'autre, seulement
 * application devant et sans aucune vidéo ouverte. Un passage interrompu reprend où il en était, même après une
 * fermeture de l'application.
 */
class Indexeur(
    private val donnees: Donnees,
    private val catalogues: Catalogues,
    /** Vrai tant qu'une vidéo est ouverte. */
    private val occupe: Flow<Boolean>,
    private val enLigne: StateFlow<Boolean>,
    /** Place libre sur l'appareil, en octets. */
    private val libre: () -> Long,
    private val portee: CoroutineScope,
    private val noter: (String, Throwable?) -> Unit,
    /** Plus long que la plus longue attente entre deux essais d'une vidéo. */
    private val reposMs: Long = 10_000,
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    private val lu = MutableStateFlow(EtatIndex())
    private val voulue = MutableStateFlow(false)
    private val visible = MutableStateFlow(false)

    /** Catégories illisibles, redemandées au passage suivant seulement. */
    private val sautees = MutableStateFlow(emptySet<Long>())
    private var caracteres = 0L
    private var debutMs = 0L

    /** La personne vient de redemander : les listes de catégories en échec sont relues tout de suite. */
    private var forcer = false

    /** Une vidéo vient d'être ouverte : elle peut se rouvrir dans un instant. */
    @Volatile
    private var reposer = false

    val etat: StateFlow<EtatIndex> = lu

    /** À appeler une fois, au départ de l'application. Reprend un passage laissé en route. */
    fun demarrer() {
        debutMs = SystemClock.elapsedRealtime()
        portee.launch {
            try {
                donnees.repertoire.rattraper()
                // Jamais remise à faux ici : la personne a pu la demander entre-temps.
                if (donnees.reglage(INDEX_DEPUIS) != null) voulue.value = true
                relire()
            } catch (e: SQLException) {
                // Mémoire pleine : la personne pourra toujours la relancer.
                noter(PANNE, e)
            }
            val marches = combine(voulue, visible, enLigne, occupe) { a, b, c, d -> marche(a, b, c, d) }
            marches.distinctUntilChanged().collectLatest { suivre(it) }
        }
    }

    /** Vrai quand l'application est à l'écran, faux dès qu'elle passe derrière une autre. */
    fun devant(oui: Boolean) {
        visible.value = oui
    }

    /**
     * « Préparer », « Reprendre » ou « Mettre à jour ». Ce qui a moins d'un jour n'est pas redemandé, sauf si tout l'a
     * déjà été. Sans la place voulue, rien ne commence et l'état en dit la cause.
     */
    suspend fun preparer() {
        if (voulue.value) return
        if (libre() < INDEX_LIBRE_DEPART) return dire(CauseEchec.ENREGISTREMENT, interrompue = false)
        val maintenant = horloge()
        val hier = maintenant - FRAICHE_MS
        val fraiches = donnees.repertoire.avancement(hier).run { categories > 0 && faites == categories }
        sautees.value = emptySet()
        caracteres = 0
        debutMs = SystemClock.elapsedRealtime()
        // Une liste de catégories en échec attendrait sinon jusqu'au lendemain.
        forcer = causeDesListes() != null
        donnees.regler(INDEX_DEPUIS, "${if (fraiches) maintenant else hier}")
        dire(null, interrompue = false)
        relire()
        voulue.value = true
    }

    /** Ce qui est fait reste fait, et se cherche. Rien ne repart seul. */
    suspend fun arreter() = cesser(null)

    /** À appeler quand l'écran s'ouvre, et quand le catalogue change. */
    suspend fun relire() {
        val avancement = donnees.repertoire.avancement(debutDuPassage() ?: (horloge() - FRAICHE_MS))
        lu.update { it.avec(avancement, sautees.value.size) }
    }

    /** Début du passage en cours. Une date dans le futur vient d'une horloge remise à l'heure : il ne finirait pas. */
    private suspend fun debutDuPassage(): Long? =
        donnees.reglage(INDEX_DEPUIS)?.let { minOf(it.toLongOrNull() ?: 0, horloge()) }

    private fun marche(
        voulue: Boolean,
        visible: Boolean,
        enLigne: Boolean,
        occupe: Boolean,
    ): Marche {
        if (occupe) reposer = true
        return when {
            !voulue -> Marche.ARRETEE
            !visible || occupe -> Marche.EN_PAUSE
            !enLigne -> Marche.HORS_LIGNE
            else -> Marche.EN_COURS
        }
    }

    /** Annulée dès que la marche change : une vidéo qui s'ouvre ferme la connexion en route. */
    private suspend fun suivre(marche: Marche) {
        if (marche == Marche.EN_COURS && reposer) {
            lu.update { it.copy(marche = Marche.EN_PAUSE) }
            delay(reposMs)
            reposer = false
        }
        lu.update { it.copy(marche = marche) }
        if (marche != Marche.EN_COURS) return
        try {
            if (categoriesConnues()) avancer()
        } catch (e: SQLException) {
            noter(PANNE, e)
            cesser(CauseEchec.ENREGISTREMENT)
        }
    }

    /** Relit les listes de catégories, si elles sont échues. Faux si la préparation s'est arrêtée là. */
    private suspend fun categoriesConnues(): Boolean {
        repeat(ECHECS_MAX) { essai ->
            if (essai > 0) delay(APRES_PERSONNE_MS)
            catalogues.rafraichir(forcer)
            forcer = false
            relire()
            val cause = causeDesListes()
            if (cause !in REFUS && lu.value.categories > 0) return true
            // Sans cause, la personne est passée devant : le prochain essai la lira.
            if (cause != null && cause != CauseEchec.HORS_LIGNE) {
                cesser(cause)
                return false
            }
        }
        cesser(causeDesListes() ?: CauseEchec.VIDE)
        return false
    }

    private suspend fun avancer() {
        var echecs = 0
        while (true) {
            // Relu à chaque tour : une restauration l'efface, et ces catégories ne sont alors plus les bonnes.
            val depuis = debutDuPassage() ?: return cesser(null)
            if (libre() < LIBRE_MIN) return cesser(CauseEchec.ENREGISTREMENT)
            val ligne = donnees.repertoire.suivante(depuis, sautees.value) ?: return finir()
            val debut = SystemClock.elapsedRealtime()
            when (val bilan = catalogues.repertorier(ligne)) {
                is BilanIndex.Faite -> {
                    echecs = 0
                    caracteres += bilan.caracteres
                    if (caracteres > CARACTERES_MAX) return cesser(CauseEchec.TROP_GROS)
                }
                BilanIndex.Cedee -> {
                    delay(APRES_PERSONNE_MS)
                    continue
                }
                is BilanIndex.Echec -> {
                    // Le réseau vient de tomber : ce n'est pas la faute de cette catégorie.
                    if (bilan.raison == CauseEchec.HORS_LIGNE) {
                        delay(PAUSE_MAX_MS)
                        continue
                    }
                    echecs++
                    sautees.update { it + ligne.id }
                    val trop = echecs >= ECHECS_MAX || sautees.value.size >= SAUTEES_MAX
                    if (bilan.net || trop) return cesser(bilan.raison)
                }
            }
            relire()
            delay((SystemClock.elapsedRealtime() - debut).coerceIn(PAUSE_MIN_MS, PAUSE_MAX_MS))
        }
    }

    private suspend fun causeDesListes(): CauseEchec? = Sorte.entries.firstNotNullOfOrNull { donnees.films.cause(it) }

    /** Plus rien à lire. Des nombres seulement au journal. */
    private suspend fun finir() {
        relire()
        val secondes = (SystemClock.elapsedRealtime() - debutMs) / 1_000
        noter("Recherche : ${lu.value.connues} catégories, ${lu.value.titres} titres, $secondes s", null)
        cesser(null, finie = true)
    }

    /** Jusqu'à ce que la personne redemande : après un refus, insister ferait bloquer le compte. */
    private suspend fun cesser(
        cause: CauseEchec?,
        finie: Boolean = false,
    ) {
        withContext(NonCancellable) {
            dire(cause, interrompue = !finie)
            try {
                donnees.regler(INDEX_DEPUIS, null)
                relire()
            } catch (e: SQLException) {
                noter(PANNE, e)
            }
            // En dernier : ce changement annule la boucle qui appelle.
            voulue.value = false
        }
    }

    private fun dire(
        cause: CauseEchec?,
        interrompue: Boolean,
    ) = lu.update { it.copy(cause = cause, interrompue = interrompue) }
}

private val REFUS = setOf(CauseEchec.REFUSE, CauseEchec.EXPIRE, CauseEchec.A_RESSAISIR, CauseEchec.CERTIFICAT)

private fun EtatIndex.avec(
    avancement: AvancementIndex,
    sautees: Int,
) = copy(
    categories = avancement.categories,
    connues = avancement.connues,
    faites = avancement.faites,
    titres = avancement.titres,
    date = avancement.ancienne,
    sautees = sautees,
)
