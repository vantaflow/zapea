package app.zapea.tv.ecrans

import org.junit.Assert.assertEquals
import org.junit.Test

/** Trois épisodes au plus partent seuls à la suite. */
class EnchainementTest {
    private val enchainement = Enchainement()

    private fun partir(fois: Int) =
        repeat(fois) {
            assertEquals(Suite.SEULE, enchainement.suite(enchainer = true))
            enchainement.parti()
        }

    @Test
    fun `au quatrieme, la suite attend une reponse`() {
        partir(3)
        assertEquals(Suite.TOUJOURS_LA, enchainement.suite(enchainer = true))
    }

    @Test
    fun `un geste remet le compte a zero`() {
        partir(2)
        enchainement.geste()
        partir(3)
        assertEquals(Suite.TOUJOURS_LA, enchainement.suite(enchainer = true))
        enchainement.geste()
        partir(3)
    }

    @Test
    fun `un episode trop court ne part jamais seul`() {
        assertEquals(Suite.PROPOSEE, enchainement.suite(enchainer = false))
        partir(3)
        assertEquals(Suite.PROPOSEE, enchainement.suite(enchainer = false))
    }
}
