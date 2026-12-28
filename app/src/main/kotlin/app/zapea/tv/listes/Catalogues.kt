package app.zapea.tv.listes

import android.database.SQLException
import android.os.SystemClock
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.CompteXtream
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.HEURE_MS
import app.zapea.coeur.listes.Historique
import app.zapea.coeur.listes.LecteurTitres
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.estEchue
import app.zapea.coeur.listes.lireGroupes
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.donnees.CoffreIndisponible
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.LigneCategorie
import app.zapea.tv.donnees.Liste
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** Âge à partir duquel une catégorie est reprise à son ouverture. */
private const val DELAI_CATALOGUE_MS = 24 * HEURE_MS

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
    private val uneSeuleListe = Mutex()

    /** Beaucoup de comptes n'acceptent qu'une connexion : la précédente est rendue avant d'ouvrir la suivante. */
    private val uneSeuleCategorie = Mutex()
    private var travail: Job? = null
    private var ouverte = 0L

    /** Nombre de titres déjà écrits, pour la catégorie en cours de chargement. */
    val enCours: StateFlow<Map<Long, Int>> = lus

    /** Relit les listes de catégories échues des comptes actifs. Aucun titre n'est demandé. */
    suspend fun rafraichir(forcer: Boolean = false) =
        uneSeuleListe.withLock {
            for (liste in donnees.listes().filter { it.estUnCompteOuvert() }) {
                for (sorte in Sorte.entries) {
                    val ligne = films.catalogue(liste.id, sorte)
                    val historique = Historique(ligne?.importee, ligne?.tentative, ligne?.echec)
                    if (forcer || estEchue(horloge(), historique, DELAI_CATALOGUE_MS)) lireCategories(liste.id, sorte)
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
        return portee.launch { uneSeuleCategorie.withLock { remplir(categorie, forcer) } }.also { travail = it }
    }

    /** L'écran se ferme : aucune connexion ne reste ouverte. */
    @Synchronized
    fun arreter() {
        travail?.cancel()
    }

    private suspend fun lireCategories(
        liste: Long,
        sorte: Sorte,
    ) = essayer({ quand, echec -> films.noterCatalogue(liste, sorte, quand, echec) }) {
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
            essayer({ quand, echec -> films.noterCategorie(categorie, quand, echec) }) { lireTitres(ligne) }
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

    /** [action] rend ce qu'il faut écrire au journal : des nombres, jamais un nom ni une adresse. */
    private suspend fun essayer(
        marquer: suspend (Long?, CauseEchec?) -> Unit,
        action: suspend () -> String,
    ) {
        val debut = SystemClock.elapsedRealtime()
        try {
            // Noté d'avance : même un arrêt brutal fait attendre avant de recommencer.
            marquer(horloge(), CauseEchec.COUPEE)
            val echec =
                try {
                    noter("Catalogue : ${action()}, ${(SystemClock.elapsedRealtime() - debut) / 1_000} s", null)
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
            if (echec != null) {
                val raison = causeDe(echec, enLigne)
                noter("Catalogue : échec $raison", echec.takeIf { it !is EchecLecture })
                marquer(horloge(), raison)
            }
        } catch (e: CancellationException) {
            // Partir voir ailleurs n'est pas une panne : la prochaine ouverture n'attendra pas.
            withContext(NonCancellable) { marquer(null, null) }
            throw e
        }
    }
}

private fun Liste.estUnCompteOuvert() = type == TypeListe.XTREAM && prete && active
