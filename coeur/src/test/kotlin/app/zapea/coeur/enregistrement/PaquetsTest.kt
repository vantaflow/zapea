package app.zapea.coeur.enregistrement

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class PaquetsTest {
    private val sortie = ByteArrayOutputStream()
    private val paquets = Paquets { octets, debut, longueur -> sortie.write(octets, debut, longueur) }

    /** Contenu au hasard : la valeur de synchronisation s'y trouve aussi, comme dans une vraie image. */
    private fun flux(
        nombre: Int,
        brouilles: Int = 0,
    ): ByteArray {
        val octets = Random(nombre).nextBytes(nombre * PAQUET)
        for (rang in 0 until nombre) {
            octets[rang * PAQUET] = 0x47
            octets[rang * PAQUET + 3] = if (rang < brouilles) 0x90.toByte() else 0x10
        }
        return octets
    }

    private fun passer(
        octets: ByteArray,
        pas: Int = octets.size,
    ) {
        for (debut in octets.indices step pas) paquets.passer(octets, debut, minOf(pas, octets.size - debut))
    }

    private fun genre(
        texte: String,
        complet: Boolean = false,
    ): GenreFlux? = genreDe(texte.toByteArray(), texte.toByteArray().size, complet)

    @Test
    fun `un flux propre ressort identique, quelle que soit la taille des lectures`() {
        val flux = flux(60)
        listOf(1, 7, 187, 188, 189, 1_000, 5_000, flux.size).forEach { pas ->
            sortie.reset()
            passer(flux, pas)
            assertArrayEquals("$pas", flux, sortie.toByteArray())
            paquets.oublierReste()
        }
    }

    @Test
    fun `un flux pris en cours de route commence au premier paquet entier`() {
        val flux = flux(40)
        passer(flux.copyOfRange(100, flux.size), 333)
        assertArrayEquals(flux.copyOfRange(PAQUET, flux.size), sortie.toByteArray())
        assertEquals(0L, paquets.perdus)
    }

    @Test
    fun `une coupure en plein paquet ne laisse que des paquets entiers`() {
        val flux = flux(40)
        passer(flux.copyOf(20 * PAQUET + 50))
        paquets.oublierReste()
        // La nouvelle connexion commence elle aussi au milieu d'un paquet.
        passer(flux.copyOfRange(30 * PAQUET - 20, flux.size), 500)
        val attendu = flux.copyOf(20 * PAQUET) + flux.copyOfRange(30 * PAQUET, flux.size)
        assertArrayEquals(attendu, sortie.toByteArray())
    }

    @Test
    fun `un paquet abime est jete, pas les suivants`() {
        val flux = flux(40)
        flux[10 * PAQUET] = 0
        passer(flux, 400)
        val attendu = flux.copyOf(10 * PAQUET) + flux.copyOfRange(11 * PAQUET, flux.size)
        assertArrayEquals(attendu, sortie.toByteArray())
    }

    @Test
    fun `un morceau tres court n'est pas perdu`() {
        val flux = flux(3)
        passer(flux)
        assertEquals(0, sortie.size())
        paquets.oublierReste()
        assertArrayEquals(flux, sortie.toByteArray())
    }

    @Test
    fun `plus de la moitie de paquets brouilles se voit`() {
        passer(flux(2_000, brouilles = 1_000), 4_096)
        assertFalse(paquets.brouille)
        passer(flux(2_000, brouilles = 1_001), 4_096)
        assertTrue(paquets.brouille)
    }

    @Test
    fun `ce qui n'est pas de la video se compte et ne sort jamais`() {
        val page = "<html><body>GGG abonnement</body></html>".repeat(5_000).toByteArray()
        passer(page, 10_000)
        assertEquals(0, sortie.size())
        assertTrue(paquets.perdus > page.size - 1_000)
        paquets.oublierReste()
        assertEquals(0, sortie.size())
    }

    @Test
    fun `le genre se lit dans les premiers octets`() {
        val flux = flux(10)
        assertNull(genreDe(flux, 4 * PAQUET))
        assertEquals(GenreFlux.MPEG_TS, genreDe(flux, 4 * PAQUET + 1))
        assertEquals(GenreFlux.MPEG_TS, genreDe(flux.copyOfRange(90, flux.size), flux.size - 90))
        assertEquals(GenreFlux.MPEG_TS, genreDe(flux, 2 * PAQUET, complet = true))
        assertNull(genre("#EXT"))
        assertEquals(GenreFlux.HLS, genre("#EXTM3U\n"))
        assertEquals(GenreFlux.HLS, genre("\uFEFF#EXTM3U\n"))
    }

    @Test
    fun `une page web ou un contenu inconnu est refuse, au plus tard a la fin du debut`() {
        val page = "<!doctype html><title>Compte</title>"
        assertNull(genre(page))
        assertEquals(GenreFlux.AUTRE, genre(page, complet = true))
        assertEquals(GenreFlux.AUTRE, genre("G", complet = true))
        assertEquals(GenreFlux.AUTRE, genreDe(ByteArray(0), 0, complet = true))
        assertNull(genreDe(ByteArray(DEBUT_MAX), DEBUT_MAX - 1))
        assertEquals(GenreFlux.AUTRE, genreDe(ByteArray(DEBUT_MAX), DEBUT_MAX))
    }

    @Test
    fun `un morceau de MP4 est reconnu`() {
        listOf("ftyp", "styp", "moof").forEach {
            val debut = byteArrayOf(0, 0, 0, 24) + it.toByteArray()
            assertTrue(it, estFmp4(debut, debut.size))
            assertFalse(it, estFmp4(debut, debut.size - 1))
        }
        assertFalse(estFmp4(flux(1), PAQUET))
    }
}
