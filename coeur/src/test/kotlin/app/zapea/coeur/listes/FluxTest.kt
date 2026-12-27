package app.zapea.coeur.listes

import app.zapea.coeur.essai.FluxFabrique
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

internal fun compresser(octets: ByteArray): ByteArray {
    val sortie = ByteArrayOutputStream()
    GZIPOutputStream(sortie).use { it.write(octets) }
    return sortie.toByteArray()
}

internal fun cause(action: () -> Unit): CauseEchec = assertThrows(EchecLecture::class.java) { action() }.raison

class FluxTest {
    private fun lignes(octets: ByteArray) = Lignes(ouvrirFlux(octets.inputStream()))

    private fun toutes(texte: String) = lignes(texte.toByteArray()).let { l -> generateSequence { l.lire() }.toList() }

    @Test
    fun `toutes les fins de ligne sont comprises`() {
        assertEquals(listOf("a", "b", "", "c", "d"), toutes("\uFEFFa\r\nb\n\nc\rd"))
        assertEquals(emptyList<String>(), toutes(""))
    }

    @Test
    fun `les accents de l'ancien codage sont relus`() {
        assertEquals("Télé", lignes("Télé".toByteArray(charset("windows-1252"))).lire())
        assertEquals("Télé", lignes("Télé".toByteArray()).lire())
    }

    @Test
    fun `une ligne sans fin est signalee sans remplir la memoire`() {
        val lignes = Lignes(FluxFabrique(generateSequence { "x".repeat(1_000) }.take(10_000) + sequenceOf("\nsuite")))
        assertTrue(lignes.lire()!!.length <= 64 * 1024)
        assertTrue(lignes.tropLongue)
        assertEquals("suite", lignes.lire())
        assertTrue(!lignes.tropLongue)
        assertNull(lignes.lire())
    }

    @Test
    fun `un fichier compresse est lu, coupe il est refuse`() {
        val gzip = compresser("une\ndeux".repeat(500).toByteArray())
        assertEquals("une", lignes(gzip).lire())
        assertEquals(CauseEchec.COUPEE, cause { ouvrirFlux(gzip.copyOf(gzip.size / 2).inputStream()).readBytes() })
        assertEquals(CauseEchec.COUPEE, cause { ouvrirFlux(gzip.copyOf(5).inputStream()).readBytes() })
    }

    @Test
    fun `la limite compte les octets decompresses`() {
        val gzip = compresser(ByteArray(1_000_000))
        assertTrue(gzip.size < 10_000)
        assertEquals(CauseEchec.TROP_GROS, cause { ouvrirFlux(gzip.inputStream(), 999_999).readBytes() })
        assertEquals(1_000_000, ouvrirFlux(gzip.inputStream(), 1_000_000).readBytes().size)
    }

    @Test
    fun `un echec ne dit jamais rien d'autre que sa raison`() {
        val echec = EchecLecture(CauseEchec.REFUSE)
        assertNull(echec.message)
        assertNull(echec.cause)
    }
}
