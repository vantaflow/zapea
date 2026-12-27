package app.zapea.tv

import android.app.Application
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.EnveloppeKeystore
import app.zapea.tv.donnees.Journal
import app.zapea.tv.donnees.ouvrirBase
import java.io.File

class Zapea : Application() {
    val journal by lazy { Journal(File(filesDir, "journal.txt")) }
    val donnees by lazy { Donnees(ouvrirBase(this), EnveloppeKeystore()) }
}
