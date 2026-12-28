package app.zapea.tv

import android.view.SurfaceView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.essai.grossirMkv
import app.zapea.coeur.essai.grossirMp4
import app.zapea.coeur.essai.grossirTs
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.tv.donnees.Journal
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.essai.ServeurEssai
import app.zapea.tv.lecture.LecteurMedia3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

private const val S = 1_000L
private const val GROS = 9_000_000

/** Deux minutes de mire, lues par le vrai lecteur : départ, sauts, pause, et serveurs qui n'acceptent pas les sauts. */
@RunWith(AndroidJUnit4::class)
class LectureFilmTest {
    private val outils = InstrumentationRegistry.getInstrumentation()
    private lateinit var scene: ActivityScenario<MainActivity>
    private lateinit var surface: SurfaceView
    private lateinit var lecteur: LecteurMedia3

    /** Servis en entier, quelle que soit la demande : le serveur annonce la taille et ignore les sauts. */
    private val entiers = mutableMapOf<String, ByteArray>()
    private val serveur = ServeurEssai(::film, dynamique = ::entier, dureeMaxMs = 120_000)
    private val base get() = "http://localhost:${serveur.port}"

    private fun film(nom: String): ByteArray {
        val essais = outils.context.assets
        return essais.open("essais/$nom").use { it.readBytes() }
    }

    /** Huit secondes, comme une chaîne. */
    private fun chaine(): ByteArray {
        val essais = outils.targetContext.assets
        return essais.open("essais/aac.ts").use { it.readBytes() }
    }

    private fun entier(adresse: String): ReponseEssai? {
        val octets = entiers[adresse] ?: return null
        val annoncee = octets.size.toLong().takeIf { adresse != "/direct" }
        return ReponseEssai(corps = octets.inputStream(), longueur = annoncee)
    }

    @Before
    fun preparer() {
        scene = ActivityScenario.launch(MainActivity::class.java)
        scene.onActivity {
            surface = SurfaceView(it)
            it.setContentView(surface)
            lecteur = LecteurMedia3(it, { _, _ -> })
        }
    }

    @After
    fun fermer() {
        scene.onActivity { lecteur.fermer() }
        serveur.close()
        scene.close()
    }

    private fun essai(action: suspend () -> Unit) = runBlocking(Dispatchers.Main) { action() }

    private suspend fun attendre(voulu: (Constat) -> Boolean): Constat {
        repeat(400) {
            val lu = lecteur.constat()
            if (lu.panne != null) throw AssertionError("$lu")
            if (voulu(lu)) return lu
            delay(50)
        }
        throw AssertionError("${lecteur.constat()}")
    }

    private suspend fun ouvrir(
        adresse: String,
        departMs: Long = 0,
    ): Constat {
        lecteur.ouvrir(adresse, surface, depuisLeDebut = true, departMs = departMs)
        return attendre { it.imageAffichee && it.enLecture }
    }

    private fun verifierReprise(nom: String) =
        essai {
            val lu = ouvrir("$base/essais/$nom", 60 * S)
            assertTrue("$nom : $lu", lu.positionMs in 55 * S..70 * S)
            assertTrue("$nom : $lu", lu.dureeMs in 119 * S..121 * S)
            assertTrue("$nom : $lu", lu.deplacable)
        }

    @Test
    fun unMkvSOuvreOuIlAEteLaisse() = verifierReprise("film.mkv")

    @Test
    fun unMp4SOuvreOuIlAEteLaisse() = verifierReprise("film.mp4")

    /** À part : c'est le seul format dont la lecture n'était pas prouvée. */
    @Test
    fun unAviSOuvreOuIlAEteLaisse() = verifierReprise("film.avi")

    @Test
    fun avancerReculerEtPauseSontSuivis() =
        essai {
            ouvrir("$base/essais/film.mkv")
            assertTrue(lecteur.allerA(90 * S))
            attendre { it.positionMs in 90 * S..100 * S && it.enLecture }
            assertTrue(lecteur.allerA(20 * S))
            attendre { it.positionMs in 20 * S..30 * S && it.enLecture }
            lecteur.pause(true)
            val arrete = attendre { !it.enLecture }
            delay(1_500)
            // Le son finit de se caler, à quelques millisecondes ; en lecture, une seconde et demie serait passée.
            val ecart = lecteur.constat().positionMs - arrete.positionMs
            assertTrue("$ecart ms", ecart in 0..100)
            lecteur.pause(false)
            attendre { it.enLecture && it.positionMs > arrete.positionMs + 500 }
        }

