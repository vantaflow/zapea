package app.zapea.tv.donnees

import android.database.SQLException
import app.zapea.coeur.guide.BilanGuide
import app.zapea.coeur.guide.Canal
import app.zapea.coeur.guide.Fiche
import app.zapea.coeur.guide.Periode
import app.zapea.coeur.guide.Plafond
import app.zapea.coeur.guide.Programme
import app.zapea.coeur.guide.ProgrammeDetaille
import app.zapea.coeur.guide.ProgrammeLu
import app.zapea.coeur.guide.Recherche
import app.zapea.coeur.guide.ficheDe
import app.zapea.coeur.guide.ordonner
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.Historique
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Âge à partir duquel un guide est repris. */
internal const val DELAI_GUIDE_MS = 24 * 3_600_000L
internal const val ADRESSE_GUIDE = "guide-ajoute"
private const val PAR_LISTE_MAX = 5
private const val LOT_PROGRAMMES = 500
private const val LOT_LIGNES = 5_000L
private const val LOT_NUMEROS = 5
private const val PLACES_MAX = 3_000
private const val LOT_TROUVES = 100

data class GuideSuivi(
    val id: Long,
    /** Nulle : ajouté par l'utilisateur. */
    val liste: Long?,
    val historique: Historique,
    val programmes: Int,
    val ignores: Int,
    val octets: Long,
)

/** [chaine] est toujours libre. */
class Trouve(
    val chaine: Chaine,
    val programme: Programme,
)

/** [partiel] : il y en avait trop pour tout regarder. */
class Trouvailles(
    val lus: List<Trouve>,
    val partiel: Boolean,
)

/** Où prendre un guide. [origine] : adresse de la liste qui l'annonce, ou nulle si rien ne la limite. */
class SourceAdresse(
    val adresse: String,
    val origine: String?,
    val liste: Long?,
)

