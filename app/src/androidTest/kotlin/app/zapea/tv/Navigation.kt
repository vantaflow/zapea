package app.zapea.tv

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo

private const val ATTENTE_MS = 20_000L

fun ComposeTestRule.attendre(nom: String): SemanticsNodeInteraction {
    waitUntil(ATTENTE_MS) { onAllNodes(hasTestTag(nom)).fetchSemanticsNodes().isNotEmpty() }
    return onNodeWithTag(nom)
}

fun ComposeTestRule.cliquer(nom: String) {
    attendre(nom).performScrollTo().performClick()
    waitForIdle()
}

/** Depuis l'ouverture de l'application, premier lancement ou non, jusqu'à l'écran d'essai. */
fun ComposeTestRule.allerAuxEssais() {
    waitUntil(ATTENTE_MS) { listOf("compris", "essais").any { present(it) } }
    if (present("compris")) {
        cliquer("compris")
        cliquer("retour")
    }
    cliquer("essais")
    attendre("ouvrir")
    waitForIdle()
}

private fun ComposeTestRule.present(nom: String) = onAllNodesWithTag(nom).fetchSemanticsNodes().isNotEmpty()

fun ComposeTestRule.onAllNodesPresent(nom: String): Boolean {
    waitForIdle()
    return present(nom)
}
