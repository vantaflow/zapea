package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.essai.GuideFabrique
import app.zapea.coeur.guide.Cadre
import app.zapea.tv.ecrans.EtatGuide
import app.zapea.tv.ecrans.GrilleGuide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val HEURE = 3_600_000L

@RunWith(AndroidJUnit4::class)
class GrilleGuideTest {
    @get:Rule
    val regle = createComposeRule()
    private val cadre = Cadre(debut = 0, fin = 96 * HEURE)
    private val source = GuideFabrique(cadre.debut, cadre.fin)
    private var etat by mutableStateOf(etatA(0))
    private var validations = 0

    private fun etatA(ligne: Int) = EtatGuide(cadre, source, cadre.ouvrir(source.nombre, ligne, 30 * HEURE))

    @Before
    fun afficher() = regle.setContent { GrilleGuide(etat, Modifier.fillMaxSize()) { _, _ -> validations++ } }

    private fun appuyer(touche: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(touche)
        regle.waitForIdle()
    }

    private fun verifierEcran() {
        regle.onNodeWithTag("case-choisie").assertIsDisplayed()
        regle.onAllNodesWithTag("rangee").assertCountEquals(cadre.lignes)
    }

    @Test
    fun lesFlechesMarchentAuDebutAuMilieuEtALaFin() {
        listOf(0 to 1, 5_000 to 5_001, source.nombre - 2 to source.nombre - 1).forEach { (depart, suivante) ->
            etat = etatA(depart)
            regle.waitForIdle()
            appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
            assertEquals(suivante, etat.position.ligne)
            verifierEcran()
            val avant = etat.choisie
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertNotEquals(avant, etat.choisie)
            verifierEcran()
            appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
            assertEquals(avant.programme, etat.choisie.programme)
            appuyer(KeyEvent.KEYCODE_DPAD_UP)
            assertEquals(depart, etat.position.ligne)
            verifierEcran()
        }
    }

    @Test
    fun laSelectionResteVisibleQuellesQueSoientLesDurees() {
        // Familles inventées : très courts, très longs, vide, avec des trous.
        val heure = etat.position.instant
        repeat(4) {
            verifierEcran()
            assertEquals(heure, etat.position.instant)
            appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun apresUnClicLesFlechesEtOkMarchentEncore() {
        etat = etatA(4)
        regle.waitForIdle()
        regle.onAllNodesWithTag("case").onFirst().performMouseInput { click() }
        regle.waitForIdle()
        assertEquals(1, validations)
        val ligne = etat.position.ligne
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(ligne + 1, etat.position.ligne)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(2, validations)
    }
}
