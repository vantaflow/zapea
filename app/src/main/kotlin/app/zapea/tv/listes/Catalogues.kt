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
import app.zapea.coeur.listes.lireUn
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.CoffreIndisponible
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.LigneCategorie
import app.zapea.tv.donnees.Liste
import app.zapea.tv.donnees.Titre
import app.zapea.tv.donnees.Video
import app.zapea.tv.donnees.auRepertoire
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/** Titres écrits d'un coup au répertoire de la recherche. */
private const val LOT_INDEX = 500

/** Insister ferait bloquer le compte, ou remplirait en vain la mémoire de l'appareil. */
private val ARRETS_NETS =
    setOf(
        CauseEchec.REFUSE,
        CauseEchec.EXPIRE,
        CauseEchec.A_RESSAISIR,
        CauseEchec.CERTIFICAT,
        CauseEchec.ENREGISTREMENT,
    )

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

/** Ce qu'a donné la lecture d'une catégorie pour la seule recherche. */
sealed interface BilanIndex {
    /** [caracteres] : ceux des textes gardés. */
    class Faite(
        val caracteres: Long,
    ) : BilanIndex

    /** Passée après une demande de la personne, une vidéo, ou une liste en train de changer : à reprendre. */
    data object Cedee : BilanIndex

    /** [net] : aucune autre catégorie ne doit être demandée. */
    class Echec(
        val raison: CauseEchec,
        val net: Boolean,
    ) : BilanIndex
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

    /** Lecture pour la recherche : la seule demande que personne n'attend. */
    private var fond: Job? = null

    /** Change à chaque arrêt : ce qui se faisait en plusieurs demandes ne continue pas. */
    @Volatile
    private var arrets = 0

    /** Nombre de titres déjà écrits, pour la catégorie en cours de chargement. */
    val enCours: StateFlow<Map<Long, Int>> = lus

    /** Relit les listes de catégories échues des comptes actifs. Aucun titre n'est demandé. */
    suspend fun rafraichir(forcer: Boolean = false) {
        val depart = arrets
        passerDevant()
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
        passerDevant()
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
        deFond: Boolean,
    ): Boolean {
        if (liste in fermees) return false
        demandes[demande] = liste
        if (deFond) fond = demande
        return true
    }

    @Synchronized
    private fun rendre(demande: Job) {
        demandes -= demande
        if (fond === demande) fond = null
    }

    /** La personne attend : ce qui se lit pour la recherche rend la connexion, et reprendra ensuite. */
    @Synchronized
    private fun passerDevant() {
        fond?.cancel()
    }

    /** Une seule connexion à la fois, et rien pour une liste en train de changer. */
    private suspend fun demander(
        liste: Long,
        deFond: Boolean = false,
        action: suspend () -> Unit,
    ) {
        coroutineScope {
            val demande = launch(start = CoroutineStart.LAZY) { uneSeule.withLock { action() } }
            if (retenir(demande, liste, deFond)) {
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
        passerDevant()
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

    /**
     * Lit une catégorie pour la recherche, sans la garder au catalogue. Passe après tout ce que la personne demande.
     * Coupée, elle laisse au répertoire ce qui y était déjà. Ne lève jamais d'erreur.
     */
    suspend fun repertorier(ligne: LigneCategorie): BilanIndex {
        var bilan: BilanIndex = BilanIndex.Cedee
        demander(ligne.liste, deFond = true) {
            if (donnees.listes().none { it.id == ligne.liste && it.estUnCompteOuvert() }) return@demander
            var net = false
            val echec =
                essayer {
                    val adresse = compte(ligne.liste).titres(ligne.sorte, ligne.cle)
                    if (adresse == null) throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
                    telechargement.lire(adresse) { recu ->
                        val gardes = garderPourChercher(ligne, recu) { net = true }
                        bilan = BilanIndex.Faite(gardes)
                    }
                }
            if (echec != null) {
                val raison = noterCause("Recherche", echec)
                bilan = BilanIndex.Echec(raison, net || raison in ARRETS_NETS)
            }
        }
        return bilan
    }

    /**
     * Rend le nombre de caractères gardés. [renoncer] : le fournisseur ignore la catégorie demandée et enverrait tout
     * son catalogue à chaque fois, ou le répertoire est plein. Rien ne sert alors de continuer avec une autre.
     */
    private suspend fun garderPourChercher(
        ligne: LigneCategorie,
        recu: Recu,
        renoncer: () -> Unit,
    ): Long {
        val suivi = donnees.repertoire.suivre(ligne)
        lateinit var lecteur: LecteurTitres
        val verifier: () -> Unit = {
            if (lecteur.etrangers > 0) {
                renoncer()
                throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
            }
        }
        lecteur = LecteurTitres(FluxVeille(recu.flux, verifier), ligne.sorte, ligne.cle)
        var caracteres = 0L
        try {
            for (lot in lecteur.titres().chunked(LOT_INDEX)) {
                currentCoroutineContext().ensureActive()
                val lignes = lot.map { it.auRepertoire(ligne) }
                caracteres += lignes.sumOf { it.nom.length + it.cle.length + it.verrous.length }
                suivi.recevoir(lignes)
                if (suivi.plein) {
                    renoncer()
                    throw EchecLecture(CauseEchec.TROP_GROS)
                }
            }
        } catch (e: EchecLecture) {
            verifier()
            // Une catégorie peut être vide : elle est lue, et ce qui y était reste cherchable.
            if (e.raison != CauseEchec.VIDE) throw e
        }
        verifier()
        suivi.finir()
        return caracteres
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

    /** Rend la main quand toutes les positions déjà demandées à [garder] sont écrites. */
    suspend fun finirEcritures() = uneEcriture.withLock { }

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

/** Appelle [verifier] entre deux morceaux : une réponse sans fin s'arrête sans attendre son dernier titre. */
private class FluxVeille(
    flux: InputStream,
    private val verifier: () -> Unit,
) : FilterInputStream(flux) {
    override fun read(): Int = lireUn()

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        verifier()
        return super.read(b, off, len)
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
