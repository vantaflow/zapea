package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Sorte
import app.zapea.tv.donnees.Titre
import app.zapea.tv.donnees.video
import app.zapea.tv.listes.BilanFiche
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Une série : ses épisodes à l'écran, la suite proposée, et ce qui a déjà été vu. */
@RunWith(AndroidJUnit4::class)
class EcranLectureSerieTest : EssaiLecture() {
    private val fiches get() = vus.count { "get_series_info" in it }

    private fun ouvrirSerie() {
        ouvrirFilms()
        attendreGrille("Drames (3)")
        regle.cliquer("sorte-series")
        attendreGrille("Feuilletons (1)")
        regle.cliquer("titre-choisi")
        attendreDit("film-nom", "Une série")
        attendreChoisi("saisons")
    }

    private fun videoDe(
        serie: Titre,
        numero: Int,
    ) = runBlocking {
        val fiche = (services.films.fiche(serie) as BilanFiche.Serie).fiche
        serie.video(fiche.episodes.first { it.saison == 1 && it.numero == numero })
    }

    /** « Épisode suivant dans… », quel que soit le nombre de secondes. */
    private val rebours get() = phrase(R.string.suite_dans, 7).substringBefore('7')

    /** Une minute vraiment regardée : la suite peut alors partir seule. */
    private fun finirApresUneMinute() {
        regardeMs += 2 * MINUTE
        avancerA(90, fin = true)
    }

    private fun place(nom: String) = regle.attendre(nom).fetchSemanticsNode().boundsInRoot

    private fun attendreEpisode(texte: String) =
        regle.waitUntil(20_000) { textes("episode-choisi").singleOrNull()?.contains(texte) == true }

    @Test
    fun lEpisodeSuivantSeProposeEtSAnnule() {
        compte()
        ouvrirSerie()
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        assertTrue("${lecteur.ouvertes}", "/series/moi/code/11." in lecteur.ouvertes.last())
        attendreDit("film-titre", "E11")

        // Vu en un instant : la suite se propose, mais ne part pas seule.
        avancerA(90, fin = true)
        attendreDit("suite-titre", phrase(R.string.suite))
        attendreDit("suite-nom", "E12")
        assertFalse(lecteur.ouvert)
        // Le nom de la série n'est écrit qu'une fois.
        assertEquals("Une série", lire("film-voile-nom"))
        assertEquals(phrase(R.string.avec_point, phrase(R.string.saison_episode, 1, 1), "E11"), lire("film-voile-ici"))
        attendreChoisi("suite-lancer")
        regle.controlerLesNoms("épisode suivant")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(2)
        assertTrue("${lecteur.ouvertes}", "/series/moi/code/12." in lecteur.ouvertes.last())

        // D'une saison à la suivante, puis « Annuler » : la fiche, sur l'épisode quitté.
        avancerA(90, fin = true)
        attendreDit("suite-nom", "E21")
        regle.souris("suite-annuler")
        attendreEpisode("E12")
        attendreEpisode(phrase(R.string.vu))
        attendreOuvertures(2)
        assertEquals(1, fiches)
    }

    /** Le compte à rebours n'ouvre rien derrière une autre application, même avec le code donné pour la série. */
    @Test
    fun leCompteAReboursSArreteDerriereUneAutreApplication() {
        val liste = compte()
        val serie = charger(liste, "Feuilletons", Sorte.SERIE)
        garder(videoDe(serie, 1), 30)
        choisirLeCode()
        verrouiller(liste, "Feuilletons", Sorte.SERIE)
        reprendreDepuisLAccueil()
        regle.attendre("code-1")
        taper("0042")
        attendreOuvertures(1)
        finirApresUneMinute()
        attendreDit("suite-titre", rebours)
        derriere(pendant = 12_000)
        regle.attendre("accueil")
        assertFalse("Une série" in toutLu())
    }

    /** Sur une télé comme sur un petit écran, même avec des noms qui prennent toute la place. */
    @Test
    fun lEncartNeCouvreJamaisLeTexte() {
        val long = "vraiment très longue ".repeat(8)
        val episodes = (1..2).joinToString(",") { "{\"id\":3$it,\"episode_num\":$it,\"title\":\"Suite $long\"}" }
        appels["get_series&category_id=5"] = { texte("[{\"series_id\":7,\"name\":\"Une série $long\"}]") }
        appels["get_series_info&series_id=7"] = { texte("{\"info\":[],\"episodes\":{\"1\":[$episodes]}}") }
        compte()
        ouvrirSerie()
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        avancerA(90, fin = true)
        regle.attendre("suite")
        regle.waitForIdle()
        val (encart, nom, ici) = listOf("suite", "film-voile-nom", "film-voile-ici").map { place(it) }
        assertFalse("$encart sur $nom", encart.overlaps(nom))
        assertFalse("$encart sur $ici", encart.overlaps(ici))
        assertTrue("$nom puis $ici", nom.height > 0 && ici.height > 0 && ici.top >= nom.bottom)
        regle.attendre("suite-annuler").assertIsDisplayed()
    }

