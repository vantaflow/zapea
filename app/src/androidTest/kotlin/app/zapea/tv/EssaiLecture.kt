package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.listes.Sorte
import app.zapea.tv.donnees.Titre
import app.zapea.tv.donnees.Video
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before

/** Un film ou un épisode à l'écran, avec une fausse vidéo de 90 minutes qui accepte les sauts. */
abstract class EssaiLecture : EssaiFilms() {
    protected companion object {
        const val MINUTE = 60_000L
        const val DRAMES = "get_vod_streams&category_id=5"
    }

    @Before
    fun video() {
        lecteur.deplacable = true
        lecteur.dureeMs = 90 * MINUTE
    }

    /** Le catalogue déjà lu, comme après une première visite de l'écran des films. */
    protected fun charger(
        liste: Long,
        nom: String = "Drames",
        sorte: Sorte = Sorte.FILM,
    ): Titre =
        runBlocking {
            services.films.rafraichir()
            val ligne = categorie(liste, nom, sorte)
            services.films.ouvrir(ligne.id).join()
            donnees.films.page(ligne.id, 0, 1).single()
        }

    protected fun garder(
        video: Video,
        minutes: Long,
    ) = runBlocking { donnees.positions.garder(video, minutes * MINUTE, 90 * MINUTE, false) }

    protected fun choisirLeCode() = runBlocking { services.parental.choisir("0042", null)!! }

    protected fun verrouiller(
        liste: Long,
        nom: String,
        sorte: Sorte = Sorte.FILM,
    ) = runBlocking { donnees.verrouillerCategorie(categorie(liste, nom, sorte).id) }

    protected fun attendreChoisi(nom: String) =
        try {
            regle.waitUntil(20_000) { runCatching { regle.onNodeWithTag(nom).assertIsFocused() }.isSuccess }
        } catch (e: Throwable) {
            throw AssertionError("$nom n'est pas choisi", e)
        }

    protected fun ouvrirFiche() {
        ouvrirFilms()
        ouvrirPremierFilm()
    }

    /** Première affiche de la première catégorie : « Film 1 ». */
    protected fun ouvrirPremierFilm() {
        attendreGrille("Drames (3)")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 1")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-nom", "Film 1")
        attendreChoisi("film-lire")
    }

    /** Depuis l'accueil, où aucune rangée de chaînes ne s'intercale : le compte n'en a qu'une. */
    protected fun reprendreDepuisLAccueil() {
        ouvrirAccueil()
        regle.attendre("carte-film-choisie")
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("accueil-films")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    protected fun attendreOuvertures(nombre: Int) {
        try {
            regle.waitUntil(20_000) { lecteur.ouvertes.size >= nombre }
        } catch (e: Throwable) {
            throw AssertionError("attendu $nombre, ouvertes ${lecteur.ouvertes}", e)
        }
        regle.waitForIdle()
        assertEquals("${lecteur.ouvertes}", nombre, lecteur.ouvertes.size)
        assertFalse("deux flux en même temps", lecteur.doublee)
    }

    /** Une autre application passe devant, le temps de [pendant], puis rend l'écran. Rien ne s'est ouvert derrière. */
    protected fun derriere(pendant: Long) {
        val scenario = regle.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        val avant = lecteur.ouvertes.size
        assertFalse(lecteur.ouvert)
        Thread.sleep(pendant)
        assertEquals("${lecteur.ouvertes}", avant, lecteur.ouvertes.size)
        scenario.moveToState(Lifecycle.State.RESUMED)
        regle.waitForIdle()
        Thread.sleep(1_000)
        attendreOuvertures(avant)
    }

    /** La vidéo en est là, et continue. [fin] : elle vient d'arriver au bout. */
    protected fun avancerA(
        minutes: Long,
        fin: Boolean = false,
    ) {
        val la = Constat(imageAffichee = true, enLecture = true, ratio = 16f / 9, positionMs = minutes * MINUTE)
        regle.runOnUiThread { lecteur.emettre(la.copy(terminee = fin)) }
        regle.waitForIdle()
    }

    /** Tout ce qui est écrit ou dit à l'écran, même caché au lecteur d'écran. */
    protected fun toutLu(): String {
        val tous = regle.onAllNodes(SemanticsMatcher("tout") { true }, useUnmergedTree = true)
        return tous.fetchSemanticsNodes().joinToString("\n") { noeud ->
            val textes = noeud.config.getOrNull(SemanticsProperties.Text)
            val dits = noeud.config.getOrNull(SemanticsProperties.ContentDescription)
            (textes.orEmpty().map { it.text } + dits.orEmpty()).joinToString()
        }
    }

    protected fun reprendreA(minutes: Int): String =
        phrase(R.string.reprendre_a, phrase(R.string.duree_minutes, minutes))
}
