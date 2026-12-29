package app.zapea.tv

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
    val noeud = attendre(nom)
    try {
        noeud.performScrollTo()
    } catch (_: AssertionError) {
        // Rien ne défile sur cet écran : tout y est visible.
    }
    noeud.performClick()
    waitForIdle()
}

/** Depuis l'ouverture de l'application, premier lancement ou non, jusqu'à l'écran d'essai. */
fun ComposeTestRule.allerAuxEssais() {
    allerAuxReglages()
    cliquer("a-propos")
    cliquer("essais")
    attendre("ouvrir")
    waitForIdle()
}

/** Depuis l'ouverture, premier lancement ou non, jusqu'aux réglages. */
fun ComposeTestRule.allerAuxReglages() {
    waitUntil(ATTENTE_MS) { listOf("compris", "ouvrir-reglages").any { present(it) } }
    if (present("compris")) {
        cliquer("compris")
        cliquer("retour")
    }
    attendre("ouvrir-reglages").performClick()
    attendre("a-propos")
}

fun ComposeTestRule.allerAuxListes() {
    allerAuxReglages()
    cliquer("vos-listes")
    attendre("delai")
}

private fun ComposeTestRule.present(nom: String) = onAllNodesWithTag(nom).fetchSemanticsNodes().isNotEmpty()

/** Ce que l'élément montre, puis ce qu'il dit. */
fun SemanticsNode.lu(): String {
    val textes = config.getOrNull(SemanticsProperties.Text)
    val dits = config.getOrNull(SemanticsProperties.ContentDescription)
    return (textes.orEmpty().map { it.text } + dits.orEmpty()).joinToString()
}

/** Pour une attente : nul si l'élément n'est pas là à cet instant, au lieu d'une erreur qui arrêterait l'essai. */
fun ComposeTestRule.luSiPresent(nom: String): String? {
    waitForIdle()
    return onAllNodesWithTag(nom).fetchSemanticsNodes().singleOrNull()?.lu()
}

fun ComposeTestRule.onAllNodesPresent(nom: String): Boolean {
    waitForIdle()
    return present(nom)
}
