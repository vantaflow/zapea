package app.zapea.tv

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.tv.essai.Essai
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val PARCOURS_MS = 200_000L

@RunWith(AndroidJUnit4::class)
class EcranFormatsTest {
    @get:Rule
    val regle = createAndroidComposeRule<MainActivity>()

    private fun attendreTableau() =
        regle.waitUntil(PARCOURS_MS) { regle.onAllNodesWithTag("tableau").fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun leParcoursFinitParUnTableauCompletEtRelancable() {
        regle.onNodeWithTag("formats").performScrollTo().performClick()
        regle.onNodeWithTag("consigne").performClick()
        attendreTableau()

        Essai.entries.forEach { regle.onNodeWithTag("resultat-${it.name}").assertIsDisplayed() }
        val lu = regle.activity.getString(R.string.verdict_lu)
        val nom = regle.activity.getString(R.string.essai_h264)
        val attendu = regle.activity.getString(R.string.ligne_resultat, nom, lu)
        regle.onNodeWithTag("resultat-H264").assertTextContains(attendu)

        regle.onNodeWithTag("resultat-CERTIFICATS").performClick()
        regle.onNodeWithTag("consigne").assertExists()
        attendreTableau()
    }
}
