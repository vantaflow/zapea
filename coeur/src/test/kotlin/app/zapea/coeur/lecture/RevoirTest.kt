package app.zapea.coeur.lecture

import app.zapea.coeur.guide.JOUR_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MINUTE = 60_000L

class RevoirTest {
    private val maintenant = 1_000 * JOUR_MS

    private fun etat(
        ilYA: Long,
        mode: String? = "xtream",
        jours: Int = 3,
        duree: Long = 60 * MINUTE,
    ): Disponible {
        val debut = maintenant - ilYA
        return disponible(mode, jours, debut, debut + duree, maintenant)
    }

    @Test
    fun `un programme se revoit seulement fini et assez recent`() {
        assertEquals(Disponible.OUI, etat(60 * MINUTE))
        assertEquals(Disponible.PAS_FINI, etat(60 * MINUTE - 1))
        assertEquals(Disponible.OUI, etat(3 * JOUR_MS))
        assertEquals(Disponible.TROP_ANCIEN, etat(3 * JOUR_MS + 1))
        // Durée non annoncée : un jour.
        assertEquals(Disponible.OUI, etat(JOUR_MS, jours = 0))
        assertEquals(Disponible.TROP_ANCIEN, etat(JOUR_MS + 1, jours = 0))
        listOf(null, "flussonic").forEach { assertEquals(Disponible.SANS_RELECTURE, etat(2 * JOUR_MS, it)) }
        listOf("default", "append", "shift").forEach { assertEquals(Disponible.OUI, etat(2 * JOUR_MS, it)) }
    }

    @Test
    fun `avancer reste dans le programme, a la minute`() {
        val revue = Revue(instant = 5 * MINUTE, debut = 0, fin = 60 * MINUTE)
        assertEquals(10 * MINUTE, revue.vers(10 * MINUTE + 59_999, maintenant).depuis)
        assertEquals(0L, revue.vers(-5, maintenant).depuis)
        assertEquals(59 * MINUTE, revue.vers(90 * MINUTE, maintenant).depuis)
        assertEquals(29 * MINUTE, revue.vers(50 * MINUTE, 30 * MINUTE).depuis)
        assertEquals(5 * MINUTE, revue.vers(10 * MINUTE, maintenant).instant)
        assertEquals(MINUTE, saut(0))
        assertEquals(5 * MINUTE, saut(8))
    }

    @Test
    fun `une fin normale se distingue d'une coupure`() {
        val revue = Revue(instant = 0, fin = 60 * MINUTE)
        assertFalse(revue.finie(57 * MINUTE))
        assertTrue(revue.finie(58 * MINUTE))
        assertEquals(65 * MINUTE, revue.finDemandee(maintenant))
        assertEquals(61 * MINUTE, revue.finDemandee(61 * MINUTE))
    }
}