    @Test
    fun leFilmVaJusquAuBoutEtLeDit() =
        essai {
            ouvrir("$base/essais/film.mp4", 116 * S)
            val fin = attendre { it.terminee }
            assertTrue("$fin", fin.positionMs >= 119 * S)
        }

    /** Sans cela, le lecteur irait chercher la durée ou l'index à la fin, et rien ne s'ouvrirait. */
    private fun verifierSansSauts(
        gros: ByteArray,
        adresse: String = "/gros",
    ) = essai {
        assertTrue("${gros.size}", gros.size > 8_000_000)
        entiers[adresse] = gros
        val lu = ouvrir("$base$adresse", 60 * S)
        assertTrue("$lu", lu.positionMs < 15 * S)
        assertFalse("$lu", lu.deplacable)
        assertFalse(lecteur.allerA(90 * S))
        // La lecture n'a pas bougé, et une seule connexion a suffi.
        attendre { it.enLecture && it.positionMs > lu.positionMs + 500 }
        assertTrue(lecteur.constat().positionMs < 20 * S)
        assertEquals(1, serveur.demandes)
    }

    @Test
    fun unGrosTsSansSautsSeLitDepuisLeDebut() = verifierSansSauts(grossirTs(chaine(), GROS))

    /** Ni sauts ni taille : rien ne le distingue du direct, sauf que c'est un film. */
    @Test
    fun unTsSansSautsNiTailleSeLitDUneSeuleConnexion() = verifierSansSauts(grossirTs(chaine(), GROS), "/direct")

    @Test
    fun unGrosMkvSansSautsSeLitDepuisLeDebut() {
        verifierSansSauts(grossirMkv(film("film.mkv"), GROS))
        essai { assertTrue(lecteur.constat().dureeMs in 119 * S..121 * S) }
    }

    @Test
    fun unGrosMp4SansSautsSeLitDepuisLeDebut() = verifierSansSauts(grossirMp4(film("film.mp4"), GROS))

    /** Le même fichier, chez un serveur qui accepte les sauts : rien n'est perdu. */
    @Test
    fun unGrosMkvAvecSautsReprendOuIlEtait() =
        essai {
            val gros = grossirMkv(film("film.mkv"), GROS)
            ServeurEssai({ gros }, dureeMaxMs = 120_000).use { complet ->
                val lu = ouvrir("http://localhost:${complet.port}/essais/film.mkv", 60 * S)
                assertTrue("$lu", lu.positionMs in 55 * S..70 * S && lu.deplacable)
                lecteur.fermer()
            }
        }

    @Test
    fun leDirectNeDemandeAucunMorceau() =
        essai {
            entiers["/direct"] = chaine()
            lecteur.ouvrir("$base/direct", surface)
            attendre { it.imageAffichee }
            assertEquals(emptyList<String>(), serveur.plages.toList())
            // Un gros fichier donné comme une chaîne : il s'ouvre aussi, une seule connexion suffit.
            lecteur.fermer()
            val avant = serveur.demandes
            entiers["/gros"] = grossirTs(chaine(), GROS)
            lecteur.ouvrir("$base/gros", surface)
            attendre { it.imageAffichee }
            assertEquals(avant + 1, serveur.demandes)
            assertEquals(emptyList<String>(), serveur.plages.toList())
        }

    /** D-9 : les erreurs de Media3 citent souvent l'adresse, donc les identifiants. */
    @Test
    fun unFilmEnPanneNEcritNiAdresseNiCode() =
        essai {
            val fichier = File(outils.targetContext.cacheDir, "essai-film.txt")
            fichier.delete()
            val journal = Journal(fichier)
            val bavard = LecteurMedia3(outils.targetContext, journal::noter)
            bavard.ouvrir("$base/movie/quelquun/code-invente/7.mkv", surface, depuisLeDebut = true, departMs = 60 * S)
            repeat(200) { if (bavard.constat().panne == null) delay(50) }
            assertEquals(Panne.RESEAU, bavard.constat().panne)
            bavard.fermer()
            val note = journal.lire()
            assertTrue(note, note.contains("Lecture : ERROR_CODE_IO"))
            listOf("localhost", "${serveur.port}", "quelquun", "code-invente", "7.mkv").forEach {
                assertFalse("$it dans $note", note.contains(it))
            }
        }
}
