package app.zapea.tv.donnees

import app.zapea.coeur.journal.decrire
import app.zapea.coeur.journal.sansAdresses
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAILLE_MAX = 64 * 1024

/** Journal local, borné, sans adresse ni identifiant. Rien n'est envoyé nulle part. */
class Journal(
    private val fichier: File,
    private val tailleMax: Int = TAILLE_MAX,
) {
    @Synchronized
    fun noter(
        quoi: String,
        erreur: Throwable? = null,
    ) {
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
        val texte = sansAdresses(quoi).replace('\n', ' ')
        val suite = erreur?.let { " : ${decrire(it)}" }.orEmpty()
        try {
            if (fichier.length() > tailleMax) garderLaFin()
            fichier.appendText("$date $texte$suite\n")
        } catch (_: IOException) {
            // Mémoire pleine : le journal ne doit jamais gêner l'application.
        }
    }

    @Synchronized
    fun lire(): String = if (fichier.exists()) fichier.readText() else ""

    private fun garderLaFin() {
        val fin = fichier.readText().takeLast(tailleMax / 2)
        fichier.writeText(fin.substringAfter('\n'))
    }
}
