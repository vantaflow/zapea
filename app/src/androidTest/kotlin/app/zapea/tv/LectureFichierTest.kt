package app.zapea.tv

import android.os.SystemClock
import android.view.SurfaceView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.enregistrement.PAQUET
import app.zapea.coeur.enregistrement.nomEnregistrement
import app.zapea.coeur.enregistrement.nomPartie
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.tv.enregistrement.DossierApp
import app.zapea.tv.enregistrement.Ecriture
import app.zapea.tv.enregistrement.Relue
import app.zapea.tv.enregistrement.dossiersApp
import app.zapea.tv.lecture.LecteurMedia3
import app.zapea.tv.lecture.VideoEcrite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.Date

/** Moins de deux secondes de vidéo par partie : la lecture en traverse plusieurs. */
private const val PARTIE = 500L * PAQUET

/** Le vrai lecteur, sur de vrais fichiers qui se remplissent. La vidéo d'essai dure huit secondes. */
@RunWith(AndroidJUnit4::class)
class LectureFichierTest {
    private val contexte = InstrumentationRegistry.getInstrumentation().targetContext
    private val video = contexte.assets.open("essais/aac.ts").use { it.readBytes() }
    private val moitie = video.size / PAQUET / 2 * PAQUET
    private val nom = nomEnregistrement(880_002, Date())
    private lateinit var dossier: DossierApp
    private lateinit var ecriture: Ecriture
    private lateinit var scene: ActivityScenario<MainActivity>
    private lateinit var surface: SurfaceView
    private lateinit var lecteur: LecteurMedia3

    @Before
    fun preparer() {
        dossier = dossiersApp(contexte).first()
        ecriture = Ecriture(dossier, nom, PARTIE, placeGardee = 0, horloge = SystemClock::elapsedRealtime)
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
        ecriture.close()
        (1..20).forEach { dossier.effacer(nomPartie(nom, it)) }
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

    private suspend fun attendreImage() = attendre { it.imageAffichee && it.enLecture }

    /** Octet par octet, comme le moteur vidéo les reçoit. */
    private fun VideoEcrite.tout(): ByteArray {
        val lus = ByteArrayOutputStream()
        val tampon = ByteArray(10_007)
        while (true) {
            val nombre = lire(0, lus.size().toLong(), tampon, 0, tampon.size)
            if (nombre < 0) return lus.toByteArray()
            lus.write(tampon, 0, nombre)
        }
    }

    @Test
    fun leFichierQuiGranditSeLitPuisSeRelitEnEntier() =
        essai {
            // Ouvert avant le premier octet : il attend.
            lecteur.suivre(ecriture, 0, surface)
            delay(500)
            assertNull(lecteur.constat().panne)
            ecriture.ecrire(video, 0, moitie)
            attendreImage()
            // Tout ce qui est écrit a été montré : il attend encore, sans se croire à la fin.
            val arrete = attendre { !it.enLecture && it.positionMs > 2_500 }
            delay(1_000)
            assertTrue("$arrete", !lecteur.constat().terminee)
            ecriture.ecrire(video, moitie, video.size - moitie)
            ecriture.finir()
            val fin = attendre { it.terminee }
            assertTrue("$fin", fin.positionMs > 6_500)
            assertNull(ecriture.suiteDe(0))
            lecteur.fermer()

            val etat = ecriture.etat()
            assertTrue("$etat", etat.parties > 4)
            ecriture.close()
            Relue(dossiersApp(contexte).first(), nom, etat.parties, etat.coutures).use { relue ->
                assertArrayEquals(video, relue.tout())
                lecteur.suivre(relue, relue.direct(), surface)
                attendreImage()
                val relu = attendre { it.terminee }
                assertTrue("$relu", relu.positionMs > 6_500)
                lecteur.fermer()
            }
        }

    @Test
    fun aLaCoutureIlSArretePuisRepartJusteApres() =
        essai {
            // La même demi-vidéo deux fois : l'heure des images revient en arrière.
            ecriture.ecrire(video, 0, moitie)
            ecriture.coudre()
            ecriture.ecrire(video, 0, moitie)
            lecteur.suivre(ecriture, 0, surface)
            attendreImage()
            val premier = attendre { it.terminee }
            assertTrue("$premier", premier.positionMs in 2_500..5_000)
            val suite = ecriture.suiteDe(0)
            assertEquals(moitie.toLong(), suite)
            assertEquals(suite, ecriture.direct())

            lecteur.suivre(ecriture, suite!!, surface)
            attendreImage()
            ecriture.finir()
            val second = attendre { it.terminee }
            assertTrue("$second", second.positionMs in 2_500..5_000)
            assertNull(ecriture.suiteDe(suite))
        }

    @Test
    fun arreterLeLecteurNArretePasLEcriture() =
        essai {
            ecriture.ecrire(video, 0, moitie)
            lecteur.suivre(ecriture, 0, surface)
            attendreImage()
            // Le moteur attend la suite : son fil est interrompu en pleine attente.
            val debut = SystemClock.elapsedRealtime()
            lecteur.fermer()
            lecteur.attendreCoupure()
            val duree = SystemClock.elapsedRealtime() - debut
            assertTrue("$duree", duree < 2_000)
            delay(300)
            ecriture.ecrire(video, moitie, video.size - moitie)
            ecriture.finir()
            assertArrayEquals(video, ecriture.tout())
            // Un autre lecteur reprend en cours de route, à la première image complète.
            lecteur.suivre(ecriture, moitie.toLong(), surface)
            attendreImage()
            val fin = attendre { it.terminee }
            assertTrue("$fin", fin.positionMs > 2_000)
        }

    @Test
    fun unFichierDisparuDitUnePanneSansFermerLApplication() =
        essai {
            ecriture.ecrire(video, 0, moitie)
            ecriture.close()
            lecteur.suivre(ecriture, 0, surface)
            repeat(100) { if (lecteur.constat().panne == null) delay(50) }
            assertEquals(Panne.RESEAU, lecteur.constat().panne)
        }
}
