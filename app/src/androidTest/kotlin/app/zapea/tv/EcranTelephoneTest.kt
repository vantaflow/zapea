package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.m3uFabriquee
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.Future

@RunWith(AndroidJUnit4::class)
class EcranTelephoneTest : EssaiEcrans() {
    private val fil = Executors.newCachedThreadPool()

    private fun lu(nom: String): String {
        val noeud = regle.attendre(nom).fetchSemanticsNode()
        val textes = noeud.config.getOrNull(SemanticsProperties.Text).orEmpty()
        return textes.joinToString("") { it.text }
    }

    private fun code() = lu("code-telephone").filter { it.isDigit() }

    private fun ouvrirLaPage() {
        regle.cliquer("compris")
        regle.cliquer("telephone")
        regle.attendre("qr")
    }

    /** Joue le téléphone ; rend le code HTTP, ou 0 si la connexion est coupée. */
    private fun envoyer(
        chemin: String,
        corps: ByteArray,
        type: String = "application/x-www-form-urlencoded",
        code: String = code(),
    ): Future<Int> {
        val base = lu("adresse-telephone").removeSuffix("/")
        return fil.submit<Int> {
            val envoi = URL("$base$chemin").openConnection() as HttpURLConnection
            try {
                envoi.doOutput = true
                envoi.setFixedLengthStreamingMode(corps.size)
                envoi.setRequestProperty("Content-Type", type)
                envoi.setRequestProperty("X-Code", code)
                envoi.outputStream.use { it.write(corps) }
                envoi.responseCode
            } catch (_: IOException) {
                0
            } finally {
                envoi.disconnect()
            }
        }
    }

    private fun listes() = runBlocking { donnees.listes().filter { it.prete } }

    @Test
    fun uneAdresseDuTelephoneSAjouteSansToucherLaTele() {
        reponses["/liste.m3u"] = { ReponseEssai(corps = m3uFabriquee(300)) }
        ouvrirLaPage()
        val envoi = envoyer("/liste", "type=M3U&adresse=localhost%3A${http.port}%2Fliste.m3u".toByteArray())
        regle.attendre("ajouter")
        assertEquals(200, envoi.get())
        assertEquals(300, listes().single().chaines)
    }

    @Test
    fun unCompteRefuseSeCorrigeSurLaTele() {
        reponses["/player_api.php"] = { texte("{\"user_info\":{\"auth\":0}}") }
        ouvrirLaPage()
        val champs = "type=XTREAM&serveur=localhost%3A${http.port}&utilisateur=moi&code=FauxCodeTelephone"
        envoyer("/liste", champs.toByteArray())
        regle.attendre("corriger")
        verifierMessage(R.string.echec_refuse)
        assertTrue(listes().isEmpty())
        verifierAucuneTrace(contexte, "FauxCodeTelephone")
        regle.cliquer("corriger")
        regle.attendre("utilisateur").assertTextContains("moi", substring = true)
        regle.attendre("serveur").assertTextContains("${http.port}", substring = true)
    }

    @Test
    fun unFichierPasseSansLaisserDeTrace() {
        val code = "FauxCode${System.nanoTime()}"
        val fichier = m3uFabriquee(2_000, "http://exemple.invalid/$code").readBytes()
        ouvrirLaPage()
        val envoi = envoyer("/fichier", fichier, "application/octet-stream")
        regle.attendre("ajouter")
        assertEquals(200, envoi.get())
        assertEquals(2_000, listes().single().chaines)
        verifierAucuneTrace(contexte, code)
    }

    @Test
    fun cinqCodesFauxDemandentUnNouveauCode() {
        ouvrirLaPage()
        val premier = code()
        val faux = if (premier == "000000") "111111" else "000000"
        repeat(5) { assertEquals(403, envoyer("/code", ByteArray(0), code = faux).get()) }
        verifierMessage(R.string.codes_faux)
        regle.cliquer("nouveau-code")
        regle.attendre("qr")
        assertNotEquals(premier, code())
    }

    @Test
    fun quitterFermeLaPageEtUneAutreAdresseChangeLeCode() {
        adressesTelephone = adressesTelephone + adressesTelephone
        ouvrirLaPage()
        val premiere = lu("adresse-telephone")
        val premier = code()
        regle.cliquer("autre-adresse")
        regle.waitUntil(20_000) { lu("adresse-telephone") != premiere }
        assertNotEquals(premier, code())
        val ports = listOf(premiere, lu("adresse-telephone")).map { URL(it).port }
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("type-M3U")
        ports.forEach { port ->
            val ouvert = runCatching { Socket("127.0.0.1", port).close() }.isSuccess
            assertTrue("port $port encore ouvert", !ouvert)
        }
    }

    @Test
    fun sansReseauLaTeleLeDit() {
        adressesTelephone = emptyList()
        regle.cliquer("compris")
        regle.cliquer("telephone")
        verifierMessage(R.string.telephone_sans_reseau)
        regle.onNodeWithTag("qr").assertDoesNotExist()
    }
}
