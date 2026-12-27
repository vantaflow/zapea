package app.zapea.tv

import android.app.Application
import android.net.ConnectivityManager
import app.zapea.coeur.lecture.Rythme
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.EnveloppeKeystore
import app.zapea.tv.donnees.Journal
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.ouvrirBase
import app.zapea.tv.ecrans.Services
import app.zapea.tv.lecture.LecteurMedia3
import app.zapea.tv.lecture.suivreReseau
import app.zapea.tv.listes.Comptes
import app.zapea.tv.listes.Importateur
import app.zapea.tv.listes.Logos
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.listes.Telechargement
import app.zapea.tv.listes.programmerMisesAJour
import app.zapea.tv.saisie.Telephone
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
        Services(
            donnees = donnees,
            parental = Parental(donnees),
            importateur = importateur,
            misesAJour = MisesAJour(donnees, importateur, portee),
            telephone = Telephone(assets),
            logos = Logos(donnees),
            enLigne = suivreReseau(reseau),
            compte = Comptes(donnees, journal::noter)::etat,
            rythme = Rythme(),
            lecteur = { LecteurMedia3(it) },
        )
    }

    override fun onCreate() {
        super.onCreate()
        programmerMisesAJour(this)
        portee.launch { services.donnees.retirerInachevees() }
    }
}
