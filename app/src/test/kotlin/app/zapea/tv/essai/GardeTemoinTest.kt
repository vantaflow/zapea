package app.zapea.tv.essai

import app.zapea.coeur.Temoin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GardeTemoinTest {
    private var garde: String? = null

    private fun lire() = temoinGarde(lire = { garde }, ecrire = { garde = it })

    @Test
    fun `le temoin est conserve d'une ouverture a l'autre`() {
        val premier = lire()
        assertTrue(Temoin.estValide(premier))
        assertEquals(premier, lire())
    }

    @Test
    fun `un temoin abime est remplace`() {
        garde = "abime"
        val nouveau = lire()
        assertTrue(Temoin.estValide(nouveau))
        assertEquals(nouveau, garde)
    }
}
