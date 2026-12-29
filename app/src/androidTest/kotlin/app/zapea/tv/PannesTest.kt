package app.zapea.tv

import android.content.Context
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.lecture.LecteurMedia3
import app.zapea.tv.listes.Bilan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections

/** Le vrai lecteur, devant un fournisseur qui tombe en panne de toutes les façons. */
@RunWith(AndroidJUnit4::class)
class PannesTest : EssaiEcrans() {
    private val demandes = Collections.synchronizedList(mutableListOf<String>())
    private val base get() = "http://localhost:${http.port}"

    override fun vraiLecteur(contexte: Context): Lecteur = LecteurMedia3(contexte, journal::noter)

    private fun repondre(
        chemin: String,
        reponse: () -> ReponseEssai,
    ) {
        reponses[chemin] = {
            demandes += chemin
            reponse()
        }
    }

    /** [avant] : une fois la liste ajoutée, avant de choisir la chaîne. */
    private fun commencer(
        acces: Acces,
        avant: suspend () -> Unit = {},
    ) {
        runBlocking {
            assertTrue(importateur.ajouter("Ma liste", acces) is Bilan.Reussi)
            donnees.regler("droits_acceptes", "oui")
            avant()
        }
        rouvrirEcrans()
        ouvrirChaines()
        regle.attendre("chaine-choisi").performClick()
    }

    /** Ouvre une chaîne et vérifie la cause affichée, puis le nombre exact de demandes. */
    private fun verifier(
        adresse: String,
        cause: Int,
        fois: Int,
    ) {
        reponses["/liste"] = { texte("#EXTM3U\n#EXTINF:-1,Une\n$adresse\n") }
        commencer(Acces.M3u("$base/liste"))
        regle.attendre("reessayer").assertIsFocused()
        regle.attendre("message-lecture").assertTextContains(regle.activity.getString(cause))
        assertEquals("$demandes", fois, demandes.size)
    }

    @Test
    fun uneErreurDuServeurATroisNouveauxEssais() {
        repondre("/v.ts") { ReponseEssai("503 Panne") }
        verifier("$base/v.ts", R.string.lecture_muette, 4)
    }

    @Test
    fun uneChaineAbsenteATroisNouveauxEssais() {
        repondre("/v.ts") { ReponseEssai("404 Absente") }
        verifier("$base/v.ts", R.string.lecture_muette, 4)
    }

    @Test
    fun unFluxFermeProprementEstRepris() {
        val octets = contexte.assets.open("essais/aac.ts").use { it.readBytes() }
        val debut = octets.copyOf(188 * 400)
        repondre("/v.ts") { ReponseEssai(corps = debut.inputStream()) }
        verifier("$base/v.ts", R.string.lecture_muette, 4)
    }

    @Test
    fun unRefusAUnSeulNouvelEssai() {
        repondre("/v.ts") { ReponseEssai("403 Refus") }
        verifier("$base/v.ts", R.string.arret_peut_etre, 2)
    }

    @Test
    fun unFormatIllisibleNEstPasRessaye() {
        val octets = ByteArray(100_000) { (it * 31 % 251).toByte() }
        repondre("/v.ts") { ReponseEssai(corps = octets.inputStream()) }
        verifier("$base/v.ts", R.string.lecture_format, 1)
    }

    @Test
    fun unGenreDAdresseInconnuNOuvreAucuneConnexion() = verifier("udp://239.0.0.1:1234", R.string.lecture_format, 0)

    /** [avant] : ce que dit le compte à l'ajout de la liste, puis [etat] après un refus. */
    private fun xtream(
        etat: String,
        cause: Int,
        avant: String = "\"auth\":1",
    ) {
        val code = "FauxCode${System.nanoTime()}"
        // Le premier appel, à l'ajout de la liste, doit réussir.
        var refus = false
        reponses["/player_api.php"] = {
            when {
                "live_streams" in it -> texte("[{\"stream_id\":7,\"name\":\"Une\"}]")
                "categories" in it -> texte("[]")
                else -> texte("{\"user_info\":{${if (refus) etat else avant}}}")
            }
        }
        repondre("/live/moi/$code/7.ts") {
            refus = true
            ReponseEssai("403 Refus")
        }
        commencer(Acces.Xtream("localhost:${http.port}", "moi", code))
        regle.attendre("reessayer")
        regle.attendre("message-lecture").assertTextContains(regle.activity.getString(cause))
        assertEquals(2, demandes.size)
        verifierAucuneTrace(contexte, code)
    }

    @Test
    fun leCompteDitQuIlEstComplet() =
        xtream("\"auth\":1,\"active_cons\":\"1\",\"max_connections\":\"1\"", R.string.arret_complet)

    @Test
    fun leCompteDitQuIlEstExpire() = xtream("\"auth\":1,\"status\":\"Expired\"", R.string.arret_expire)

    @Test
    fun leCompteActifEstSimplementRefuse() =
        xtream("\"auth\":1,\"active_cons\":0,\"max_connections\":2", R.string.arret_refus)

    @Test
    fun unRefusMetAJourLeNombreDePlaces() {
        val complet = "\"auth\":1,\"active_cons\":2,\"max_connections\":\"2\""
        xtream(complet, R.string.arret_complet, avant = "\"auth\":1,\"max_connections\":4")
        val permises = runBlocking { donnees.abonnement(donnees.listes().single().id).permises }
        assertEquals(2, permises)
    }

    /** Ni la vidéo, ni l'état du compte : le refus vient de l'application seule. */
    @Test
    fun unEnregistrementEnCoursNAppellePasLeFournisseur() {
        reponses["/player_api.php"] = {
            when {
                "live_streams" in it -> texte("[{\"stream_id\":7,\"name\":\"Une\"}]")
                "categories" in it -> texte("[]")
                else -> texte("{\"user_info\":{\"auth\":1,\"max_connections\":1}}")
            }
        }
        var recues = 0
        lateinit var film: FauxEnregistrement
        commencer(Acces.Xtream("localhost:${http.port}", "moi", "code")) {
            film = FauxEnregistrement(services.gardien, donnees.listes().single().id)
            assertTrue(film.accorde())
            recues = http.demandes
        }
        regle.attendre("reessayer").assertIsFocused()
        regle.attendre("message-lecture").assertTextContains(regle.activity.getString(R.string.arret_enregistrement))
        regle.cliquer("reessayer")
        regle.attendre("reessayer")
        Thread.sleep(500)
        assertEquals(recues, http.demandes)
        runBlocking { film.finir() }
    }

    @Test
    fun uneListeHlsSansExtensionEstReconnue() {
        val morceau = contexte.assets.open("essais/h264.ts").use { it.readBytes() }
        repondre("/morceau") { ReponseEssai(corps = morceau.inputStream(), longueur = morceau.size.toLong()) }
        val liste = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:20\n#EXTINF:20,\n/morceau\n#EXT-X-ENDLIST\n"
        repondre("/index.m3u8") { texte(liste) }
        repondre("/chaine") { ReponseEssai("302 Found", vers = "/index.m3u8") }
        reponses["/liste"] = { texte("#EXTM3U\n#EXTINF:-1,Une\n$base/chaine\n") }
        commencer(Acces.M3u("$base/liste"))
        regle.waitUntil(40_000) { "/morceau" in demandes }
        regle.waitUntil(40_000) { !regle.onAllNodesPresent("message-lecture") }
        assertFalse(regle.onAllNodesPresent("reessayer"))
    }
}
