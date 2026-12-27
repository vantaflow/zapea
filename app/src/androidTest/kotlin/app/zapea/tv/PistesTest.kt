package app.zapea.tv

import android.content.Context
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.essai.Constat
import app.zapea.coeur.essai.TypePiste
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.lecture.LecteurMedia3
import app.zapea.tv.listes.Bilan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Une vidéo à deux langues, qui dure huit secondes puis se rouvre : les choix doivent survivre à chaque reprise. */
@RunWith(AndroidJUnit4::class)
class PistesTest : EssaiEcrans() {
    private lateinit var vrai: LecteurMedia3
    private var demandes = 0

    override fun vraiLecteur(contexte: Context): Lecteur = LecteurMedia3(contexte).also { vrai = it }

    private fun constat(): Constat {
        var lu = Constat()
        regle.runOnUiThread { lu = vrai.constat() }
        return lu
    }

    private fun choisie(type: TypePiste): String? {
        val piste = constat().pistes.firstOrNull { it.type == type && it.choisie }
        return piste?.langue
    }

    private fun regarder(octets: ByteArray) {
        reponses["/v"] = {
            demandes++
            ReponseEssai(corps = octets.inputStream(), longueur = octets.size.toLong())
        }
        reponses["/liste"] = { texte("#EXTM3U\n#EXTINF:-1,Une\nhttp://localhost:${http.port}/v\n") }
        runBlocking {
            assertTrue(importateur.ajouter("Liste", Acces.M3u("http://localhost:${http.port}/liste")) is Bilan.Reussi)
            donnees.regler("droits_acceptes", "oui")
        }
        rouvrirEcrans()
        regle.attendre("chaine-choisi").performClick()
        regle.waitUntil(20_000) { constat().imageAffichee }
        regle.attendre("video").performClick()
        regle.cliquer("reglages")
        regle.attendre("son-et-image").assertIsDisplayed()
    }

    @Test
    fun langueEtSousTitresChangentToutDeSuiteEtTiennentApresUneCoupure() {
        val essais = InstrumentationRegistry.getInstrumentation().context.assets
        regarder(essais.open("essais/pistes.mkv").use { it.readBytes() })
        regle.attendre("son-0").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        regle.attendre("son-1").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.waitUntil(20_000) { choisie(TypePiste.SON) == "en" }

        regle.cliquer("texte-1")
        regle.waitUntil(20_000) { regle.onAllNodesWithTag("sous-titre").fetchSemanticsNodes().isNotEmpty() }
        regle.attendre("sous-titre").assertTextContains("Text in English")

        val avant = demandes
        regle.waitUntil(30_000) { demandes > avant && choisie(TypePiste.TEXTE) == "en" }
        assertTrue("${constat()}", choisie(TypePiste.SON) == "en")
        regle.attendre("sous-titre").assertTextContains("Text in English")

        regle.cliquer("texte-aucun")
        regle.waitUntil(20_000) { regle.onAllNodesWithTag("sous-titre").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun uneVideoAPisteUniqueLeDit() {
        regarder(contexte.assets.open("essais/aac.ts").use { it.readBytes() })
        regle.attendre("son-unique")
        regle.attendre("sous-titres-absents")
        regle.attendre("image-ajuste").assertIsFocused()
    }
}
