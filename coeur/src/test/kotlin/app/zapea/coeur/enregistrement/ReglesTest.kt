package app.zapea.coeur.enregistrement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import java.util.TimeZone

class ReglesTest {
    @Test
    fun `une partie tient sur une cle en FAT32 et ne coupe aucun paquet`() {
        assertEquals(0L, PARTIE_MAX % PAQUET)
        assertTrue(PARTIE_MAX in 1_999_999_000L..2_000_000_000L)
    }

    @Test
    fun `il faut 700 Mo libres pour commencer`() {
        assertFalse(placePourCommencer(699_999_999))
        assertTrue(placePourCommencer(700_000_000))
    }

    @Test
    fun `un contenu refuse des le debut ne laisse rien, le reste se garde`() {
        listOf(CauseFin.PROTEGE, CauseFin.FMP4, CauseFin.SON_SEPARE, CauseFin.FORMAT).forEach {
            assertFalse("$it", seGarde(it, 999_999))
            assertTrue("$it", seGarde(it, 1_000_000))
        }
        listOf(CauseFin.ARRETE, CauseFin.SUPPORT, CauseFin.PLACE, CauseFin.CONNEXION).forEach {
            assertTrue("$it", seGarde(it, 188))
        }
        CauseFin.entries.forEach { assertFalse("$it", seGarde(it, 0)) }
    }

    @Test
    fun `des bouts sans image se font attendre de plus en plus`() {
        assertEquals(listOf(0L, 0L, 0L), (0..2).map(::pauseSansImage))
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L), (3..7).map(::pauseSansImage))
        assertEquals(listOf(30_000L, 30_000L), listOf(8, 20_000).map(::pauseSansImage))
    }

    @Test
    fun `les noms ne contiennent qu'une date et des numeros`() {
        val nom = nomEnregistrement(42, Date(0), TimeZone.getTimeZone("UTC"))
        assertEquals("zapea-19700101-000000-42", nom)
        assertEquals("zapea-19700101-000000-42-01.ts", nomPartie(nom, 1))
        assertTrue(listOf(1, 99, 100).all { estNomDePartie(nomPartie(nom, it)) })
    }

    @Test
    fun `aucun autre nom n'est accepte`() {
        val bon = "zapea-19700101-000000-42-01.ts"
        listOf("", "../$bon", "/a/$bon", "$bon/..", "$bon\n", "autre.ts", "zapea-19700101-000000-42.ts").forEach {
            assertFalse(it, estNomDePartie(it))
        }
    }
}
