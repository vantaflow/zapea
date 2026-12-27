package app.zapea.coeur.essai

import app.zapea.coeur.guide.Sens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideFabriqueTest {
    private val jour = 86_400_000L
    private val guide = GuideFabrique(debut = 0, fin = 4 * jour)

    @Test
    fun `dix mille chaines, toujours les memes programmes`() {
        assertEquals(10_000, guide.nombre)
        listOf(0, 1, 2, 3, 4, 9_999).forEach {
            assertEquals(guide.programmes(it, jour, 2 * jour), guide.programmes(it, jour, 2 * jour))
        }
    }

    @Test
    fun `une periode plus courte rend une partie des memes programmes`() {
        val tout = guide.programmes(4, 0, 4 * jour)
        val partie = guide.programmes(4, jour, jour + 3_600_000)
        assertTrue(partie.isNotEmpty() && tout.containsAll(partie))
    }

    @Test
    fun `toutes les durees sont representees`() {
        val durees = (0 until 10).flatMap { guide.programmes(it, 0, 4 * jour) }.map { (it.fin - it.debut) / 60_000 }
        assertTrue(durees.min() <= 1)
        assertTrue(durees.max() >= 24 * 60)
        assertTrue(guide.programmes(2, 0, 4 * jour).isEmpty())
    }

    @Test
    fun `le parcours utilise les quatre sens`() {
        assertEquals(Sens.entries.toSet(), List(100) { sensDuParcours(it) }.toSet())
    }
}
