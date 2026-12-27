package app.zapea.tv

import android.content.Context
import android.view.KeyEvent
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.Constat
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.lecture.LecteurMedia3
import app.zapea.tv.listes.Bilan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Le vrai lecteur, sur un faux fournisseur : de la touche à l'image. */
@RunWith(AndroidJUnit4::class)
class LectureChaineTest : EssaiEcrans() {
    private lateinit var vrai: LecteurMedia3
    private val demandes = mutableListOf<String>()

    override fun vraiLecteur(contexte: Context): Lecteur = LecteurMedia3(contexte).also { vrai = it }

    private fun video(chemin: String) {
        val octets = contexte.assets.open("essais/aac.ts").use { it.readBytes() }
        reponses[chemin] = {
            demandes += it
            ReponseEssai(corps = octets.inputStream(), longueur = octets.size.toLong())
        }
    }

    private fun commencer(acces: Acces) {
        runBlocking {
            assertTrue(importateur.ajouter("Ma liste", acces) is Bilan.Reussi)
            donnees.regler("droits_acceptes", "oui")
        }
        rouvrirEcrans()
        regle.attendre("chaine-choisi").performClick()
    }

    private fun constat(): Constat {
        var lu = Constat()
        regle.runOnUiThread { lu = vrai.constat() }
        return lu
    }

    private fun attendreImage(chemin: String) {
        val fin = System.nanoTime() + 20_000_000_000
        while (System.nanoTime() < fin) {
            if (demandes.lastOrNull()?.contains(chemin) == true && constat().imageAffichee) return
            Thread.sleep(20)
        }
        throw AssertionError("pas d'image pour $chemin : demandes $demandes, ${constat()}")
    }

    @Test
    fun dixZappingsAffichentLImageEnTroisSecondes() {
        val chaines = (1..3).joinToString("") { "#EXTINF:-1,C$it\nhttp://localhost:${http.port}/v$it.ts\n" }
        reponses["/liste"] = { texte("#EXTM3U\n$chaines") }
        (1..3).forEach { video("/v$it.ts") }
        commencer(Acces.M3u("http://localhost:${http.port}/liste"))
        attendreImage("/v1.ts")
        val durees =
            (1..10).map { i ->
                val attendue = "/v${i % 3 + 1}.ts"
                val debut = System.nanoTime()
                appuyer(KeyEvent.KEYCODE_DPAD_UP)
                attendreImage(attendue)
                (System.nanoTime() - debut) / 1_000_000
            }
        assertTrue("durées en ms : $durees", durees.count { it <= 3_000 } >= 9)
    }

    @Test
    fun uneChaineXtreamSeLitEtNeLaisseAucuneTrace() {
        val code = "FauxCode${System.nanoTime()}"
        reponses["/player_api.php"] = {
            when {
                "live_streams" in it -> texte("[{\"stream_id\":7,\"name\":\"Une\"}]")
                "categories" in it -> texte("[]")
                else -> texte("{\"user_info\":{\"auth\":1}}")
            }
        }
        video("/live/a%20b%26c/$code/7.ts")
        commencer(Acces.Xtream("localhost:${http.port}", "a b&c", code))
        attendreImage("/7.ts")
        verifierAucuneTrace(contexte, code)

        // Derrière une autre application, la connexion est rendue ; au retour, la chaîne revient.
        val scene = regle.activityRule.scenario
        scene.moveToState(Lifecycle.State.CREATED)
        assertEquals(0L, constat().positionMs)
        val avant = demandes.size
        scene.moveToState(Lifecycle.State.RESUMED)
        attendreImage("/7.ts")
        assertTrue(demandes.size > avant)
        regle.onNodeWithTag("message-lecture").assertDoesNotExist()
    }
}
