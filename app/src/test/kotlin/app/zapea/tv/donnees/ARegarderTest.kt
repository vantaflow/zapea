package app.zapea.tv.donnees

import org.junit.Assert.assertEquals
import org.junit.Test

private const val MINUTE = 60_000L

/** L'épisode sur lequel une série s'ouvre. */
class ARegarderTest {
    private val vu = Avancement(44 * MINUTE, 45 * MINUTE, vu = true)
    private val commence = Avancement(20 * MINUTE, 45 * MINUTE, vu = false)

    @Test
    fun `une serie jamais ouverte commence au debut`() {
        assertEquals(0, aRegarder(emptyList()))
        assertEquals(0, aRegarder(listOf(null, null)))
    }

    @Test
    fun `l'episode commence passe avant celui qui suit le dernier vu`() {
        assertEquals(1, aRegarder(listOf(vu, commence, null)))
        assertEquals(2, aRegarder(listOf(vu, vu, null)))
        // Un épisode sauté ne ramène pas en arrière.
        assertEquals(3, aRegarder(listOf(vu, null, vu, null)))
    }

    @Test
    fun `une serie finie reprend du debut`() = assertEquals(0, aRegarder(listOf(vu, vu)))
}
