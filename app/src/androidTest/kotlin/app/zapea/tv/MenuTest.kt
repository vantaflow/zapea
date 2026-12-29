package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Sorte
import app.zapea.tv.ecrans.Principal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val PAS_JUSQU_AU_MENU = 12

/** Le menu des écrans principaux : s'y rendre, en sortir, et ce qu'il dit. */
@RunWith(AndroidJUnit4::class)
class MenuTest : EssaiGuide() {
    private val icones = Principal.entries.map { it.nom }

    /** Ce qui prouve que chaque écran est affiché. */
    private val ecrans =
        mapOf(
            Principal.ACCUEIL to "accueil",
            Principal.CHAINES to "chaines",
            Principal.GUIDE to "ecran-guide",
            Principal.FILMS to "ecran-films",
            Principal.SERIES to "ecran-films",
            Principal.RECHERCHE to "ecran-recherche",
            Principal.REGLAGES to "a-propos",
        )

    private fun preparer() {
        ajouter("Une", "A/Info/1/a", "B/Info/2/b", "C/Info/3/a")
        guide("a", "b")
        ouvrirAccueil()
        attendreChoisi { it == "regarder" }
    }

    private fun choisi(): String? {
        val noeud = regle.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()
        return noeud?.config?.getOrNull(SemanticsProperties.TestTag)
    }

    private fun attendreChoisi(voulu: (String?) -> Boolean) =
        try {
            regle.waitUntil(20_000) { voulu(choisi()) }
        } catch (e: Throwable) {
            throw AssertionError("choisi ${choisi()}", e)
        }

    /** La grille du guide remonte d'abord le temps : ses boutons, au-dessus, sont plus près du menu. */
    private fun entrerParLaGauche() {
        if (choisi() == "grille") appuyer(KeyEvent.KEYCODE_DPAD_UP, fois = 2)
        repeat(PAS_JUSQU_AU_MENU) { if (choisi() !in icones) appuyer(KeyEvent.KEYCODE_DPAD_LEFT) }
    }

    @Test
    fun chaqueEcranPrincipalALeMenuAuxFleches() {
        preparer()
        Principal.entries.forEach { ecran ->
            entrerParLaGauche()
            regle.versLa(ecran.nom) { appuyer(it) }
            appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
            regle.attendre(ecrans.getValue(ecran))
            attendreChoisi { it != null && it !in icones }
            regle.controlerLesNoms(ecran.nom)

            entrerParLaGauche()
            assertEquals("entrée depuis $ecran", ecran.nom, choisi())
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
            attendreChoisi { it != null && it !in icones }

            entrerParLaGauche()
            // Retour sort du menu, et l'écran reste.
            appuyer(KeyEvent.KEYCODE_BACK)
            attendreChoisi { it != null && it !in icones }
            regle.attendre(ecrans.getValue(ecran))
        }
        assertEquals(emptyList<String>(), lecteur.ouvertes)
    }

    @Test
    fun chaqueEcranPrincipalALeMenuALaSouris() {
        preparer()
        // Dans un sens puis dans l'autre : on passe de n'importe lequel à n'importe quel autre.
        (Principal.entries + Principal.entries.reversed()).forEach { ecran ->
            regle.souris(ecran.nom)
            regle.attendre(ecrans.getValue(ecran))
            icones.forEach { regle.attendre(it) }
        }
        regle.attendre("accueil")
        assertEquals(emptyList<String>(), lecteur.ouvertes)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun leNomDeLIconeSAfficheEtSeLit() {
        preparer()
        regle.onNodeWithTag("menu-nom").assertDoesNotExist()
        regle.onNodeWithTag("menu-voile").assertDoesNotExist()
        entrerParLaGauche()
        regle.attendre("menu-voile")
        Principal.entries.forEach { ecran ->
            val nom = phrase(ecran.titre)
            assertEquals(ecran.nom, choisi())
            attendreTexte("menu-nom", nom)
            assertEquals("lu sur l'icône", nom, lue(ecran.nom))
            appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        // En bas du menu, la flèche ne mène nulle part.
        assertEquals(icones.last(), choisi())
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreChoisi { it == "regarder" }
        regle.onNodeWithTag("menu-nom").assertDoesNotExist()
        regle.onNodeWithTag("menu-voile").assertDoesNotExist()

        // Sous la souris, sans clic.
        regle.onNodeWithTag("guide").performMouseInput { enter(center) }
        attendreTexte("menu-nom", phrase(R.string.guide_titre))
        regle.attendre("accueil")
    }

    @Test
    fun filmsEtSeriesDisparaissentSiAucuneListeNEnA() {
        val liste = ajouter("Une", "A/Info/1")
        ouvrirAccueil()
        // On n'en sait encore rien : ils sont proposés.
        regle.attendre("films")
        regle.attendre("series")
        runBlocking { donnees.films.remplacerM3u(liste, emptyList(), 0) }
        regle.waitUntil(20_000) { listOf("films", "series").none(regle::onAllNodesPresent) }
        listOf("ouvrir-chaines", "guide", "chercher", "ouvrir-reglages").forEach { regle.attendre(it) }
        runBlocking { donnees.films.ranger(liste, Sorte.SERIE, mapOf("1" to "Feuilletons")) }
        regle.attendre("films")
        regle.attendre("series").performClick()
        regle.attendre("ecran-films")
    }

    @Test
    fun retourSortDuMenuPuisDeLApplication() {
        preparer()
        assertTrue("Retour quitte l'accueil", retourQuitte())
        entrerParLaGauche()
        assertFalse(retourQuitte())
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi { it == "regarder" }
        assertTrue(retourQuitte())

        // D'un autre écran principal, il ramène à l'accueil, sur son icône.
        listOf(Principal.CHAINES, Principal.RECHERCHE, Principal.SERIES).forEach { ecran ->
            regle.attendre(ecran.nom).performClick()
            regle.attendre(ecrans.getValue(ecran))
            attendreChoisi { it != null && it !in icones }
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.attendre("accueil")
            attendreChoisi { it == ecran.nom }
        }
    }

    /** Aucun écran ne retient la touche : elle va au système, qui ferme l'application. */
    private fun retourQuitte(): Boolean {
        regle.waitForIdle()
        return regle.runOnUiThread { !regle.activity.onBackPressedDispatcher.hasEnabledCallbacks() }
    }

    @Test
    fun uneToucheMaintenueNOuvrePasLeMenu() {
        preparer()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi { it == "accueil-chaines" }
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        appuyerLong(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("accueil-chaines", choisi())
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("ouvrir-accueil", choisi())
        // Au bord droit non plus, rien ne bouge.
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreChoisi { it == "accueil-chaines" }
        appuyerLong(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("accueil-chaines", choisi())
    }
}
