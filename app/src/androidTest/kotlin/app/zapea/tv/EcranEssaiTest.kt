package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EcranEssaiTest {
    @get:Rule
    val regle = createAndroidComposeRule<MainActivity>()

    private fun appuyer(
        touche: Int,
        fois: Int = 1,
    ) = repeat(fois) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(touche)
        regle.waitForIdle()
    }

    private fun verifierChoix(ligne: Int) {
        regle.onNodeWithText(regle.activity.getString(R.string.ligne_choisie, ligne)).assertExists()
    }

    @Test
    fun lesFlechesParcourentBoutonsPuisListe() {
        regle.allerAuxEssais()
        regle.onNodeWithTag("ouvrir").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        regle.onNodeWithTag("creer").assertIsFocused()
        // Les boutons tiennent sur une ou plusieurs rangées, selon la largeur de l'écran.
        regle.versLa("ligne-1") { appuyer(it) }
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN, fois = 11)
        regle.onNodeWithTag("ligne-12").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        verifierChoix(12)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun laSourisChoisitUneLigne() {
        regle.allerAuxEssais()
        regle.onNodeWithTag("ligne-2").performMouseInput { click() }
        verifierChoix(2)
    }
}
