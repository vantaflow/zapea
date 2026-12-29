package app.zapea.tv

import android.app.Application
import android.net.ConnectivityManager
import app.zapea.coeur.guide.LIMITE_GUIDE
import app.zapea.coeur.lecture.Rythme
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.EnveloppeKeystore
import app.zapea.tv.donnees.Journal
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.ouvrirBase
import app.zapea.tv.ecrans.Services
import app.zapea.tv.enregistrement.Enregistreur
import app.zapea.tv.enregistrement.annoncerFin
import app.zapea.tv.enregistrement.dossiersApp
import app.zapea.tv.enregistrement.ecouterSupports
import app.zapea.tv.enregistrement.veillerEnregistrement
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.lecture.LecteurMedia3
import app.zapea.tv.lecture.suivreReseau
import app.zapea.tv.listes.Affiches
import app.zapea.tv.listes.Catalogues
import app.zapea.tv.listes.Comptes
import app.zapea.tv.listes.Delais
import app.zapea.tv.listes.Guides
import app.zapea.tv.listes.Importateur
import app.zapea.tv.listes.Indexeur
import app.zapea.tv.listes.Logos
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.listes.Telechargement
import app.zapea.tv.listes.programmerMisesAJour
import app.zapea.tv.saisie.Telephone
import app.zapea.tv.sauvegarde.Sauvegardes
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.io.File

class Zapea : Application() {
    val journal by lazy { Journal(File(filesDir, "journal.txt")) }

    /** Travaux qui continuent quand un écran se ferme. Une erreur y est notée, sans fermer l'application. */
    val portee =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Default +
                CoroutineExceptionHandler { _, erreur -> journal.noter("Erreur imprévue", erreur) },
        )

    val services by lazy {
        val donnees = Donnees(ouvrirBase(this), EnveloppeKeystore())
        val reseau = getSystemService(ConnectivityManager::class.java)
        val importateur =
            Importateur(donnees, Telechargement(journal::noter), journal::noter) { reseau.activeNetwork != null }
        val versGuides = Telechargement(journal::noter, LIMITE_GUIDE, Delais(15_000, 120_000, 1_800_000))
        val guides =
            Guides(
                donnees = donnees,
                telechargement = versGuides,
                noter = journal::noter,
                enLigne = { reseau.activeNetwork != null },
                portee = portee,
                libre = { filesDir.usableSpace },
            )
        val enLigne = suivreReseau(reseau)
        val gardien = Gardien(donnees::abonnement, journal::noter)
        val enregistreur =
            Enregistreur(
                donnees = donnees,
                gardien = gardien,
                enLigne = enLigne,
                portee = portee,
                noter = journal::noter,
                veiller = { veillerEnregistrement(this) },
                dossiers = { dossiersApp(this) },
            )
        val catalogues =
            Catalogues(
                donnees = donnees,
                telechargement = Telechargement(journal::noter),
                noter = journal::noter,
                enLigne = { reseau.activeNetwork != null },
                portee = portee,
            )
        val misesAJour = MisesAJour(donnees, importateur, portee, guides, catalogues)
        Services(
            donnees = donnees,
            parental = Parental(donnees),
            importateur = importateur,
            misesAJour = misesAJour,
            telephone = Telephone(assets),
            logos = Logos(donnees),
            guides = guides,
            sauvegardes =
                Sauvegardes(
                    donnees = donnees,
                    importateur = importateur,
                    misesAJour = misesAJour,
                    guides = guides,
                    films = catalogues,
                    gardien = gardien,
                    enLigne = enLigne,
                    portee = portee,
                    noter = journal::noter,
                ),
            films = catalogues,
            indexeur =
                Indexeur(
                    donnees = donnees,
                    catalogues = catalogues,
                    occupe = gardien.occupe,
                    enLigne = enLigne,
                    libre = { filesDir.usableSpace },
                    portee = portee,
                    noter = journal::noter,
                ),
            affiches = Affiches(donnees),
            enLigne = enLigne,
            journal = journal::lire,
            compte = Comptes(donnees, journal::noter)::etat,
            rythme = Rythme(),
            gardien = gardien,
            enregistreur = enregistreur,
            lecteur = { LecteurMedia3(it, journal::noter) },
            noter = journal::noter,
        )
    }

    override fun onCreate() {
        super.onCreate()
        programmerMisesAJour(this)
        portee.launch { services.donnees.retirerInachevees() }
        services.guides.demarrer()
        services.indexeur.demarrer()
        suivreEnregistrements()
    }

    /** L'arrêt d'un enregistrement se dit même si l'application n'est plus à l'écran. */
    private fun suivreEnregistrements() {
        val enregistreur = services.enregistreur
        ecouterSupports(this, enregistreur::libererSupport)
        portee.launch {
            enregistreur.derniere.filterNotNull().collect { annoncerFin(this@Zapea, services.donnees, it) }
        }
    }
}
