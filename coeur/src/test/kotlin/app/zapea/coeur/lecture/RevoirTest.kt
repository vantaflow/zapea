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
    fun `un programme en cours se reprend du debut si sa chaine le permet`() {
        fun permis(
            minutes: Long,
            mode: String? = "shift",
            jours: Int = 3,
        ) = depuisLeDebut(mode, jours, maintenant - minutes * MINUTE, maintenant)
        assertTrue(permis(30))
        assertTrue(permis(2))
        // Il vient de commencer : il n'y a rien à rattraper.
        assertFalse(permis(1))
        assertFalse(permis(-10))
        listOf(null, "flussonic").forEach { assertFalse(permis(30, it)) }
        assertTrue(permis(25 * 60))
        assertFalse(permis(25 * 60, jours = 0))
    }

    @Test
    fun `un programme en cours, vu jusqu'a l'heure presente, rejoint le direct`() {
        val revue = Revue(instant = 0, fin = 60 * MINUTE, commencee = true)
        assertTrue(revue.rejointLeDirect(28 * MINUTE, 30 * MINUTE))
        assertFalse(revue.rejointLeDirect(27 * MINUTE, 30 * MINUTE))
        // Un programme terminé s'arrête à sa fin, même s'il vient de finir.
        assertFalse(revue.copy(commencee = false).rejointLeDirect(60 * MINUTE, 60 * MINUTE))
        // Avancer ou reprendre garde ce qu'il est.
        assertTrue(revue.vers(10 * MINUTE, 30 * MINUTE).commencee)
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
