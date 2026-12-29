package app.zapea.coeur.enregistrement

import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.secrets.enHexa
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeHlsTest {
    private fun lire(vararg lignes: String): ListeHls =
        lireListeHls(lignes.joinToString("\n", "#EXTM3U\n").toByteArray().inputStream())

    private fun morceaux(vararg lignes: String): ListeMorceaux = lire(*lignes) as ListeMorceaux

    private fun refus(vararg lignes: String): CauseFin =
        assertThrows(lignes.joinToString(), RefusEnregistrement::class.java) { lire(*lignes) }.raison

    private fun demesuree(lignes: Sequence<String>): CauseFin =
        assertThrows(RefusEnregistrement::class.java) {
            lireListeHls(FluxFabrique(sequenceOf("#EXTM3U\n") + lignes))
        }.raison

    @Test
    fun `les morceaux gardent leur numero, leur duree et leur lien`() {
        val liste =
            morceaux("#EXT-X-TARGETDURATION:7", "#EXT-X-MEDIA-SEQUENCE:41", "#EXTINF:6.5,", "a.ts", "", "b.ts")
        assertEquals(41L, liste.premier)
        assertEquals(43L, liste.suivant)
        assertEquals(7_000L, liste.dureeMs)
        assertEquals(listOf("a.ts", "b.ts"), liste.morceaux.map { it.lien })
        assertEquals(false, liste.finie)
        assertTrue(morceaux("a.ts", "#EXT-X-ENDLIST").finie)
        assertTrue(morceaux().morceaux.isEmpty())
    }

    @Test
    fun `une rupture ou un morceau absent ne vaut que pour le suivant`() {
        val liste = morceaux("a.ts", "#EXT-X-DISCONTINUITY", "b.ts", "#EXT-X-GAP", "c.ts", "d.ts")
        assertEquals(listOf(false, true, false, false), liste.morceaux.map { it.rupture })
        assertEquals(listOf(false, false, true, false), liste.morceaux.map { it.absent })
    }

    @Test
    fun `la variante au plus grand debit est choisie`() {
        val liste =
            lire(
                "#EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS=\"avc1.4d401f,mp4a.40.2\"",
                "petite.m3u8",
                "#EXT-X-STREAM-INF:CODECS=\"avc1.640028,mp4a.40.2\",BANDWIDTH=5000000",
                "grande.m3u8",
                "#EXT-X-STREAM-INF:BANDWIDTH=2000000",
                "moyenne.m3u8",
            )
        assertEquals("grande.m3u8", (liste as ListeVariantes).lien)
    }

    @Test
    fun `un son separe est refuse, pas un son deja dans l'image`() {
        val separe = "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"son\",NAME=\"fr\",URI=\"fr.m3u8\""
        val inclus = "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"son\",NAME=\"vo\""
        val variante = arrayOf("#EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO=\"son\"", "image.m3u8")
        assertEquals(CauseFin.SON_SEPARE, refus(separe, *variante))
        assertEquals(CauseFin.SON_SEPARE, refus(separe, separe, *variante))
        assertTrue(lire(separe, inclus, *variante) is ListeVariantes)
        assertTrue(lire(inclus, separe, *variante) is ListeVariantes)
        // Un groupe que la variante choisie n'emploie pas ne compte pas.
        assertTrue(lire(separe, "#EXT-X-STREAM-INF:BANDWIDTH=1", "image.m3u8") is ListeVariantes)
    }

    @Test
    fun `une cle AES-128 vaut jusqu'a la suivante, avec ou sans vecteur`() {
        val liste =
            morceaux(
                "a.ts",
                "#EXT-X-KEY:METHOD=AES-128,URI=\"cle?a=1,b=2\",IV=0xAbC",
                "b.ts",
                "c.ts",
                "#EXT-X-KEY:METHOD=AES-128,URI=\"autre\",KEYFORMAT=\"identity\"",
                "d.ts",
                "#EXT-X-KEY:METHOD=NONE",
                "e.ts",
            )
        assertEquals(listOf(null, "cle?a=1,b=2", "cle?a=1,b=2", "autre", null), liste.morceaux.map { it.cle?.lien })
        val annonce = liste.morceaux[1].cle?.vecteur
        assertEquals("abc".padStart(32, '0'), annonce?.enHexa())
        assertNull(liste.morceaux[3].cle?.vecteur)
    }

    @Test
    fun `chaque contenu refuse a sa raison`() {
        val proteges =
            listOf(
                "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\"",
                "#EXT-X-KEY:METHOD=SAMPLE-AES-CTR,URI=\"x\"",
                "#EXT-X-KEY:METHOD=AES-128,URI=\"x\",KEYFORMAT=\"com.apple.streamingkeydelivery\"",
                "#EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\"",
                "#EXT-X-KEY:URI=\"x\"",
            )
        proteges.forEach { assertEquals(CauseFin.PROTEGE, refus(it, "a.ts")) }
        assertEquals(CauseFin.FMP4, refus("#EXT-X-MAP:URI=\"debut.mp4\"", "a.m4s"))
        val illisibles =
            listOf(
                "#EXT-X-BYTERANGE:1000@0",
                "#EXT-X-KEY:METHOD=AES-128",
                "#EXT-X-KEY:METHOD=AES-128,URI=\"x\",IV=0x" + "0".repeat(33),
                "#EXT-X-KEY:METHOD=AES-128,URI=\"x\",IV=zz",
                "#EXT-X-MEDIA-SEQUENCE:-1",
                "#EXT-X-MEDIA-SEQUENCE:9223372036854775807",
                "#EXT-X-MEDIA-SEQUENCE:abc",
            )
        illisibles.forEach { assertEquals(it, CauseFin.FORMAT, refus(it, "a.ts")) }
        val page = "<html></html>".toByteArray().inputStream()
        val erreur = assertThrows(RefusEnregistrement::class.java) { lireListeHls(page) }
        assertEquals(CauseFin.FORMAT, erreur.raison)
    }

    @Test
    fun `une liste demesuree est refusee`() {
        assertEquals(CauseFin.FORMAT, demesuree(generateSequence { "# rien\n" }))
        assertEquals(CauseFin.FORMAT, demesuree(generateSequence { "a.ts\n" }.take(5_001)))
        assertEquals(CauseFin.FORMAT, demesuree(generateSequence { "#EXT-X-STREAM-INF:\na.m3u8\n" }.take(101)))
        assertEquals(CauseFin.FORMAT, demesuree(sequenceOf("a".repeat(8 * 1024 + 1))))
    }

    @Test(timeout = 3_000)
    fun `une liste faite pour ralentir ne ralentit pas`() {
        val lignes = Array(120) { "#EXT-X-MEDIA:" + "A".repeat(8_000) }
        assertTrue(morceaux(*lignes).morceaux.isEmpty())
    }

    @Test
    fun `une liste aux limites passe`() {
        val lignes = Array(5_000) { "$it.ts" }
        assertEquals(5_000, morceaux(*lignes).morceaux.size)
        val variantes = Array(200) { if (it % 2 == 0) "#EXT-X-STREAM-INF:BANDWIDTH=$it" else "$it.m3u8" }
        assertEquals("199.m3u8", (lire(*variantes) as ListeVariantes).lien)
        val long = "a".repeat(8 * 1024)
        assertEquals(long, morceaux(long).morceaux.single().lien)
    }
}