    /** DC-27 : trois épisodes au plus partent seuls ; ensuite, il faut quelqu'un devant l'écran. */
    @Test
    fun auQuatriemeEpisodeLaSuiteAttendUneReponse() {
        val episodes = (1..6).joinToString(",") { "{\"id\":3$it,\"episode_num\":$it,\"title\":\"N$it\"}" }
        appels["get_series_info&series_id=7"] = { texte("{\"info\":[],\"episodes\":{\"1\":[$episodes]}}") }
        compte()
        ouvrirSerie()
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        repeat(3) { deja ->
            finirApresUneMinute()
            attendreDit("suite-titre", rebours)
            attendreOuvertures(deja + 2)
        }
        finirApresUneMinute()
        attendreDit("suite-titre", phrase(R.string.toujours_la))
        attendreDit("suite-nom", "N5")
        attendreDit("suite-annuler", phrase(R.string.suite_arreter))
        regle.controlerLesNoms("toujours là")
        Thread.sleep(12_000)
        attendreOuvertures(4)

        // La réponse vaut pour trois autres.
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(5)
        finirApresUneMinute()
        attendreDit("suite-titre", rebours)
    }

    @Test
    fun leBandeauMeneAuxEpisodesEtAuSuivant() {
        compte()
        ouvrirSerie()
        regle.cliquer("episode-choisi")
        attendreOuvertures(1)
        commander("film-suivant")
        attendreOuvertures(2)
        assertTrue("${lecteur.ouvertes}", "/series/moi/code/12." in lecteur.ouvertes.last())
        avancerA(20)
        commander("film-episodes")
        attendreEpisode("E12")
        assertFalse(lecteur.ouvert)
        // Le bouton principal suit l'épisode choisi.
        attendreDit("film-lire", phrase(R.string.reprendre_episode, 2, phrase(R.string.duree_minutes, 20)))
        regle.cliquer("film-debut")
        attendreOuvertures(3)
        assertEquals(0L, lecteur.departs.last())
    }

    /** Vu à 95 % ; en dessous, l'épisode se reprend. */
    @Test
    fun vuEtAvancementSeVoientDansLesSaisons() {
        val serie = charger(compte(), "Feuilletons", Sorte.SERIE)
        garder(videoDe(serie, 1), 86)
        garder(videoDe(serie, 2), 30)
        ouvrirSerie()
        attendreEpisode("E12")
        attendreDit("film-lire", phrase(R.string.reprendre_episode, 2, phrase(R.string.duree_minutes, 30)))
        assertTrue("${textes("episode")}", textes("episode").single().contains(phrase(R.string.vu)))
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreDit("film-lire", phrase(R.string.regarder_episode, 1))
        // Le lecteur d'écran l'apprend aussi.
        attendreDit("saisons", phrase(R.string.vu))
        regle.controlerLesNoms("saisons avec avancement")
    }

    /** Reprise de l'accueil : la fiche de la série n'est lue qu'une fois la connexion de l'épisode rendue. */
    @Test
    fun unEpisodeReprisDeLAccueilProposeAussiLaSuite() {
        val serie = charger(compte(), "Feuilletons", Sorte.SERIE)
        garder(videoDe(serie, 1), 30)
        vus.clear()
        reprendreDepuisLAccueil()
        attendreOuvertures(1)
        assertEquals(listOf(30 * MINUTE), lecteur.departs)
        assertTrue("$vus", vus.isEmpty())
        avancerA(90, fin = true)
        attendreDit("suite-nom", "E12")
        assertEquals(1, fiches)
    }

    /** Verrouillée avec son code donné : l'accord suit l'épisode suivant, et un verrou ne laisse aucun nom. */
    @Test
    fun lAccordSuitLaSerieEtSArreteLa() {
        val liste = compte()
        val serie = charger(liste, "Feuilletons", Sorte.SERIE)
        garder(videoDe(serie, 1), 30)
        choisirLeCode()
        verrouiller(liste, "Feuilletons", Sorte.SERIE)
        reprendreDepuisLAccueil()
        regle.attendre("code-1")
        assertFalse("Une série" in toutLu())
        taper("0042")
        attendreOuvertures(1)
        avancerA(90, fin = true)
        attendreDit("suite-nom", "E12")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(2)
        assertTrue("${lecteur.ouvertes}", "/series/moi/code/12." in lecteur.ouvertes.last())
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreDit("film-nom", "Une série")
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("accueil")
        assertFalse("Une série" in toutLu())
    }
}
