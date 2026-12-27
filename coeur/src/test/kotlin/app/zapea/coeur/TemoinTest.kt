package app.zapea.coeur

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TemoinTest {
    @Test
    fun `un temoin cree est valide`() {
        repeat(200) { assertTrue(Temoin.estValide(Temoin.creer(Random(it)))) }
    }

    @Test
    fun `une lettre changee le rend invalide`() {
        val temoin = Temoin.creer(Random(1))
        temoin.indices.forEach { i ->
            Temoin.LETTRES.filter { it != temoin[i] }.forEach { autre ->
                assertFalse(Temoin.estValide(temoin.replaceRange(i, i + 1, autre.toString())))
            }
        }
    }

    @Test
    fun `absent, trop court ou avec une lettre inconnue est invalide`() {
        listOf(null, "", "ABC", "ABCDEFGH", "abc!?0").forEach { assertFalse(Temoin.estValide(it)) }
    }

    @Test
    fun `aucune lettre ambigue a recopier`() {
        assertEquals(emptyList<Char>(), "0O1IL".filter { it in Temoin.LETTRES }.toList())
    }
}
