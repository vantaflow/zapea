package app.zapea.tv

import android.content.Context
import android.view.KeyEvent
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.lecture.Constat
import app.zapea.tv.donnees.video
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.essai.ServeurEssai
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.lecture.LecteurMedia3
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

private const val S = 1_000L

/** Le vrai lecteur dans l'application entière : deux minutes de mire, chez un fournisseur qui accepte les sauts. */
@RunWith(AndroidJUnit4::class)
class EcranFilmReelTest : EssaiLecture() {
    private lateinit var vrai: LecteurMedia3

    private val fichier by lazy {
        val essais = InstrumentationRegistry.getInstrumentation().context.assets
        essais.open("essais/film.mkv").use { it.readBytes() }
    }
    private val videos = ServeurEssai({ fichier }, dureeMaxMs = 120_000)

    override fun vraiLecteur(contexte: Context): Lecteur = LecteurMedia3(contexte, journal::noter).also { vrai = it }

    @After
    fun arreterLesVideos() = videos.close()

    private fun attendreConstat(voulu: (Constat) -> Boolean) {
        var vu: Constat? = null
        val lire = { regle.runOnUiThread { vrai.constat() }.also { vu = it } }
        try {
            regle.waitUntil(20_000) { voulu(lire()) }
        } catch (e: Throwable) {
            throw AssertionError("$vu", e)
        }
    }

    @Test
    fun leFilmReprendAvanceSArreteEtSeCouvre() {
        appels[DRAMES] = { texte(films(1..3, ",\"container_extension\":\"mkv\"")) }
        appels["get_vod_info&vod_id=1"] = { texte("{\"info\":{\"duration_secs\":120},\"movie_data\":{}}") }
        val vers = "http://localhost:${videos.port}/essais/film.mkv"
        reponses["/movie/moi/code/1.mkv"] = { ReponseEssai("302 Found", vers = vers) }
        val liste = compte()
        val film = charger(liste)
        runBlocking { donnees.positions.garder(film.video(), 60 * S, 120 * S, false) }
        choisirLeCode()
        ouvrirFiche()
        attendreDit("film-lire", reprendreA(1))
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreConstat { it.imageAffichee && it.enLecture && it.positionMs in 55 * S..75 * S }
        attendreAbsent("voile-film")

        // Deux appuis, vingt secondes : la vidéo suit, puis s'arrête vraiment.
        attendreChoisi("video")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT, fois = 2)
        attendreConstat { it.enLecture && it.positionMs in 75 * S..100 * S }
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreConstat { !it.enLecture }
        regle.attendre("film-duree")

        // Un verrou posé là : plus de lecteur, plus de surface, donc plus de dernière image.
        verrouiller(liste, "Drames")
        attendreGrille(phrase(R.string.titre_verrouille))
        regle.onNodeWithTag("ecran-film").assertDoesNotExist()
    }
}
