package app.zapea.tv.ecrans

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrasteTest {
    private fun contraste(
        a: Color,
        b: Color,
    ): Float {
        val (clair, sombre) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (clair + 0.05f) / (sombre + 0.05f)
    }

    @Test
    fun `les textes et la selection se lisent sur chaque fond`() {
        listOf(Fond, FondBouton).forEach { fond ->
            assertTrue(contraste(TexteClair, fond) >= 4.5f)
            assertTrue(contraste(Accent, fond) >= 3f)
        }
    }
}
