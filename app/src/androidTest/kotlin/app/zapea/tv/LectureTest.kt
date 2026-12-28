package app.zapea.tv

import android.view.SurfaceView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.Cause
import app.zapea.coeur.essai.Jugement
import app.zapea.coeur.essai.Verdict
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.TypePiste
import app.zapea.tv.essai.Essai
import app.zapea.tv.essai.ServeursEssai
import app.zapea.tv.essai.essayer
import app.zapea.tv.essai.essayerChaines
import app.zapea.tv.essai.observer
import app.zapea.tv.lecture.LecteurMedia3
import app.zapea.tv.lecture.decodeurs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LectureTest {
    private lateinit var scene: ActivityScenario<MainActivity>
    private lateinit var activite: MainActivity
    private lateinit var surface: SurfaceView
    private lateinit var serveurs: ServeursEssai

    @Before
    fun preparer() {
        scene = ActivityScenario.launch(MainActivity::class.java)
        scene.onActivity {
            activite = it
            surface = SurfaceView(it)
            it.setContentView(surface)
        }
        serveurs = ServeursEssai(activite)
    }

    @After
    fun fermer() {
        serveurs.close()
        scene.close()
    }

    private fun juge(essai: Essai): Jugement {
        val lecteur = LecteurMedia3(activite, { _, _ -> })
        val jugement = runBlocking(Dispatchers.Main) { essayer(essai, serveurs, lecteur, surface) { true } }
        if (jugement.verdict != Verdict.LU) throw AssertionError("$essai : $jugement, ${lecteur.constat()}")
        return jugement
    }

    @Test
    fun h264EtAacSontLus() {
        assertEquals(Jugement(Verdict.LU), juge(Essai.H264))
        assertEquals(Jugement(Verdict.LU), juge(Essai.AAC))
    }

    @Test
    fun leTexteIntegreSAffiche() {
        assertEquals(Jugement(Verdict.LU), juge(Essai.SOUS_TITRES))
    }

    @Test
    fun chaqueSonEstReconnuMemeSIlNEstPasLu() {
        listOf(Essai.MP2, Essai.AC3, Essai.EAC3).forEach { essai ->
            val adresse = serveurs.adresses(essai).single()
            val constat =
                runBlocking(Dispatchers.Main) {
                    observer(LecteurMedia3(activite, { _, _ -> }), surface, adresse, essai.attendu) { true }
                }
            assertTrue("$essai : $constat", constat.pistes.any { it.type == TypePiste.SON })
        }
    }

    @Test
    fun lesRedirectionsEntreHttpEtHttpsMarchent() {
        assertEquals(Jugement(Verdict.LU), juge(Essai.VERS_HTTPS))
        assertEquals(Jugement(Verdict.LU), juge(Essai.VERS_HTTP))
    }

    @Test
    fun chaqueMauvaisCertificatEstRefuseAvantTouteDemande() {
        serveurs.refuses.forEach { (nom, serveur) ->
            val constat =
                runBlocking(Dispatchers.Main) {
                    val adresse = "https://localhost:${serveur.port}/essais/aac.ts"
                    observer(LecteurMedia3(activite, { _, _ -> }), surface, adresse, Essai.AAC.attendu) { true }
                }
            assertEquals(nom, Panne.CERTIFICAT, constat.panne)
            assertEquals(nom, 0, serveur.demandes)
        }
        assertEquals(Jugement(Verdict.LU), juge(Essai.CERTIFICATS))
    }

    @Test
    fun uneFabriqueDeDecodeursAjouteeEstUtilisee() {
        var utilisee = false
        val lecteur =
            LecteurMedia3(activite, { _, _ -> }) { gestion, video, audio, texte, donnees ->
                utilisee = true
                decodeurs(activite).createRenderers(gestion, video, audio, texte, donnees)
            }
        val jugement = runBlocking(Dispatchers.Main) { essayer(Essai.H264, serveurs, lecteur, surface) { true } }
        assertTrue(utilisee)
        assertEquals(Jugement(Verdict.LU), jugement)
    }

    private fun essayer(adresses: List<String>) =
        runBlocking(Dispatchers.Main) {
            val lecteur = LecteurMedia3(activite, { _, _ -> })
            essayerChaines(adresses, lecteur, surface)
        }

    @Test
    fun uneAdresseDUnGenreInconnuEstJugeeSansArreterLApplication() {
        val adresses = listOf("rtsp://localhost:1/direct", "http://localhost:1/direct.mpd", "nimporte quoi")
        val resultats = essayer(adresses)
        resultats.forEach { assertFalse(it.toString(), it.jugement.verdict == Verdict.LU) }
    }

    @Test
    fun uneChaineEssayeeNeLaisseAucuneTrace() {
        val code = "faux-code-${System.nanoTime()}"
        val bonne = serveurs.adresses(Essai.AAC).single() + "?username=quelquun&password=$code"
        val morte = "http://localhost:1/live/quelquun/$code/1.ts"
        val resultats = essayer(listOf(bonne, morte))

        assertEquals(Jugement(Verdict.LU), resultats[0].jugement)
        assertEquals(Jugement(Verdict.PAS_DE_REPONSE, Cause.RESEAU), resultats[1].jugement)
        assertFalse(resultats.toString().contains(code))
        verifierAucuneTrace(activite, code)
        val journal = (activite.application as Zapea).journal.lire()
        assertTrue(journal, journal.contains("Lecture : ERROR_CODE_IO"))
    }
}
