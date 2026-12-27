package app.zapea.tv

import android.content.pm.PackageManager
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
        regle.allerAuxEssais()
        regle.onNodeWithTag("formats").performScrollTo().performClick()
        regle.onNodeWithTag("consigne").performClick()
        attendreTableau()

        // Sur une télé, tout tient sur un écran, à photographier. Ailleurs, on peut défiler.
        val tele = regle.activity.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        Essai.entries.forEach {
            val ligne = regle.onNodeWithTag("resultat-${it.name}")
            if (!tele) ligne.performScrollTo()
            ligne.assertIsDisplayed()
        }
        val lu = regle.activity.getString(R.string.verdict_lu)
        val nom = regle.activity.getString(R.string.essai_h264)
        val attendu = regle.activity.getString(R.string.ligne_resultat, nom, lu)
        regle.onNodeWithTag("resultat-H264").assertTextContains(attendu)

        val certificats = regle.onNodeWithTag("resultat-CERTIFICATS")
        if (!tele) certificats.performScrollTo()
        certificats.performClick()
        regle.onNodeWithTag("consigne").assertExists()
        attendreTableau()
    }
}
