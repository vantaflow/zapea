package app.zapea.tv

import android.os.Build
import android.view.KeyEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import app.zapea.tv.ecrans.Principal
import app.zapea.tv.ecrans.SALON
import org.junit.Assert.assertTrue
import kotlin.math.abs
import kotlin.math.roundToInt

private const val APPUIS_MAX = 60

/** Pixels regardés de chaque côté du bord gauche de l'élément choisi. */
private const val CADRE_DEHORS = 16
private const val CADRE_DEDANS = 4

/** Chaque élément qui se choisit doit avoir un nom à lire. */
fun ComposeTestRule.controlerLesNoms(ou: String) {
    waitForIdle()
    val choisissables = onAllNodes(hasClickAction()).fetchSemanticsNodes()
    assertTrue("$ou : rien à choisir", choisissables.isNotEmpty())
    val muets = choisissables.filter { nomLu(it).isBlank() }.map { it.config.getOrNull(SemanticsProperties.TestTag) }
    assertTrue("$ou : sans nom $muets", muets.isEmpty())
}

/**
 * L'anneau blanc est vraiment dessiné : un élément peut être choisi sans le montrer. Il entoure ce qui se clique, donc
 * hors du nœud : il se cherche dans l'image de l'écran, à gauche du bouton et à mi-hauteur. Là, il n'y a que le fond de
 * la page ; juste après, celui du bouton, dont le texte commence bien plus loin. Il en faut Android 8.
 */
fun ComposeTestRule.verifierCadre() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    waitUntil(10_000) {
        val place = onAllNodes(isFocused()).fetchSemanticsNodes().singleOrNull()?.boundsInRoot ?: return@waitUntil false
        val pixels = onRoot().captureToImage().toPixelMap()
        val bord = place.left.roundToInt()
        val milieu = place.center.y.roundToInt()
        val bande = maxOf(0, bord - CADRE_DEHORS) until minOf(pixels.width, bord + CADRE_DEDANS)
        milieu in 0 until pixels.height && bande.any { proche(pixels[it, milieu], SALON.contour) }
    }
}

private fun proche(
    lue: Color,
    voulue: Color,
): Boolean = abs(lue.red - voulue.red) + abs(lue.green - voulue.green) + abs(lue.blue - voulue.blue) < 0.15f

private fun nomLu(noeud: SemanticsNode): String {
    val textes = noeud.config.getOrNull(SemanticsProperties.Text)
    val noms = noeud.config.getOrNull(SemanticsProperties.ContentDescription)
    return (textes.orEmpty().map { it.text } + noms.orEmpty()).joinToString("")
}

/** Un vrai clic de souris, et pas un toucher. */
@OptIn(ExperimentalTestApi::class)
fun ComposeTestRule.souris(nom: String) {
    val noeud = attendre(nom)
    if (!noeud.isDisplayed()) noeud.performScrollTo()
    noeud.performMouseInput { click() }
    waitForIdle()
}

private val ICONES = Principal.entries.map { it.nom }

/**
 * Va jusqu'à [nom] avec les seules flèches, en visant sa place à l'écran. Une icône du menu s'atteint d'abord par la
 * gauche : de nulle part ailleurs les flèches n'y mènent.
 */
fun ComposeTestRule.versLa(
    nom: String,
    appuyer: (Int) -> Unit,
) {
    attendre(nom)
    repeat(APPUIS_MAX) {
        val choisi = onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()
        val cible = attendre(nom).fetchSemanticsNode()
        if (choisi?.id == cible.id) return
        val ici = choisi?.boundsInRoot?.center ?: cible.boundsInRoot.center
        val ecart = cible.boundsInRoot.center - ici
        val hauteur = cible.size.height / 2f
        val ailleurs = choisi?.config?.getOrNull(SemanticsProperties.TestTag) !in ICONES
        val touche =
            when {
                nom in ICONES && ailleurs -> KeyEvent.KEYCODE_DPAD_LEFT
                abs(ecart.y) > hauteur && ecart.y > 0 -> KeyEvent.KEYCODE_DPAD_DOWN
                abs(ecart.y) > hauteur -> KeyEvent.KEYCODE_DPAD_UP
                ecart.x > 0 -> KeyEvent.KEYCODE_DPAD_RIGHT
                else -> KeyEvent.KEYCODE_DPAD_LEFT
            }
        appuyer(touche)
    }
    throw AssertionError("$nom : pas atteint aux flèches")
}
