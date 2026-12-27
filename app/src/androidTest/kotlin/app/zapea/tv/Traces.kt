package app.zapea.tv

import android.content.Context
import android.os.Process
import org.junit.Assert.assertFalse
import java.net.URLEncoder

private fun Context.fichiers() =
    listOfNotNull(dataDir, externalCacheDir).flatMap { dossier -> dossier.walk().filter { it.isFile }.toList() }

private fun formes(texte: String): List<String> {
    val encodages = listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)
    val textes = listOf(texte, URLEncoder.encode(texte, "UTF-8"))
    return textes.flatMap { t -> encodages.map { t.toByteArray(it).toString(Charsets.ISO_8859_1) } }
}

/** Premier fichier de l'application qui contient [texte], sous quelque forme que ce soit. */
fun trace(
    contexte: Context,
    texte: String,
): String? {
    val formes = formes(texte)
    return contexte
        .fichiers()
        .firstOrNull { fichier ->
            val contenu = fichier.readBytes().toString(Charsets.ISO_8859_1)
            formes.any { it in contenu }
        }?.path
}

fun verifierAucuneTrace(
    contexte: Context,
    vararg secrets: String,
) {
    val journal = ProcessBuilder("logcat", "-d", "--pid=${Process.myPid()}").start()
    val texteJournal = journal.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    secrets.forEach { secret ->
        val fichier = trace(contexte, secret)
        assertFalse("« $secret » trouvé dans $fichier", fichier != null)
        assertFalse("« $secret » trouvé dans le journal d'Android", texteJournal.contains(secret))
    }
}
