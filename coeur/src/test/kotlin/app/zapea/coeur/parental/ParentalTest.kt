package app.zapea.coeur.parental

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentalTest {
    private fun sel(graine: Int) = ByteArray(16) { (it + graine).toByte() }

    @Test
    fun `seul le bon code est accepte, zeros compris`() {
        val garde = empreinteCode("0042", sel(1), 100)
        assertTrue(codeJuste("0042", garde))
        listOf("0043", "42", "00420", "", "abcd").forEach { assertFalse(it, codeJuste(it, garde)) }
        assertFalse(garde.contains("0042"))
        assertThrows(IllegalArgumentException::class.java) { empreinteCode("42", sel(1)) }
    }

    @Test
    fun `le meme code choisi deux fois donne deux textes`() {
        assertNotEquals(empreinteCode("1234", sel(1), 100), empreinteCode("1234", sel(2), 100))
        assertTrue(codeJuste("1234", empreinteCode("1234", sel(3))))
    }

    @Test
    fun `un texte abime n'ouvre rien`() {
        val garde = empreinteCode("1234", sel(1), 100)
        val parties = garde.split(':')
        val abimes =
            listOf(
                "",
                "1234",
                garde.dropLast(1),
                garde.dropLast(64),
                "2" + garde.drop(1),
                parties.toMutableList().also { it[1] = "0" }.joinToString(":"),
                parties.toMutableList().also { it[1] = "999999999" }.joinToString(":"),
                parties.toMutableList().also { it[2] = "zz".repeat(16) }.joinToString(":"),
            )
        abimes.forEach { assertFalse(it, codeJuste("1234", it)) }
    }

    @Test
    fun `cinq erreurs bloquent une minute entiere`() {
        var t = Tentatives()
        repeat(4) {
            t = t.compter(1_000)
            assertEquals(0, t.attente(1_000))
            assertEquals(4 - it, t.restantes)
        }
        t = t.compter(1_000)
        assertEquals(60_000, t.attente(1_000))
        assertEquals(1, t.attente(60_999))
        assertEquals(0, t.attente(61_000))
        // L'attente finie, cinq nouveaux essais.
        assertEquals(Tentatives(1), t.compter(61_000))
    }

    @Test
    fun `un redemarrage ne raccourcit pas l'attente`() {
        val bloque = Tentatives(5, bloqueA = 500_000)
        assertEquals(60_000, bloque.attente(0))
        assertEquals(1, bloque.attente(59_999))
        assertEquals(0, bloque.attente(60_000))
    }

    @Test
    fun `les tentatives se relisent, un texte abime bloque`() {
        listOf(Tentatives(), Tentatives(3), Tentatives(5, 12)).forEach {
            assertEquals(it, Tentatives.depuis(it.enTexte()))
        }
        assertEquals(Tentatives(), Tentatives.depuis(null))
        listOf("", "x", "-1:", "9:", "5:", "2:abc", "5:-3").forEach {
            assertEquals(it, ATTENTE_MS, Tentatives.depuis(it).attente(0))
        }
    }
}
