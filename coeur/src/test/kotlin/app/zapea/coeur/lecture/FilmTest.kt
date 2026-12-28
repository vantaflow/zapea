package app.zapea.coeur.lecture

import app.zapea.coeur.listes.Episode
import app.zapea.coeur.listes.ranger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val S = 1_000L
private const val MIN = 60 * S
private const val H = 60 * MIN

class FilmTest {
    @Test
    fun `la reprise se propose a partir de trente secondes et jusqu'a 95 pour cent`() {
        assertFalse(aReprendre(29 * S, 2 * H))
        assertTrue(aReprendre(30 * S, 2 * H))
        assertTrue(aReprendre(113 * MIN, 2 * H))
        assertFalse(aReprendre(114 * MIN, 2 * H))
        // Durée inconnue : rien ne dit que c'est fini.
        assertTrue(aReprendre(5 * H, 0))
        assertFalse(aReprendre(40 * S, 45 * S))
    }

    @Test
    fun `un film est vu a 95 pour cent, jamais sur une duree qui ne prouve rien`() {
        assertFalse(estVu(94 * MIN, 100 * MIN))
        assertTrue(estVu(95 * MIN, 100 * MIN))
        assertFalse(estVu(S, S))
        assertFalse(estVu(59 * S, 59 * S))
        assertFalse(estVu(3 * H, 0))
    }

    @Test
    fun `un court message envoye a la place du film ne passe pas pour lui`() {
        assertFalse(memeFilm(90 * S, 100 * MIN))
        assertTrue(memeFilm(80 * MIN, 100 * MIN))
        // Rien d'annoncé, d'un côté ou de l'autre : rien ne le prouve.
        assertTrue(memeFilm(0, 100 * MIN))
        assertTrue(memeFilm(90 * S, 0))
        assertFalse(finCroyable(5 * MIN, 100 * MIN))
        assertTrue(finCroyable(90 * MIN, 100 * MIN))
        assertTrue(finCroyable(5 * MIN, 0))
    }

    @Test
    fun `arrive au bout sans duree connue, il faut en avoir assez vu`() {
        assertTrue(aMarquerVu(95 * MIN, 100 * MIN, finie = false))
        assertTrue(aMarquerVu(40 * MIN, 0, finie = true))
        assertFalse(aMarquerVu(40 * MIN, 0, finie = false))
        assertFalse(aMarquerVu(2 * S, 0, finie = true))
        assertFalse(aMarquerVu(S, S, finie = true))
        assertFalse(aMarquerVu(50 * MIN, 100 * MIN, finie = true))
    }

    @Test
    fun `une duree impossible devient inconnue, une position reste dans le film`() {
        assertEquals(2 * H, dureeSure(2 * H, 0))
        assertEquals(2 * H, dureeSure(2 * H, 2 * H + 30 * S))
        // Le film annonçait une seconde, et il dure encore.
        assertEquals(0L, dureeSure(S, 5 * MIN))
        listOf(0L, -5L, 25 * H, Long.MAX_VALUE, Long.MIN_VALUE).forEach { assertEquals(0L, dureeSure(it, 0)) }
        assertEquals(0L, positionSure(-1, H))
        assertEquals(H, positionSure(Long.MAX_VALUE, H))
        assertEquals(24 * H, positionSure(Long.MAX_VALUE, 0))
        assertEquals(5 * MIN, positionSure(5 * MIN, 0))
    }

    @Test
    fun `un flux arrete avant la fin est une coupure`() {
        val fin = Constat(terminee = true, dureeMs = 100 * MIN)
        assertTrue(fin.copy(positionMs = 99 * MIN).filmFini())
        assertFalse(fin.copy(positionMs = 40 * MIN).filmFini())
        assertTrue(fin.copy(positionMs = 40 * MIN, dureeMs = 0).filmFini())
        assertFalse(fin.copy(positionMs = 99 * MIN, terminee = false).filmFini())
    }

    @Test
    fun `une touche maintenue accelere`() {
        assertEquals(listOf(10 * S, 10 * S, MIN, MIN, 5 * MIN), listOf(0, 7, 8, 19, 20).map(::pasFilm))
    }

    @Test
    fun `une duree s'ecrit comme sur une horloge`() {
        val attendues = mapOf(0L to "0:00", 123 * S to "2:03", 59 * MIN + 59 * S to "59:59", H to "1:00:00")
        attendues.forEach { (ms, ecrite) -> assertEquals(ecrite, dureeEcrite(ms)) }
        assertEquals("1:02:03", dureeEcrite(H + 2 * MIN + 3 * S))
        assertEquals("0:00", dureeEcrite(-5))
    }

    private fun episode(
        saison: Int,
        numero: Int,
        empreinte: String = "",
    ) = Episode("e:$saison$numero", saison, numero, "", "mkv", 0, empreinte)

    @Test
    fun `l'episode suivant passe a la saison d'apres, sans tomber dans les speciaux`() {
        val tous = ranger(listOf(episode(0, 2), episode(2, 1), episode(1, 1), episode(0, 1), episode(1, 2)))

        fun suite(cle: String) = tous.suivant(cle)?.cle
        assertEquals(listOf("e:12", "e:21", null), listOf("e:11", "e:12", "e:21").map(::suite))
        assertEquals(listOf("e:02", null), listOf("e:01", "e:02").map(::suite))
        assertNull(suite("e:99"))
        assertNull(emptyList<Episode>().suivant("e:11"))
        // Deux adresses pour le même nom, dans une liste M3U.
        val memes = listOf(episode(1, 1, "a"), episode(1, 1, "b"), episode(1, 2))
        assertEquals("b", memes.suivant("e:11", "a")!!.empreinte)
        assertEquals("e:12", memes.suivant("e:11", "b")!!.cle)
    }

    @Test
    fun `la memoire d'avance suit celle de l'application, entre 16 et 64 Mo`() {
        val mio = 1024L * 1024
        val attendues = mapOf(32 * mio to 16, 128 * mio to 32, 192 * mio to 48, 256 * mio to 64, 1_024 * mio to 64)
        attendues.forEach { (memoire, tampon) -> assertEquals(tampon * mio.toInt(), tamponFilm(memoire)) }
    }
}
