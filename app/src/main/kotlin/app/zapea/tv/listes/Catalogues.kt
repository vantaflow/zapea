package app.zapea.tv.listes

import android.database.SQLException
import android.os.SystemClock
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.CompteXtream
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.FicheFilm
import app.zapea.coeur.listes.FicheSerie
import app.zapea.coeur.listes.HEURE_MS
import app.zapea.coeur.listes.Historique
import app.zapea.coeur.listes.LecteurTitres
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.estEchue
import app.zapea.coeur.listes.lireFicheFilm
import app.zapea.coeur.listes.lireFicheSerie
import app.zapea.coeur.listes.lireGroupes
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.CoffreIndisponible
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.LigneCategorie
import app.zapea.tv.donnees.Liste
import app.zapea.tv.donnees.Titre
import app.zapea.tv.donnees.Video
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** Âge à partir duquel une catégorie est reprise à son ouverture. */
private const val DELAI_CATALOGUE_MS = 24 * HEURE_MS
private const val CEDER_MS = 2_000L

sealed interface BilanFiche {
    class Film(
        val fiche: FicheFilm,
    ) : BilanFiche

    class Serie(
        val fiche: FicheSerie,
    ) : BilanFiche

    /** Rien n'a été demandé au fournisseur. */
    data object Verrouillee : BilanFiche

    data class Echec(
        val raison: CauseEchec,
    ) : BilanFiche
}

/**
 * Films et séries des comptes Xtream, demandés une catégorie à la fois, à son ouverture. Ne lève jamais d'erreur :
 * tout échec est noté avec sa cause, et ce qui était gardé reste.
 */
