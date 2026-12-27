package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Un clic de souris fait passer Android en mode tactile : la télécommande doit continuer à marcher. */
@RunWith(AndroidJUnit4::class)
class SelectionTest {
    @get:Rule
    val regle = createEmptyComposeRule()
    private val outils = InstrumentationRegistry.getInstrumentation()

    @After
    fun retablir() = outils.setInTouchMode(false)

    @Test
    fun laSelectionResteApresLaSouris() {
        outils.setInTouchMode(true)
        ActivityScenario.launch(MainActivity::class.java).use {
            regle.allerAuxEssais()
            regle.onNodeWithTag("ouvrir").assertIsFocused()
            outils.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            regle.onNodeWithTag("creer").assertIsFocused()
        }
    }
}
