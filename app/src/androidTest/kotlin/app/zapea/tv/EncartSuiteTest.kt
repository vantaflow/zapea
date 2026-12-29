package app.zapea.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.tv.ecrans.EncartSuite
import app.zapea.tv.ecrans.SUITE_S
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** L'encart seul : dans l'application, il ne compte qu'après une minute de vraie lecture. */
@RunWith(AndroidJUnit4::class)
class EncartSuiteTest {
    @get:Rule
    val regle = createComposeRule()
    private var lances = 0
    private var annules = 0

    private fun afficher(seul: Boolean) {
        regle.setContent { Box { EncartSuite("Deux", seul, { lances++ }, { annules++ }) } }
        regle.attendre("suite")
    }

    @Test
    fun ilPartSeulAuBoutDeDixSecondes() {
        afficher(seul = true)
        val depart = System.nanoTime()
        regle.waitUntil(20_000) { lances > 0 }
        val secondes = (System.nanoTime() - depart) / 1_000_000_000
        assertEquals("$secondes s", true, secondes in SUITE_S - 2L..SUITE_S + 5L)
        assertEquals(1 to 0, lances to annules)
    }

    @Test
    fun ilAttendSiLaSuiteNeDoitPasPartirSeule() {
        afficher(seul = false)
        Thread.sleep((SUITE_S + 2) * 1_000L)
        regle.waitForIdle()
        assertEquals(0 to 0, lances to annules)
        regle.attendre("suite-annuler").performClick()
        assertEquals(0 to 1, lances to annules)
    }
}
