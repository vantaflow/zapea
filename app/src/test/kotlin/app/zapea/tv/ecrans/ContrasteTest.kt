package app.zapea.tv.ecrans

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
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
        // Le voile est posé sur la vidéo : elle peut être toute blanche ou toute noire.
        val voiles = listOf(Color.White, Color.Black).map { FondVoile.compositeOver(it) }
        (listOf(Fond, FondBouton, FondChoisi) + voiles).forEach { fond ->
            assertTrue(contraste(TexteClair, fond) >= 4.5f)
            assertTrue(contraste(Accent, fond) >= 3f)
        }
    }
}
