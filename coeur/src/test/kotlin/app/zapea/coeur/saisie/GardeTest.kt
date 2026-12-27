package app.zapea.coeur.saisie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class GardeTest {
    private var maintenant = 5_000L
    private val garde = Garde("482193") { maintenant }

    @Test
    fun `cinq erreurs en tout ferment, meme au bon code`() {
        repeat(4) { assertEquals(Essai.FAUX, garde.essayer("00000$it", true)) }
        assertNull(garde.fermeture())
        assertEquals(Essai.FAUX, garde.essayer("999999", false))
        assertEquals(Essai.FERME, garde.essayer("482193", true))
        assertEquals(Fermeture.CODES_FAUX, garde.fermeture())
    }

    @Test
    fun `un code absent ou mal forme est refuse sans etre compte`() {
        val absents = List(20) { listOf(null, "", "12345", "1234567", "abcdef") }.flatten()
        absents.forEach { assertEquals(Essai.FAUX, garde.essayer(it, true)) }
        assertEquals(Essai.BON, garde.essayer("482193", false))
    }

    @Test
    fun `dix minutes, pas une de plus`() {
        maintenant += VALIDITE_MS - 1
        assertEquals(Essai.BON, garde.essayer("482193", false))
        maintenant += 1
        assertEquals(Essai.FERME, garde.essayer("482193", true))
        assertEquals(Fermeture.EXPIRE, garde.fermeture())
    }

    @Test
    fun `vingt envois en meme temps, un seul admis`() {
        val fils = Executors.newFixedThreadPool(20)
        val essais = fils.invokeAll(List(20) { Callable { garde.essayer("482193", true) } }).map { it.get() }
        fils.shutdown()
        assertEquals(1, essais.count { it == Essai.BON })
        assertEquals(Fermeture.UTILISE, garde.fermeture())
    }

    @Test
    fun `une fermeture garde sa premiere raison`() {
        garde.fermer(Fermeture.QUITTE)
        maintenant += VALIDITE_MS
        assertEquals(Fermeture.QUITTE, garde.fermeture())
    }

    @Test
    fun `les codes tires ont six chiffres et changent`() {
        val codes = List(200) { codeAuHasard() }
        assertTrue(codes.all { it.matches(Regex("\\d{6}")) })
        assertTrue(codes.toSet().size > 190)
    }
}
