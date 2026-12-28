package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.xtreamFabrique
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.listes.Bilan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val COMPTE =
    "{\"user_info\":{\"auth\":1,\"status\":\"Active\"}," +
        "\"server_info\":{\"timezone\":\"Europe/Paris\"}}"
private const val GROUPES = "[{\"category_id\":\"1\",\"category_name\":\"Info\"}]"

@RunWith(AndroidJUnit4::class)
class CompteXtreamTest : EssaiListes() {
    private val appels = mutableMapOf<String?, () -> ReponseEssai>()
    private val vus = mutableListOf<String>()
    private val acces get() = Acces.Xtream("localhost:${http.port}", "moi & toi", "c@de/é")

    @Before
    fun fournisseur() {
        appels[null] = { texte(COMPTE) }
        appels["get_live_categories"] = { texte(GROUPES) }
        appels["get_live_streams"] = { ReponseEssai(corps = xtreamFabrique(300)) }
        reponses["/player_api.php"] = { adresse ->
            vus += adresse
            val action = adresse.substringAfter("&action=", "").ifEmpty { null }
            appels.getValue(action)()
        }
    }

    private suspend fun comptePret(): Long {
        val liste = donnees.ajouterListe("Mon compte", acces)
        verifierReussi(300, importateur.importer(liste))
        return liste
    }

    @Test
    fun unCompteValableEstImporteEnEntier() =
        runBlocking {
            val liste = comptePret()
            val une = donnees.chaines(liste, 0, 1).single()
            val lus = listOf(une.nom, une.groupe, une.numero, une.relecture, une.relectureJours)
            assertEquals(listOf("Chaîne 1", "Info", 1, "xtream", 7), lus)
            val identifiants = listOf("moi%20%26%20toi", "c%40de%2F%C3%A9").joinToString("/")
            assertEquals("http://localhost:${http.port}/live/$identifiants/1.ts", donnees.adresse(une.id))
            assertEquals("http://exemple.invalid/1.png", donnees.details(une.id)!!.logo)
            val guide = donnees.guide(liste)!!
            assertEquals("Europe/Paris", guide.fuseau)
            assertTrue(guide.adresses.single().startsWith("http://localhost:${http.port}/xmltv.php?"))
            assertTrue(vus.all { it.contains("name=moi+%26+toi&") && it.contains("word=c%40de%2F%C3%A9") })
        }

    @Test
    fun unMauvaisMotDePasseEstReconnuEtNeChangeRien() =
        runBlocking {
            val liste = comptePret()
            val refus =
                listOf(
                    CauseEchec.REFUSE to { texte("{\"user_info\":{\"auth\":0}}") },
                    CauseEchec.EXPIRE to { texte("{\"user_info\":{\"auth\":1,\"status\":\"Expired\"}}") },
                    CauseEchec.REFUSE to { ReponseEssai("401 Unauthorized") },
                )
            refus.forEach { (cause, refuse) ->
                appels[null] = refuse
                assertEquals(Bilan.Echec(cause), importateur.tester(acces))
                assertEquals(Bilan.Echec(cause), importateur.importer(liste))
                assertEquals(300, donnees.chaines(liste, 0, 1_000).size)
            }
        }

    private fun dire(connexions: String) {
        appels[null] = { texte("{\"user_info\":{\"auth\":1,\"max_connections\":$connexions}}") }
    }

    @Test
    fun leNombreDeVideosPermisesSuitCeQueDitLeCompte() =
        runBlocking {
            dire("\"2\"")
            val liste = comptePret()

            suspend fun permises() = donnees.abonnement(liste).permises
            assertEquals(2, permises())
            // Zéro, ou rien : on ne sait plus, donc une seule.
            listOf("0", "null").forEach {
                dire("4")
                verifierReussi(300, importateur.importer(liste))
                assertEquals(4, permises())
                dire(it)
                verifierReussi(300, importateur.importer(liste))
                assertEquals(it, 1, permises())
            }
            dire("3")
            verifierReussi(300, importateur.importer(liste))
            // Une mise à jour ratée n'apprend rien : le dernier nombre reste.
            listOf("{\"user_info\":{\"auth\":0,\"max_connections\":1}}", "<html>").forEach {
                appels[null] = { texte(it) }
                assertTrue(it, importateur.importer(liste) is Bilan.Echec)
                assertEquals(it, 3, permises())
            }
            rouvrir()
            assertEquals(3, permises())
        }

    @Test
    fun uneReponseCoupeeOuInutilisableGardeLAncienneListe() =
        runBlocking {
            val liste = comptePret()
            appels.keys.toList().forEach { action ->
                val bonne = appels.getValue(action)
                listOf("<html>", "[{\"a\":1},").forEach { mauvaise ->
                    appels[action] = { texte(mauvaise) }
                    assertTrue("$action $mauvaise", importateur.importer(liste) is Bilan.Echec)
                    assertEquals(300, donnees.chaines(liste, 0, 1_000).size)
                }
                appels[action] = bonne
            }
        }

    @Test
    fun quelquesEntreesAbimeesSontIgnoreesEtComptees() =
        runBlocking {
            val bonnes = List(97) { "{\"stream_id\":$it,\"name\":\"C$it\"}" }
            appels["get_live_streams"] = { texte((bonnes + List(3) { "{abime}" }).joinToString(",", "[", "]")) }
            val liste = donnees.ajouterListe("Mon compte", acces)
            verifierReussi(97, importateur.importer(liste), ignorees = 3)
        }

    @Test
    fun lesRedirectionsGardentLesIdentifiantsEtLesMauvaisCertificatsSontRefuses() =
        runBlocking {
            val api = reponses.getValue("/player_api.php")
            var deplacer = true
            reponses["/player_api.php"] = { adresse ->
                val vers = "https://localhost:${https.port}/ailleurs$adresse"
                if (deplacer) ReponseEssai("302 Found", vers = vers) else api(adresse)
            }
            reponses["/ailleurs/player_api.php"] = api
            verifierReussi(300, importateur.tester(acces))
            assertEquals(3, vus.size)
            deplacer = false
            listOf("inconnu", "nom", "expire").forEach { nom ->
                serveurTls(nom).use { mauvais ->
                    val compte = Acces.Xtream("https://localhost:${mauvais.port}", "moi", "code")
                    assertEquals(nom, Bilan.Echec(CauseEchec.CERTIFICAT), importateur.tester(compte))
                    assertEquals(nom, 0, mauvais.demandes)
                }
            }
        }

    @Test
    fun unLienDeFournisseurDevientUnCompteSiLeCompteRepond() =
        runBlocking {
            val champs = listOf("username" to "moi+%26+toi", "password" to "c%40de%2F%C3%A9")
            val suite = champs.joinToString("&") { (nom, valeur) -> "$nom=$valeur" }
            val lien = Acces.M3u("http://localhost:${http.port}/get.php?$suite")
            // Comme un vrai fournisseur : le lien est refusé, le compte marche.
            reponses["/get.php"] = { ReponseEssai("884 Refus") }
            verifierReussi(300, importateur.tester(lien))
            verifierReussi(300, importateur.ajouter("Liste", lien))
            assertEquals(TypeListe.XTREAM, donnees.listes().single().type)

            // Sans compte derrière, le lien reste une liste M3U ordinaire.
            reponses["/player_api.php"] = { ReponseEssai("404 Absent") }
            reponses["/get.php"] = { texte("#EXTM3U\n#EXTINF:-1,A\nhttp://x.invalid/a\n") }
            verifierReussi(1, importateur.ajouter("Autre", lien))
            assertEquals(TypeListe.M3U, donnees.listes().last().type)
        }
}
