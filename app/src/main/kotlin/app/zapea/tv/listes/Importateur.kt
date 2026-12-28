package app.zapea.tv.listes

import android.database.SQLException
import android.os.SystemClock
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.CompteXtream
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.listes.LecteurM3u
import app.zapea.coeur.listes.LecteurXtream
import app.zapea.coeur.listes.compteDansLien
import app.zapea.coeur.listes.lireCompte
import app.zapea.coeur.listes.lireEtatCompte
import app.zapea.coeur.listes.lireGroupes
import app.zapea.coeur.listes.ouvrirFlux
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.CoffreIndisponible
import app.zapea.tv.donnees.Donnees
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

private const val PAS_AVANCEMENT = 200
private const val CHAINES_MAX = 200_000

sealed interface Bilan {
    data class Reussi(
        val chaines: Int,
        val ignorees: Int,
        val films: Int,
    ) : Bilan

    data class Echec(
        val raison: CauseEchec,
    ) : Bilan
}

/** Reçoit les chaînes au fil de la lecture, et rend leur nombre. */
private typealias Destination = suspend (Sequence<ChaineImportee>, () -> InfosListe) -> Int

/** Essaie ou importe une liste, par le même chemin. Ne lève jamais d'erreur : tout échec a sa cause. */
class Importateur(
    private val donnees: Donnees,
    private val telechargement: Telechargement,
    private val noter: (String, Throwable?) -> Unit,
    private val enLigne: () -> Boolean,
) {
    private val unSeul = Mutex()

    /** Lit toute la liste sans rien enregistrer. [fichier] : contenu d'une liste donnée en fichier. */
    suspend fun tester(
        acces: Acces,
        fichier: (() -> InputStream)? = null,
        avancement: (Int) -> Unit = {},
    ): Bilan =
        bilan("Essai") {
            lire(meilleur(acces), fichier) { chaines, _ -> compter(chaines, avancement).count() }
        }

    /** En cas d'échec, la liste déjà enregistrée reste intacte. */
    suspend fun importer(
        liste: Long,
        fichier: (() -> InputStream)? = null,
        avancement: (Int) -> Unit = {},
    ): Bilan {
        // Noté d'avance : même un arrêt brutal fait attendre avant de recommencer.
        donnees.noterEchec(liste, CauseEchec.COUPEE)
        val bilan = importerSansNoter(liste, fichier, avancement)
        if (bilan is Bilan.Echec) donnees.noterEchec(liste, bilan.raison)
        return bilan
    }

    /** Enregistre une nouvelle liste seulement si son premier import réussit. */
    suspend fun ajouter(
        nom: String,
        acces: Acces,
        fichier: (() -> InputStream)? = null,
        avancement: (Int) -> Unit = {},
    ): Bilan {
        val retenu = meilleur(acces)
        var liste = 0L
        try {
            // Annuler pendant l'écriture ferait perdre le numéro, et la ligne vide resterait affichée.
            withContext(NonCancellable) { liste = donnees.ajouterListe(nom, retenu) }
        } catch (e: CoffreIndisponible) {
            return echec("Ajout", e)
        } catch (e: SQLException) {
            return echec("Ajout", e)
        }
        var reussi = false
        try {
            val bilan = importerSansNoter(liste, fichier, avancement)
            reussi = bilan is Bilan.Reussi
            return bilan
        } finally {
            if (!reussi) abandonner(liste)
        }
    }

    /** Un lien « get.php » dont le compte répond est ajouté comme compte : plus fiable, et plus complet. */
    private suspend fun meilleur(acces: Acces): Acces {
        val compte = (acces as? Acces.M3u)?.let { compteDansLien(it.adresse) } ?: return acces
        val etat =
            try {
                telechargement.lire(CompteXtream(compte).compte) { lireEtatCompte(it.flux) }
            } catch (_: EchecLecture) {
                null
            }
        return if (etat == null) acces else compte
    }

    private suspend fun abandonner(liste: Long) {
        try {
            donnees.supprimer(liste)
        } catch (e: SQLException) {
            // Mémoire pleine : le prochain démarrage finira de l'effacer.
            noter("Ajout abandonné", e)
        }
    }

    private suspend fun importerSansNoter(
        liste: Long,
        fichier: (() -> InputStream)?,
        avancement: (Int) -> Unit,
    ): Bilan =
        bilan("Import") {
            val acces = donnees.acces(liste) ?: throw EchecLecture(CauseEchec.A_RESSAISIR)
            lire(acces, fichier) { chaines, infos -> donnees.importer(liste, compter(chaines, avancement), infos) }
        }

    // Le verrou est pris avant la connexion : elle expirerait en attendant un autre import.
    private suspend fun bilan(
        quoi: String,
        action: suspend () -> Pair<Int, InfosListe>,
    ): Bilan =
        unSeul.withLock {
            val debut = SystemClock.elapsedRealtime()
            try {
                val (nombre, infos) = withContext(Dispatchers.IO) { action() }
                val secondes = (SystemClock.elapsedRealtime() - debut) / 1_000
                noter("$quoi : $nombre chaînes, ${infos.ignorees} ignorées, ${infos.films} films, $secondes s", null)
                Bilan.Reussi(nombre, infos.ignorees, infos.films)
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
    ): Bilan {
        // Une annulation est aussi une IllegalStateException : elle doit remonter.
        currentCoroutineContext().ensureActive()
        val raison =
            when {
                erreur !is EchecLecture -> if (erreur is IOException) CauseEchec.COUPEE else CauseEchec.ENREGISTREMENT
                erreur.raison in PANNES_RESEAU && !enLigne() -> CauseEchec.HORS_LIGNE
                else -> erreur.raison
            }
        noter("$quoi : échec $raison", erreur.takeIf { it !is EchecLecture })
        return Bilan.Echec(raison)
    }

    private suspend fun lire(
        acces: Acces,
        fichier: (() -> InputStream)?,
        vers: Destination,
    ): Pair<Int, InfosListe> =
        when (acces) {
            is Acces.M3u -> telechargement.lire(acces.adresse) { lireM3u(it.flux, it.adresses, vers) }
            is Acces.Xtream -> lireXtream(CompteXtream(acces), vers)
            Acces.Fichier -> {
                val ouvrir = fichier ?: throw EchecLecture(CauseEchec.A_RESSAISIR)
                ouvrir().use { lireM3u(ouvrirFlux(it), emptyList(), vers) }
            }
        }

    private suspend fun lireM3u(
        flux: InputStream,
        adresses: List<String>,
        vers: Destination,
    ): Pair<Int, InfosListe> {
        val lecteur = LecteurM3u(flux, adresses)
        return vers(lecteur.chaines(), lecteur::infos) to lecteur.infos()
    }

    private suspend fun lireXtream(
        compte: CompteXtream,
        vers: Destination,
    ): Pair<Int, InfosListe> {
        val fuseau = telechargement.lire(compte.compte) { lireCompte(it.flux) }
        val groupes = telechargement.lire(compte.groupes) { lireGroupes(it.flux) }
        return telechargement.lire(compte.chaines) {
            val lecteur = LecteurXtream(it.flux, groupes, compte.guide, fuseau)
            vers(lecteur.chaines(), lecteur::infos) to lecteur.infos()
        }
    }

    /** Vérifie aussi l'annulation à chaque chaîne, et arrête une liste démesurée. */
    private suspend fun compter(
        chaines: Sequence<ChaineImportee>,
        avancement: (Int) -> Unit,
    ): Sequence<ChaineImportee> {
        val contexte = currentCoroutineContext()
        return chaines.onEachIndexed { i, _ ->
            contexte.ensureActive()
            if (i >= CHAINES_MAX) throw EchecLecture(CauseEchec.TROP_GROS)
            if (i % PAS_AVANCEMENT == 0) avancement(i)
        }
    }

    private companion object {
        val PANNES_RESEAU = setOf(CauseEchec.SANS_REPONSE, CauseEchec.INTROUVABLE, CauseEchec.COUPEE)
    }
}
