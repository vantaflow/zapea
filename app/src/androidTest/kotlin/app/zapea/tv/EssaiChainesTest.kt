package app.zapea.tv

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.listes.Bilan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EssaiChainesTest : EssaiEcrans() {
    @Test
    fun unEnregistrementEnCoursLeDitSansRienOuvrir() {
        val base = "http://localhost:${http.port}"
        reponses["/liste"] = { texte("#EXTM3U\n#EXTINF:-1,Une\n$base/une.ts\n") }
        val film =
            runBlocking {
                assertTrue(importateur.ajouter("Ma liste", Acces.M3u("$base/liste")) is Bilan.Reussi)
                FauxEnregistrement(services.gardien, donnees.listes().single().id).also { assertTrue(it.accorde()) }
            }
        val recues = http.demandes
        regle.allerAuxEssais()
        regle.cliquer("mes-chaines")
        regle.attendre("occupe")
        regle.attendre("autres")
        assertTrue(regle.onAllNodesWithTag("aucune").fetchSemanticsNodes().isEmpty())
        assertEquals(recues, http.demandes)
        runBlocking { film.finir() }
    }

    @Test
    fun lesFormatsDeSesChainesSAffichentSansNomNiAdresse() {
        val base = "http://localhost:${http.port}"
        val octets = contexte.assets.open("essais/aac.ts").use { it.readBytes() }
        reponses["/secrete.ts"] = { ReponseEssai(corps = octets.inputStream(), longueur = octets.size.toLong()) }
        reponses["/liste"] = {
            texte("#EXTM3U\n#EXTINF:-1,NomUnique\n$base/secrete.ts\n#EXTINF:-1,NomMort\n$base/morte.ts\n")
        }
        runBlocking { assertTrue(importateur.ajouter("Ma liste", Acces.M3u("$base/liste")) is Bilan.Reussi) }
        regle.allerAuxEssais()
        regle.cliquer("mes-chaines")
        regle.waitUntil(60_000) { regle.onAllNodesWithTag("autres").fetchSemanticsNodes().isNotEmpty() }
        val resultats =
            regle.onAllNodesWithTag("resultat").fetchSemanticsNodes().joinToString("\n") { noeud ->
                val textes = noeud.config.getOrNull(SemanticsProperties.Text).orEmpty()
                textes.joinToString { it.text }
            }
        assertEquals(resultats, 2, resultats.lines().size)
        assertTrue(resultats, resultats.contains("H.264 640x360") && resultats.contains("AAC"))
        assertTrue(resultats, resultats.contains(regle.activity.getString(R.string.verdict_pas_de_reponse)))
        listOf("Nom", "secrete", "morte", "localhost").forEach { assertFalse(resultats, resultats.contains(it)) }
    }
}
