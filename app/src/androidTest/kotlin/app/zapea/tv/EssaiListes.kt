package app.zapea.tv

import app.zapea.tv.donnees.Journal
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.essai.ServeurEssai
import app.zapea.tv.essai.contexteTls
import app.zapea.tv.listes.Bilan
import app.zapea.tv.listes.Delais
import app.zapea.tv.listes.Importateur
import app.zapea.tv.listes.Telechargement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import java.io.File
import java.io.InputStream
import java.io.InterruptedIOException

/** Faux fournisseur dans l'appareil : chaque adresse a sa réponse, en HTTP comme en HTTPS. */
abstract class EssaiListes : EssaiBase() {
    protected val reponses = mutableMapOf<String, (String) -> ReponseEssai>()
    protected lateinit var journal: Journal
    protected lateinit var importateur: Importateur
    protected lateinit var http: ServeurEssai
    protected lateinit var https: ServeurEssai
    protected var enLigne = true

    @Before
    fun demarrer() {
        // Neuf à chaque essai : il grossirait de l'un à l'autre.
        journal = Journal(File(contexte.cacheDir, "essai-journal.txt").also { it.delete() })
        val telechargement = Telechargement(journal::noter, delais = Delais(5_000, 10_000))
        importateur = Importateur(donnees, telechargement, journal::noter) { enLigne }
        http = ServeurEssai({ null }, dynamique = ::repondre)
        https = serveurTls("bon")
    }

    @After
    fun arreter() {
        http.close()
        https.close()
    }

    protected fun serveurTls(nom: String): ServeurEssai {
        val certificats = contexte.assets
        val certificat = certificats.open("certificats/$nom.crt").use { it.readBytes() }
        val cle = certificats.open("certificats/$nom.key").use { it.readBytes() }
        return ServeurEssai({ null }, tls = contexteTls(certificat, cle), dynamique = ::repondre)
    }

    private fun repondre(adresse: String): ReponseEssai? = reponses[adresse.substringBefore('?')]?.invoke(adresse)

    /** Réponse qui n'arrive jamais, jusqu'à la fermeture. */
    protected class Lent : InputStream() {
        override fun read(): Int =
            try {
                Thread.sleep(20_000)
                -1
            } catch (_: InterruptedException) {
                throw InterruptedIOException()
            }
    }

    protected fun texte(contenu: String) = ReponseEssai(corps = contenu.toByteArray().inputStream())

    protected fun verifierReussi(
        chaines: Int,
        bilan: Bilan,
        ignorees: Int = 0,
        films: Int = 0,
    ) = assertEquals(Bilan.Reussi(chaines, ignorees, films), bilan)
}