/** Guides et programmes gardés sur la box. */
class DonneesGuide internal constructor(
    private val requetes: RequetesGuide,
    private val coffre: Coffre,
    private val donnees: Donnees,
    private val horloge: () -> Long,
) {
    private val unSeul = Mutex()
    private val ecritures = MutableStateFlow(0)

    /** Change à chaque guide chargé, ajouté ou retiré. */
    val changements: StateFlow<Int> = ecritures

    /** Guides des listes actives et guides ajoutés. Suit d'abord ce que les listes annoncent maintenant. */
    suspend fun suivis(): List<GuideSuivi> {
        val listes = donnees.listes().filter { it.prete }
        // Identifiants illisibles un moment : on ne sait pas ce que la liste annonce, rien n'est retiré.
        for (liste in listes.filterNot { it.aRessaisir }) {
            val adresses = donnees.guide(liste.id)?.adresses
            val annonces = adresses.orEmpty().take(PAR_LISTE_MAX)
            annonces.indices.forEach { requetes.ajouter(LigneGuide(0, liste.id, it, null)) }
            val enTrop = requetes.guides().filter { it.liste == liste.id && it.rang >= annonces.size }
            enTrop.forEach { requetes.retirer(it.id) }
        }
        val actives = listes.filter { it.active }.map { it.id }.toSet()
        return requetes.guides().filter { it.liste == null || it.liste in actives }.map { it.enGuide() }
    }

    suspend fun ajouter(adresse: String): Long =
        withContext(Dispatchers.IO) {
            val secret = coffre.ecrire().chiffrer(ADRESSE_GUIDE, adresse)
            requetes.ajouter(LigneGuide(0, null, 0, secret)).also { signaler() }
        }

    suspend fun retirer(guide: Long) {
        requetes.retirer(guide)
        signaler()
        nettoyer()
    }

    suspend fun source(guide: Long): SourceAdresse? =
        withContext(Dispatchers.IO) {
            val ligne = requetes.guide(guide)
            when {
                ligne == null -> null
                ligne.adresse != null -> {
                    val adresse = coffre.lire()?.dechiffrer(ADRESSE_GUIDE, ligne.adresse)
                    adresse?.let { SourceAdresse(it, null, null) }
                }
                ligne.liste != null -> {
                    val adresse = donnees.guide(ligne.liste)?.adresses?.getOrNull(ligne.rang)
                    val connue = donnees.acces(ligne.liste) != null
                    val origine = donnees.origine(ligne.liste)
                    adresse?.takeIf { connue }?.let { SourceAdresse(it, origine, ligne.liste) }
                }
                else -> null
            }
        }

    suspend fun connues(liste: Long?): Map<String, Int> = requetes.connues(liste).associate { it.cle to it.jours }

    suspend fun noterEchec(
        guide: Long,
        raison: CauseEchec,
    ) {
        try {
            requetes.noterEchec(guide, horloge(), raison)
        } catch (_: SQLException) {
            // Mémoire pleine : l'échec est déjà rendu à l'appelant.
        }
        signaler()
    }

    /**
     * Charge par petits lots à côté de l'ancien guide, puis bascule d'un coup. Erreur, annulation, guide vide
     * ou coupé : l'ancien reste. Rend le nombre de programmes gardés.
     */
    suspend fun importer(
        guide: Long,
        plafond: Long,
        programmes: Sequence<ProgrammeLu>,
        bilan: () -> BilanGuide,
        avancement: (Int) -> Unit = {},
    ): Int =
        withContext(Dispatchers.IO) {
            unSeul.withLock {
                val ligne = checkNotNull(requetes.guide(guide)) { "guide absent" }
                effacerLesRestes()
                try {
                    val place = Plafond(plafond, horloge())
                    val nombre = ecrire(ligne, place, programmes, avancement)
                    val lu = bilan()
                    if (nombre == 0) throw EchecLecture(CauseEchec.VIDE)
                    if (!lu.complet && ligne.generation > 0) throw EchecLecture(CauseEchec.COUPEE)
                    val suite = ligne.generation + 1
                    val faite = requetes.montrer(guide, suite, horloge(), nombre, lu.ignores, place.occupes)
                    check(faite == 1) { "guide retiré" }
                    signaler()
                    nombre
                } finally {
                    withContext(NonCancellable) { effacerLesRestes() }
                }
            }
        }

    private suspend fun ecrire(
        ligne: LigneGuide,
        plafond: Plafond,
        programmes: Sequence<ProgrammeLu>,
        avancement: (Int) -> Unit,
    ): Int {
        val premier = requetes.dernierProgramme() + 1
        val numeros = mutableMapOf<Canal, Long>()
        var prochain = requetes.dernierNumero() + 1
        val lot = mutableListOf<LigneProgramme>()
        var nombre = 0

        suspend fun vider() {
            currentCoroutineContext().ensureActive()
            requetes.ajouterProgrammes(lot)
            nombre += lot.size
            avancement(nombre)
            lot.clear()
        }
        for (lu in programmes) {
            if (!plafond.accepte(lu)) continue
            val purge = plafond.compter(lu)
            if (lu.canal !in numeros) {
                numeros[lu.canal] = prochain
                requetes.ajouterCanaux(lu.canal.cles.map { LigneCanal(ligne.id, ligne.generation + 1, it, prochain) })
                prochain++
            }
            lot += LigneProgramme(0, numeros.getValue(lu.canal), lu.debut, lu.fin, lu.titre, lu.resume)
            if (lot.size >= LOT_PROGRAMMES || purge != null) vider()
            if (purge != null) purger(premier, purge)
        }
        if (lot.isNotEmpty()) vider()
        // Les jours lointains retirés en route et les doublons ne comptent pas.
        return requetes.compterDepuis(premier)
    }

    private suspend fun purger(
        premier: Long,
        gardee: Periode,
    ) {
        val dernier = requetes.dernierProgramme()
        for (de in premier..dernier step LOT_LIGNES) {
            requetes.purger(de, de + LOT_LIGNES - 1, gardee.debut, gardee.fin)
        }
    }

    suspend fun deListe(liste: Long): List<Long> = requetes.deListe(liste)

    suspend fun perimer(liste: Long) {
        requetes.perimer(liste, DELAI_GUIDE_MS)
        signaler()
    }

    internal suspend fun perimerAjoutes() {
        requetes.perimerAjoutes(DELAI_GUIDE_MS)
        signaler()
    }

    /** Après la suppression d'une liste ou d'un guide. N'attend pas un chargement en cours : il nettoiera lui-même. */
    internal suspend fun nettoyer() {
        withContext(Dispatchers.IO + NonCancellable) {
            if (unSeul.tryLock()) {
                try {
                    effacerLesRestes()
                } finally {
                    unSeul.unlock()
                }
            }
        }
    }

    private suspend fun effacerLesRestes() {
        try {
            requetes.oublierCanaux()
            requetes.orphelins().chunked(LOT_NUMEROS).forEach { requetes.effacerProgrammes(it) }
        } catch (_: SQLException) {
            // Le prochain chargement nettoiera.
        }
    }

    /** Programmes réellement gardés, visibles ou non. */
    suspend fun compter(): Int = requetes.compter()

    /** Programmes de chaque chaîne qui touchent la période. Rien pour une chaîne masquée ou verrouillée. */
    suspend fun programmes(
        chaines: List<Long>,
        de: Long,
        a: Long,
    ): Map<Long, List<Programme>> =
        requetes.grille(chaines, de, a).groupBy { it.chaine }.mapValues { (_, lignes) ->
            lignes.filter { it.guide == lignes.first().guide }.map { Programme(it.debut, it.fin, it.titre) }
        }

    /** Ce qui passe à [instant] sur chaque chaîne ; absent : rien de communiqué, ou chaîne verrouillée. */
    suspend fun enCours(
        chaines: List<Long>,
        instant: Long,
    ): Map<Long, Programme> {
        val passent = programmes(chaines, instant, instant + 1)
        // Programmes qui se chevauchent : le dernier commencé, comme dans la fiche.
        return passent.mapValues { (_, lus) -> lus.maxBy { it.debut } }
    }

    /** Programmes dont le titre contient les mots cherchés, les plus proches de [maintenant] d'abord. */
    suspend fun chercher(
        recherche: Recherche,
        maintenant: Long,
    ): Trouvailles {
        val precises = trouver(recherche.demandes, maintenant)
        // Jugé sur ce qui se montre, et non sur les places : un programme verrouillé se devinerait.
        val large = recherche.repli.takeIf { precises.lus.isEmpty() && it.isNotEmpty() }
        return if (large == null) precises else trouver(large, maintenant)
    }

    private suspend fun trouver(
        demandes: List<String>,
        maintenant: Long,
    ): Trouvailles {
        val places = demandes.flatMap { requetes.places(it, PLACES_MAX) }.distinctBy { it.id }
        val lus = mutableListOf<Trouve>()
        val dits = mutableSetOf<Triple<Long, Long, String>>()
        for (lot in ordonner(places, maintenant).chunked(LOT_TROUVES)) {
            val parProgramme = requetes.trouvees(lot.map { it.id }).associateBy { it.programme }
            // Dix variantes d'une chaîne donnent une seule ligne : la première libre.
            lot.mapNotNull { parProgramme[it.id] }.forEach { ligne ->
                // Deux guides peuvent annoncer la même chose.
                val neuf = dits.add(Triple(ligne.chaine.id, ligne.debut, ligne.titre))
                if (neuf) lus += Trouve(ligne.chaine, Programme(ligne.debut, ligne.fin, ligne.titre))
            }
            if (lus.size >= RESULTATS_MAX) break
        }
        return Trouvailles(lus.take(RESULTATS_MAX), places.size >= PLACES_MAX)
    }

    /** Vide pour une chaîne masquée, ou verrouillée sans [accord]. */
    suspend fun fiche(
        chaine: Long,
        instant: Long,
        accord: Accord? = null,
    ): Fiche {
        val lignes = requetes.fiche(chaine, instant, accord != null)
        val siennes = lignes.filter { it.guide == lignes.first().guide }
        return ficheDe(siennes.map { ProgrammeDetaille(Programme(it.debut, it.fin, it.titre), it.resume) }, instant)
    }

    private fun signaler() = ecritures.update { it + 1 }

    private fun LigneGuide.enGuide() =
        GuideSuivi(id, liste, Historique(importe, tentative, echec), programmes, ignores, octets)
}