class Catalogues(
    private val donnees: Donnees,
    private val telechargement: Telechargement,
    private val noter: (String, Throwable?) -> Unit,
    private val enLigne: () -> Boolean,
    private val portee: CoroutineScope,
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    private val films = donnees.films
    private val lus = MutableStateFlow(emptyMap<Long, Int>())

    /** Beaucoup de comptes n'acceptent qu'une connexion : la précédente est rendue avant d'ouvrir la suivante. */
    private val uneSeule = Mutex()

    private val uneEcriture = Mutex()

    /** Demandes en route ou en attente, avec leur liste. */
    private val demandes = mutableMapOf<Job, Long>()

    /** Listes en train de changer : rien ne s'y lit. */
    private val fermees = mutableSetOf<Long>()
    private var travail: Job? = null
    private var ouverte = 0L
    private var forcee = false

    /** Change à chaque arrêt : ce qui se faisait en plusieurs demandes ne continue pas. */
    @Volatile
    private var arrets = 0

    /** Nombre de titres déjà écrits, pour la catégorie en cours de chargement. */
    val enCours: StateFlow<Map<Long, Int>> = lus

    /** Relit les listes de catégories échues des comptes actifs. Aucun titre n'est demandé. */
    suspend fun rafraichir(forcer: Boolean = false) {
        val depart = arrets
        for (liste in donnees.listes().filter { it.estUnCompteOuvert() }) {
            for (sorte in Sorte.entries) {
                if (arrets != depart) return
                // Une à la fois : une catégorie ouverte entre-temps passe avant la suite.
                demander(liste.id) {
                    val historique = historique(liste.id, sorte)
                    if (forcer || estEchue(horloge(), historique, DELAI_CATALOGUE_MS)) {
                        lireCategories(liste.id, sorte, historique)
                    }
                }
            }
        }
    }

    /** Charge la catégorie si elle est échue. Une autre encore en route s'arrête d'abord. */
    @Synchronized
    fun ouvrir(
        categorie: Long,
        forcer: Boolean = false,
    ): Job {
        // Rouvrir la même ne recommence pas tout.
        travail?.takeIf { !forcer && ouverte == categorie && it.isActive }?.let { return it }
        travail?.cancel()
        ouverte = categorie
        forcee = forcer
        val nouveau =
            portee.launch {
                films.categorie(categorie)?.let { ligne -> demander(ligne.liste) { remplir(ligne.id, forcer) } }
            }
        travail = nouveau
        return nouveau
    }

    /** Arrête ce qui se lit pour cette liste, et l'empêche de reprendre avant la fin d'[action]. */
    suspend fun sansChargement(
        liste: Long,
        action: suspend () -> Unit,
    ) {
        val enRoute = fermer(liste)
        try {
            enRoute.forEach { it.cancelAndJoin() }
            action()
        } finally {
            rouvrir(liste)
        }
    }

    @Synchronized
    private fun fermer(liste: Long): List<Job> {
        fermees += liste
        return demandes.filterValues { it == liste }.keys.toList()
    }

    @Synchronized
    private fun rouvrir(liste: Long) {
        fermees -= liste
    }

    @Synchronized
    private fun retenir(
        demande: Job,
        liste: Long,
    ): Boolean {
        if (liste in fermees) return false
        demandes[demande] = liste
        return true
    }

    @Synchronized
    private fun rendre(demande: Job) {
        demandes -= demande
    }

    /** Une seule connexion à la fois, et rien pour une liste en train de changer. */
    private suspend fun demander(
        liste: Long,
        action: suspend () -> Unit,
    ) {
        coroutineScope {
            val demande = launch(start = CoroutineStart.LAZY) { uneSeule.withLock { action() } }
            if (retenir(demande, liste)) {
                demande.invokeOnCompletion { rendre(demande) }
                demande.start()
            } else {
                demande.cancel()
            }
        }
    }

    /** Fiche d'un film ou d'une série. Le verrou est relu avant toute demande. Rien n'est gardé sur l'appareil. */
    suspend fun fiche(
        titre: Titre,
        accord: Accord? = null,
    ): BilanFiche {
        val actuel = films.actuel(titre, accord) ?: return BilanFiche.Echec(CauseEchec.INTROUVABLE)
        if (actuel.verrouille && accord == null) return BilanFiche.Verrouillee
        val serie = actuel.cle.startsWith("s:")
        if (!serie && !actuel.cle.startsWith("f:")) return ficheM3u(actuel, accord)
        // Liste en train de changer, ou demande arrêtée par ce changement.
        var bilan: BilanFiche = BilanFiche.Echec(CauseEchec.COUPEE)
        val interrompue = interrompre()
        demander(actuel.liste) {
            val echec =
                essayer {
                    val adresse = compte(actuel.liste).fiche(actuel.cle) ?: throw EchecLecture(CauseEchec.INTROUVABLE)
                    bilan =
                        telechargement.lire(adresse) {
                            if (serie) {
                                BilanFiche.Serie(lireFicheSerie(it.flux))
                            } else {
                                BilanFiche.Film(lireFicheFilm(it.flux))
                            }
                        }
                }
            if (echec != null) bilan = BilanFiche.Echec(noterCause("Fiche", echec))
        }
        // Fiche quittée avant la fin : l'écran rouvre lui-même sa catégorie.
        interrompue?.let(::reprendre)
        return bilan
    }

    private suspend fun ficheM3u(
        titre: Titre,
        accord: Accord?,
    ): BilanFiche =
        if (titre.cle.startsWith("sm:")) {
            BilanFiche.Serie(FicheSerie(null, null, titre.annee, films.episodes(titre, accord)))
        } else {
            BilanFiche.Film(FicheFilm(null, null, titre.annee, titre.note, 0, titre.conteneur))
        }

    /** L'écran se ferme ou passe derrière : aucune connexion ne reste ouverte, fiche et catégories comprises. */
    fun arreter() {
        couper()
    }

    @Synchronized
    private fun couper(): List<Job> {
        arrets++
        travail?.cancel()
        travail = null
        return demandes.keys.toList().onEach { it.cancel() }
    }

    /** Un film va s'ouvrir : rend la main quand les connexions sont fermées, ou après un court instant. */
    suspend fun ceder() {
        val coupees = couper()
        // Le ménage dans la base peut durer ; la connexion, elle, est déjà rendue.
        withTimeoutOrNull(CEDER_MS) { coupees.joinAll() }
    }

    /**
     * Garde où en est la vidéo, même si l'écran se ferme aussitôt. Les écritures se suivent dans l'ordre des appels :
     * la dernière position gagne toujours. À appeler depuis le fil principal.
     */
    fun garder(
        video: Video,
        positionMs: Long,
        dureeMs: Long,
        finie: Boolean,
    ) {
        portee.launch(start = CoroutineStart.UNDISPATCHED) {
            uneEcriture.withLock {
                try {
                    donnees.positions.garder(video, positionMs, dureeMs, finie)
                } catch (e: SQLException) {
                    // Mémoire pleine, ou liste supprimée : la vidéo continue, l'ancienne position reste.
                    noter("Position non gardée", e)
                }
            }
        }
    }

    /** Une fiche demandée passe avant la catégorie en route. Rend de quoi la reprendre, ou nul. */
    @Synchronized
    private fun interrompre(): Job? = travail?.takeIf { it.isActive }?.also { it.cancel() }

    /** Rien si l'écran s'est fermé, ou si une autre catégorie a été ouverte entre-temps. */
    @Synchronized
    private fun reprendre(interrompue: Job) {
        if (travail === interrompue) ouvrir(ouverte, forcee)
    }

    private suspend fun historique(
        liste: Long,
        sorte: Sorte,
    ): Historique {
        val ligne = films.catalogue(liste, sorte)
        return Historique(ligne?.importee, ligne?.tentative, ligne?.echec)
    }

    private suspend fun historique(categorie: Long): Historique {
        val ligne = films.categorie(categorie)
        return Historique(ligne?.importee, ligne?.tentative, ligne?.echec)
    }

    private suspend fun lireCategories(
        liste: Long,
        sorte: Sorte,
        avant: Historique,
    ) = suivre(avant, { historique(liste, sorte) }, { films.noterCatalogue(liste, sorte, it.tentative, it.echec) }) {
        val compte = compte(liste)
        val adresse = if (sorte == Sorte.FILM) compte.categoriesFilms else compte.categoriesSeries
        val categories = telechargement.lire(adresse) { lireGroupes(it.flux) }
        // Un compte peut n'avoir aucun film ; mais s'il en avait, une réponse vide est une panne.
        if (categories.isEmpty() && films.categories(liste, sorte).isNotEmpty()) throw EchecLecture(CauseEchec.VIDE)
        films.ranger(liste, sorte, categories)
        "${categories.size} catégories"
    }

    private suspend fun remplir(
        categorie: Long,
        forcer: Boolean,
    ) {
        val ligne = films.categorie(categorie) ?: return
        films.toucher(categorie)
        // Les films d'une liste M3U arrivent avec elle : rien à demander.
        if (donnees.listes().none { it.id == ligne.liste && it.estUnCompteOuvert() }) return
        val historique = Historique(ligne.importee, ligne.tentative, ligne.echec)
        if (!forcer && !estEchue(horloge(), historique, DELAI_CATALOGUE_MS)) return
        lus.update { it + (categorie to 0) }
        try {
            suivre(
                avant = historique,
                relire = { historique(categorie) },
                noterEssai = { films.noterCategorie(categorie, it.tentative, it.echec) },
            ) { lireTitres(ligne) }
        } finally {
            lus.update { it - categorie }
        }
    }

    private suspend fun lireTitres(ligne: LigneCategorie): String {
        val compte = compte(ligne.liste)
        val adresse = compte.titres(ligne.sorte, ligne.cle) ?: throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
        return telechargement.lire(adresse) { recu ->
            val lecteur = LecteurTitres(recu.flux, ligne.sorte, ligne.cle)
            val nombre = films.remplir(ligne.id, lecteur.titres()) { n -> lus.update { it + (ligne.id to n) } }
            val etrangers = if (lecteur.etrangers > 0) ", ${lecteur.etrangers} d'autres catégories" else ""
            "$nombre titres, ${lecteur.ignores} ignorés$etrangers"
        }
    }

    private suspend fun compte(liste: Long): CompteXtream {
        val acces = donnees.acces(liste) as? Acces.Xtream ?: throw EchecLecture(CauseEchec.A_RESSAISIR)
        return CompteXtream(acces)
    }

    /**
     * [action] rend ce qu'il faut écrire au journal : des nombres, jamais un nom ni une adresse. Annulée, elle ne
     * compte pas : l'attente qui suivait l'essai précédent, un refus peut-être, reste celle d'[avant].
     */
    private suspend fun suivre(
        avant: Historique,
        relire: suspend () -> Historique,
        noterEssai: suspend (Historique) -> Unit,
        action: suspend () -> String,
    ) {
        val debut = SystemClock.elapsedRealtime()
        try {
            // Noté d'avance : même un arrêt brutal fait attendre avant de recommencer.
            noterEssai(Historique(null, horloge(), CauseEchec.COUPEE))
            val echec =
                essayer {
                    val fait = action()
                    noter("Catalogue : $fait, ${(SystemClock.elapsedRealtime() - debut) / 1_000} s", null)
                }
            if (echec != null) noterEssai(Historique(null, horloge(), noterCause("Catalogue", echec)))
        } catch (e: CancellationException) {
            // Annulée juste après avoir réussi, elle garde sa réussite.
            withContext(NonCancellable) { if (relire().importee == avant.importee) noterEssai(avant) }
            throw e
        }
    }

    /** Seule la cause s'écrit au journal : jamais une adresse, un nom ou une clé. */
    private suspend fun noterCause(
        quoi: String,
        erreur: Exception,
    ): CauseEchec {
        val raison = causeDe(erreur, enLigne)
        noter("$quoi : échec $raison", erreur.takeIf { it !is EchecLecture })
        return raison
    }
}

/** Rend l'erreur au lieu de la lever, ou nul si tout s'est bien passé. */
private inline fun essayer(action: () -> Unit): Exception? =
    try {
        action()
        null
    } catch (e: IOException) {
        e
    } catch (e: SQLException) {
        e
    } catch (e: CoffreIndisponible) {
        e
    } catch (e: IllegalStateException) {
        e
    }

private fun Liste.estUnCompteOuvert() = type == TypeListe.XTREAM && prete && active
