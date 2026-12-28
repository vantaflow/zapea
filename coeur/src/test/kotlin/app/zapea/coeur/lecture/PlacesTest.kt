package app.zapea.coeur.lecture

import app.zapea.coeur.listes.Abonnement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlacesTest {
    private class Faite(
        override val abonnement: Abonnement,
        override val usage: Usage,
    ) : Tenue

    /** « L » : une lecture, « E » : un enregistrement ; en minuscule, chez un autre abonnement. */
    private fun faite(
        lettre: Char,
        permises: Int,
    ): Faite {
        val cle = if (lettre.isLowerCase()) "autre" else "le mien"
        val usage = if (lettre.lowercaseChar() == 'e') Usage.ENREGISTREMENT else Usage.LECTURE
        return Faite(Abonnement(cle, permises), usage)
    }

    /** Rangs de ce qui ferme, dans l'ordre ; nul si la demande est refusée. */
    private fun fermees(
        permises: Int,
        tenues: String,
        demande: Char,
        permisesAvant: Int = permises,
    ): String? {
        val ouvertes = tenues.map { faite(it, permisesAvant) }
        return aFermer(ouvertes, faite(demande, permises))?.joinToString("") { "${ouvertes.indexOf(it)}" }
    }

    @Test
    fun `a une connexion, tout se remplace sauf un enregistrement`() {
        assertEquals("" to "", fermees(1, "", 'L') to fermees(1, "", 'E'))
        assertEquals("0" to "0", fermees(1, "L", 'L') to fermees(1, "L", 'E'))
        assertEquals(null to null, fermees(1, "E", 'L') to fermees(1, "E", 'E'))
    }

    @Test
    fun `a deux connexions, un enregistrement laisse regarder`() {
        assertEquals("" to "", fermees(2, "E", 'L') to fermees(2, "E", 'E'))
        assertEquals("0" to "", fermees(2, "L", 'L') to fermees(2, "L", 'E'))
        assertEquals("1" to "1", fermees(2, "EL", 'L') to fermees(2, "EL", 'E'))
        assertEquals(null to null, fermees(2, "EE", 'L') to fermees(2, "EE", 'E'))
    }

    @Test
    fun `a quatre connexions, seul le quatrieme enregistrement ferme la lecture`() {
        assertEquals("" to "", fermees(4, "EEE", 'L') to fermees(4, "EEE", 'E'))
        assertEquals("2" to "", fermees(4, "EEL", 'L') to fermees(4, "EEL", 'E'))
        assertEquals("3" to "3", fermees(4, "EEEL", 'L') to fermees(4, "EEEL", 'E'))
        assertEquals(null to null, fermees(4, "EEEE", 'L') to fermees(4, "EEEE", 'E'))
    }

    @Test
    fun `une lecture remplace toutes les autres, meme d'un autre abonnement`() {
        listOf(1, 2, 4).forEach { assertEquals("$it", "02", fermees(it, "lel", 'L')) }
    }

    @Test
    fun `un enregistrement ne ferme que ce qu'il faut, la plus ancienne d'abord, et chez lui`() {
        assertEquals("0", fermees(2, "LL", 'E'))
        assertEquals("01", fermees(1, "LL", 'E'))
        assertEquals("1", fermees(1, "lL", 'E'))
        assertEquals("", fermees(1, "le", 'E'))
    }

    @Test
    fun `les enregistrements d'un autre abonnement ne font pas refuser`() {
        assertEquals("" to "", fermees(1, "ee", 'L') to fermees(1, "ee", 'E'))
    }

    @Test
    fun `le nombre permis est celui de la demande, le plus recent`() {
        assertNull(fermees(1, "EE", 'L', permisesAvant = 2))
        assertEquals("", fermees(2, "E", 'L', permisesAvant = 1))
    }

    @Test
    fun `il y a toujours une place au moins`() {
        listOf(0, -1).forEach { assertEquals("$it", "0", fermees(it, "L", 'L')) }
    }
}
