package app.zapea.coeur.enregistrement

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.InputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

class SuiviHlsTest {
    private val suivi = SuiviHls()

    private fun liste(
        numeros: LongRange,
        finie: Boolean = false,
        ruptures: Set<Long> = emptySet(),
        absents: Set<Long> = emptySet(),
    ): ListeMorceaux {
        val morceaux = numeros.map { MorceauHls("$it.ts", rupture = it in ruptures, absent = it in absents) }
        return ListeMorceaux(numeros.first, morceaux, 6_000, finie)
    }

    /** Prend tout ce que propose [liste]. Une couture se voit à la barre qui précède le numéro. */
    private fun prendre(liste: ListeMorceaux): String {
        suivi.recevoir(liste)
        val pris = mutableListOf<String>()
        while (true) {
            val prise = suivi.prochaine() ?: break
            pris += if (prise.couture) "|${prise.numero}" else "${prise.numero}"
            suivi.prendre(PAQUET)
            suivi.finie()
        }
        return pris.joinToString(" ")
    }

    @Test
    fun `on part des trois derniers, puis chaque morceau une seule fois`() {
        assertEquals("|18 19 20", prendre(liste(10L..20L)))
        assertEquals("", prendre(liste(10L..20L)))
        assertEquals("21 22", prendre(liste(12L..22L)))
        assertEquals("23", prendre(liste(23L..23L)))
    }

    @Test
    fun `une liste deja finie se prend depuis le debut, une liste vide attend`() {
        assertEquals("", prendre(ListeMorceaux(0, emptyList(), 6_000, false)))
        assertEquals("|1 2 3 4 5", prendre(liste(1L..5L, finie = true)))
    }

    @Test
    fun `trop de retard reprend au plus ancien propose, avec une couture`() {
        prendre(liste(1L..3L))
        assertEquals("|10 11 12 13", prendre(liste(10L..13L)))
    }

    @Test
    fun `une rupture ou un morceau absent fait une couture`() {
        assertEquals("|1 |2 3", prendre(liste(1L..3L, ruptures = setOf(2))))
        assertEquals("|6 |8", prendre(liste(4L..8L, absents = setOf(4, 5, 7))))
        // Un morceau proposé que le serveur ne rend pas.
        suivi.recevoir(liste(9L..11L))
        assertEquals(9L, suivi.prochaine()?.numero)
        suivi.absente()
        assertEquals("|10 11", prendre(liste(9L..11L)))
    }

    @Test
    fun `des numeros repartis de plus bas font une couture`() {
        prendre(liste(1_000L..1_005L))
        assertEquals("|2 3 4", prendre(liste(0L..4L)))
    }

    @Test
    fun `un serveur un peu en retard ne fait rien reprendre, sauf s'il le reste`() {
        prendre(liste(10L..20L))
        assertEquals("", prendre(liste(9L..19L)))
        assertEquals("21", prendre(liste(11L..21L)))
        repeat(2) { assertEquals("", prendre(liste(5L..15L))) }
        assertEquals("|13 14 15", prendre(liste(5L..15L)))
    }

    @Test
    fun `un morceau coupe reprend ou il en etait, sans couture`() {
        suivi.recevoir(liste(1L..3L, ruptures = setOf(1)))
        suivi.prendre(500)
        suivi.prendre(200)
        suivi.recevoir(liste(1L..4L, ruptures = setOf(1)))
        val prise = suivi.prochaine()!!
        assertEquals(listOf(1L, 700L, false), listOf(prise.numero, prise.dejaPris, prise.couture))
        suivi.finie()
        assertEquals(listOf(2L, 0L), suivi.prochaine()!!.let { listOf(it.numero, it.dejaPris) })
        // Trop tard pour finir le morceau : la suite ne continue plus rien.
        suivi.prendre(300)
        suivi.recevoir(liste(7L..9L))
        assertEquals(listOf(7L, 0L, true), suivi.prochaine()!!.let { listOf(it.numero, it.dejaPris, it.couture) })
    }

    @Test
    fun `l'attente suit la duree annoncee, entre une et trente secondes`() {
        assertEquals(6_000L, attenteListe(6_000, neuve = true))
        assertEquals(3_000L, attenteListe(6_000, neuve = false))
        assertEquals(1_000L, attenteListe(0, neuve = true))
        assertEquals(30_000L, attenteListe(3_600_000, neuve = true))
    }

    private val cle = Random(1).nextBytes(16)
    private val vecteur = Random(2).nextBytes(16)

    private fun chiffrer(
        clair: ByteArray,
        remplissage: String = "PKCS5Padding",
    ): ByteArray {
        val moteur = Cipher.getInstance("AES/CBC/$remplissage")
        moteur.init(Cipher.ENCRYPT_MODE, SecretKeySpec(cle, "AES"), IvParameterSpec(vecteur))
        return moteur.doFinal(clair)
    }

    /** Un réseau ne rend jamais les octets par blocs entiers. */
    private class ParPetitsBouts(
        octets: ByteArray,
        private val pas: Int,
    ) : ByteArrayInputStream(octets) {
        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = super.read(b, off, minOf(len, pas))
    }

    private fun dechiffrer(flux: InputStream): ByteArray = FluxDechiffre(flux, cle, vecteur).use { it.readBytes() }

    @Test
    fun `un morceau chiffre redevient l'original, octet pour octet`() {
        listOf(0, 1, 15, 16, 17, 188 * 16, 40_000, 70_001).forEach { taille ->
            val clair = Random(taille).nextBytes(taille)
            listOf(1, 13, 16, 50_000).forEach { pas ->
                assertArrayEquals("$taille par $pas", clair, dechiffrer(ParPetitsBouts(chiffrer(clair), pas)))
            }
        }
    }

    @Test
    fun `sans remplissage final, aucun octet n'est perdu`() {
        val clair = ByteArray(188 * 16) { 0x47 }
        assertArrayEquals(clair, dechiffrer(chiffrer(clair, "NoPadding").inputStream()))
    }

    @Test
    fun `un morceau chiffre coupe se reconnait`() {
        val chiffre = chiffrer(ByteArray(1_000))
        assertThrows(EOFException::class.java) { dechiffrer(chiffre.copyOf(900).inputStream()) }
    }

    @Test
    fun `sans vecteur annonce, c'est le numero du morceau`() {
        assertArrayEquals(ByteArray(14) + byteArrayOf(1, 2), vecteurDe(258))
    }
}
