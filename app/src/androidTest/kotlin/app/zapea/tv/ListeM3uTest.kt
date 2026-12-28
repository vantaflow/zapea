package app.zapea.tv

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.m3uFabriquee
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Moment
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.Passage
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.listes.Bilan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val IMPORT_MAX_MS = 30_000L

@RunWith(AndroidJUnit4::class)
class ListeM3uTest : EssaiListes() {
    private val adresse get() = "http://localhost:${http.port}/liste.m3u"

    private val petite =
        "#EXTM3U url-tvg=\"http://exemple.invalid/guide.xml\"\n" +
            "#EXTINF:-1 tvg-id=\"un.fr\" tvg-chno=\"7\" tvg-logo=\"http://exemple.invalid/1.png\" " +
            "group-title=\"Info\" catchup=\"append\" catchup-days=\"3\" catchup-source=\"?debut={utc}\",Une\n" +
            "http://exemple.invalid/1.ts\n" +
            "#EXTINF:-1,Sans adresse\n#EXTINF:-1,Deux\nhttp://exemple.invalid/2.ts\n"

    private suspend fun listePrete(): Long {
        reponses["/liste.m3u"] = { texte(petite) }
        val liste = donnees.ajouterListe("Ma liste", Acces.M3u(adresse))
        verifierReussi(2, importateur.importer(liste), ignorees = 1)
        return liste
    }

    @Test
    fun uneListeEstImporteeAvecTousSesChamps() =
        runBlocking {
            val liste = listePrete()
            val (une, deux) = donnees.chaines(liste, 0, 10)
            val lus = listOf(une.nom, une.groupe, une.numero, une.relecture, une.relectureJours)
            assertEquals(listOf("Une", "Info", 7, "append", 3), lus)
            val details = donnees.details(une.id)!!
            assertEquals("http://exemple.invalid/1.png", details.logo)
            assertEquals("un.fr", details.tvg)
            val revue = donnees.passage(une.id, moment = Moment(5_000, 9_000, 9_000)) as Passage.Libre
            assertTrue(revue.adresse, revue.adresse.endsWith("?debut=5"))
            assertEquals("http://exemple.invalid/2.ts", donnees.adresse(deux.id))
            assertEquals(listOf("http://exemple.invalid/guide.xml"), donnees.guide(liste)!!.adresses)
        }

    @Test
    fun tousLesEchecsGardentLAncienneListe() =
        runBlocking {
            val liste = listePrete()
            donnees.marquerFavori(donnees.chaines(liste, 1, 1).single().id, true)
            val echecs =
                mapOf(
                    texte("") to CauseEchec.VIDE,
                    texte("<html>") to CauseEchec.PAS_UNE_LISTE,
                    texte("#EXTM3U\n#EXTINF:-1,Une\n") to CauseEchec.AUCUNE_CHAINE,
                    ReponseEssai("403 Forbidden") to CauseEchec.REFUSE,
                    ReponseEssai(corps = m3uFabriquee(1_000), longueur = 9_000_000) to CauseEchec.COUPEE,
                )
            echecs.forEach { (reponse, raison) ->
                reponses["/liste.m3u"] = { reponse }
                assertEquals(Bilan.Echec(raison), importateur.importer(liste))
                assertEquals(listOf("Une", "Deux"), donnees.chaines(liste, 0, 10).map { it.nom })
                assertEquals(listOf("Deux"), donnees.favoris(liste).map { it.nom })
                assertEquals(1, donnees.guide(liste)!!.adresses.size)
            }
        }

    @Test
    fun testerNEcritRien() =
        runBlocking {
            val liste = listePrete()
            reponses["/liste.m3u"] = { ReponseEssai(corps = m3uFabriquee(500)) }
            var vues = 0
            verifierReussi(500, importateur.tester(Acces.M3u(adresse)) { vues = it })
            assertEquals(400, vues)
            assertEquals(2, donnees.chaines(liste, 0, 10).size)
        }

    @Test
    fun lesRedirectionsMarchentEtLesMauvaisCertificatsSontRefuses() =
        runBlocking {
            reponses["/liste.m3u"] = { texte(petite) }
            reponses["/vers-https"] = { ReponseEssai("302 Found", vers = "https://localhost:${https.port}/liste.m3u") }
            reponses["/vers-http"] = { ReponseEssai("302 Found", vers = "http://localhost:${http.port}/liste.m3u") }
            verifierReussi(2, importateur.tester(Acces.M3u("http://localhost:${http.port}/vers-https")), ignorees = 1)
            verifierReussi(2, importateur.tester(Acces.M3u("https://localhost:${https.port}/vers-http")), ignorees = 1)
            listOf("inconnu", "nom", "expire").forEach { nom ->
                serveurTls(nom).use { mauvais ->
                    val bilan = importateur.tester(Acces.M3u("https://localhost:${mauvais.port}/liste.m3u"))
                    assertEquals(nom, Bilan.Echec(CauseEchec.CERTIFICAT), bilan)
                    assertEquals(nom, 0, mauvais.demandes)
                }
            }
        }

    /** Garde-fou : un émulateur ne prouve pas les 30 secondes, réservées à la box. */
    @Test
    fun dixMilleChainesArriventEntieres() =
        runBlocking {
            reponses["/liste.m3u"] = { ReponseEssai(corps = m3uFabriquee(10_000)) }
            val liste = donnees.ajouterListe("Grande", Acces.M3u(adresse))
            val debut = SystemClock.elapsedRealtime()
            verifierReussi(10_000, importateur.importer(liste))
            val duree = SystemClock.elapsedRealtime() - debut
            println("ZAPEA import de 10 000 chaînes : $duree ms")
            assertTrue("$duree ms", duree < IMPORT_MAX_MS)
            assertEquals("Chaîne d'essai 10000 HD", donnees.chaines(liste, 9_999, 1).single().nom)
        }

    @Test
    fun unFichierEstImporteSansAdresse() =
        runBlocking {
            val liste = donnees.ajouterListe("Fichier", Acces.Fichier)
            assertEquals(Bilan.Echec(CauseEchec.A_RESSAISIR), importateur.importer(liste))
            verifierReussi(2, importateur.importer(liste, { petite.toByteArray().inputStream() }), ignorees = 1)
        }

    @Test
    fun uneAnnulationPendantUneAttenteGardeLAncienne() =
        runBlocking {
            val liste = listePrete()
            reponses["/liste.m3u"] = { ReponseEssai(corps = Lent()) }
            val import = launch(Dispatchers.IO) { importateur.importer(liste) }
            delay(1_000)
            withTimeout(4_000) { import.cancelAndJoin() }
            assertEquals(2, donnees.chaines(liste, 0, 10).size)
            reponses["/liste.m3u"] = { texte(petite) }
            verifierReussi(2, importateur.importer(liste), ignorees = 1)
        }
}
