package app.zapea.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.tv.ecrans.EncartSuite
import app.zapea.tv.ecrans.SUITE_S
import app.zapea.tv.ecrans.Suite
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** L'encart seul : ce qu'il propose, et quand il part sans personne. */
@RunWith(AndroidJUnit4::class)
class EncartSuiteTest {
    @get:Rule
    val regle = createComposeRule()
    private var partis = 0
    private var lances = 0
    private var annules = 0

    private fun afficher(suite: Suite) {
        regle.setContent { Box { EncartSuite("Deux", suite, { partis++ }, { lances++ }, { annules++ }) } }
        regle.attendre("suite")
    }

    private fun comptes() = listOf(partis, lances, annules)

    @Test
    fun ilPartSeulAuBoutDeDixSecondes() {
        afficher(Suite.SEULE)
        val depart = System.nanoTime()
        regle.waitUntil(20_000) { partis > 0 }
        val secondes = (System.nanoTime() - depart) / 1_000_000_000
        assertEquals("$secondes s", true, secondes in SUITE_S - 2L..SUITE_S + 5L)
        assertEquals(listOf(1, 0, 0), comptes())
    }

    @Test
    fun ilAttendSiLaSuiteNeDoitPasPartirSeule() {
        afficher(Suite.PROPOSEE)
        Thread.sleep((SUITE_S + 2) * 1_000L)
        regle.waitForIdle()
        assertEquals(listOf(0, 0, 0), comptes())
        regle.attendre("suite-annuler").performClick()
        assertEquals(listOf(0, 0, 1), comptes())
    }
}
