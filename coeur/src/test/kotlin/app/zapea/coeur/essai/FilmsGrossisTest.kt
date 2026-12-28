package app.zapea.coeur.essai

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class FilmsGrossisTest {
    private fun hexa(texte: String) = texte.filterNot { it.isWhitespace() }.chunked(2).map { it.toInt(16).toByte() }

    /** En-tête, segment, sommaire qui pointe l'index, un bloc de données, puis l'index à 65 536 du début du segment. */
    private fun petitMkv(): ByteArray {
        val sommaire = hexa("11 4D 9B 74 90  4D BB 8D  53 AB 84 1C 53 BB 6B  53 AC 83 01 00 00")
        val donnees = 65_536 - sommaire.size - 7
        val bloc = hexa("1F 43 B6 75") + hexa("2%05X".format(donnees)) + List(donnees) { 0x55.toByte() }
        val index = hexa("1C 53 BB 6B 82 AA BB")
        val contenu = sommaire + bloc + index
        val taille = hexa("01%014X".format(contenu.size))
        return (hexa("1A 45 DF A3 81 00  18 53 80 67") + taille + contenu).toByteArray()
    }

    @Test
    fun `un mkv alourdi garde ses donnees, et son sommaire retrouve l'index`() {
        val petit = petitMkv()
        val gros = grossirMkv(petit, 9_000_000)
        assertEquals(petit.size + 9_000_000, gros.size)
        val segment = 6 + 4 + 8
        // La place écrite dans le sommaire, trois octets, mène à l'index.
        val place = gros.copyOfRange(segment + 18, segment + 21).fold(0) { lu, o -> (lu shl 8) or (o.toInt() and 0xFF) }
        assertEquals(65_536 + 9_000_000, place)
        val index = gros.copyOfRange(segment + place, segment + place + 7)
        assertArrayEquals(hexa("1C 53 BB 6B 82 AA BB").toByteArray(), index)
        val taille = gros.copyOfRange(11, 18).fold(0L) { lu, o -> (lu shl 8) or (o.toLong() and 0xFF) }
        assertEquals((gros.size - segment).toLong(), taille)
    }

    @Test
    fun `un ts alourdi garde ses paquets dans l'ordre`() {
        val petit = ByteArray(188 * 3) { if (it % 188 == 0) 0x47 else (it / 188).toByte() }
        val gros = grossirTs(petit, 10_000)
        assertEquals(0, gros.size % 188)
        val paquets = gros.toList().chunked(188)
        assertEquals(setOf<Byte>(0x47), paquets.map { it[0] }.toSet())
        val pleins = paquets.filterNot { it[1] == 0x1F.toByte() && it[2] == 0xFF.toByte() }
        assertEquals(petit.toList(), pleins.flatten())
    }

    @Test
    fun `un mp4 alourdi finit par une boite libre`() {
        val gros = grossirMp4(ByteArray(10), 1_000)
        assertEquals(1_010, gros.size)
        assertEquals(hexa("00 00 03 E8 66 72 65 65"), gros.copyOfRange(10, 18).toList())
    }
}
