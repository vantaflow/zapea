package app.zapea.tv.donnees

import app.zapea.coeur.enregistrement.CauseFin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Textes gardés en base : une version plus récente, revenue en arrière, a pu en écrire d'autres. */
class TextesEnregistrementTest {
    private val tolerance = Tolerance()

    @Test
    fun `chaque raison se relit, et une raison inconnue reste une fin`() {
        CauseFin.entries.forEach { assertEquals(it, tolerance.fin(tolerance.nom(it))) }
        listOf("DEMAIN", "", "arrete").forEach { assertEquals(it, CauseFin.INTERROMPU, tolerance.fin(it)) }
        assertNull(tolerance.fin(null))
    }

    @Test
    fun `des coutures abimees n'empechent pas de lire les autres`() {
        assertEquals(emptyList<Long>(), couturesDe(""))
        assertEquals(listOf(188L, 376L, 564L), couturesDe("188,564,376"))
        assertEquals(listOf(188L, 376L), couturesDe("188,abc,,-3,0,99999999999999999999,376"))
    }
}
