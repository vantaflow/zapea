package app.zapea.tv

import android.app.Application
import android.net.ConnectivityManager
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.EnveloppeKeystore
import app.zapea.tv.donnees.Journal
import app.zapea.tv.donnees.ouvrirBase
import app.zapea.tv.listes.Importateur
import app.zapea.tv.listes.Telechargement
import java.io.File

class Zapea : Application() {
    val journal by lazy { Journal(File(filesDir, "journal.txt")) }
    val donnees by lazy { Donnees(ouvrirBase(this), EnveloppeKeystore()) }
    val importateur by lazy {
        val reseau = getSystemService(ConnectivityManager::class.java)
        Importateur(donnees, Telechargement(journal::noter), journal::noter) { reseau.activeNetwork != null }
    }
}
