package app.zapea.coeur.listes

import app.zapea.coeur.essai.m3uFabriquee
import app.zapea.coeur.secrets.ChaineImportee
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val S = "http://tele.invalid"

class LecteurM3uTest {
    private lateinit var infos: InfosListe

    private fun lire(texte: String): List<ChaineImportee> {
        val lecteur = LecteurM3u(ouvrirFlux(texte.toByteArray().inputStream()))
        return lecteur.chaines().toList().also { infos = lecteur.infos() }
    }

    private fun une(extinf: String) = lire("#EXTM3U\n#EXTINF:-1 $extinf\n$S/1.ts\n").single()

    @Test
    fun `tous les champs d'une entree complete sont lus`() {
        val c =
            une(
                "tvg-id=\"un.fr\" tvg-name=\"Autre\" tvg-chno=\"12\" tvg-logo=\"$S/un.png\" " +
                    "group-title=\"Info, sport\" catchup=\"append\" catchup-days=\"5\" " +
                    "catchup-source=\"?utc={utc}\",Chaîne Une, HD",
            )
        assertEquals(listOf("Chaîne Une, HD", "Info, sport", "m:un.fr|Chaîne Une, HD"), listOf(c.nom, c.groupe, c.cle))
        assertEquals(listOf(12, "$S/un.png", "un.fr", "$S/1.ts"), listOf(c.numero, c.logo, c.tvg, c.adresse))
        val relecture = c.relecture!!
        assertEquals(listOf("append", 5, "?utc={utc}"), listOf(relecture.mode, relecture.jours, relecture.source))
    }

    @Test
    fun `les ecritures bancales sont comprises`() {
        assertEquals("Une", une("TVG-ID='a' group-title=Info,Une").nom)
        assertEquals("Info", une("tvg-id=\"a\"group-title=\"Info\",Une").groupe)
        assertEquals("L\"Équipe", une("tvg-id=\"L\"Équipe\" group-title=\"Info\",Une").tvg)
        assertEquals("Une", une("group-title=\"Info,Une").nom)
        assertEquals("Repli", une("tvg-name=\"Repli\",").nom)
        assertEquals("secours", une("tvg-id=\"secours\",").nom)
        assertNull(une("tvg-chno=\"4.1\" tvg-logo=\"data:image/png;base64,xx\",Une").numero)
        assertNull(une("tvg-logo=\"data:image/png;base64,xx\",Une").logo)
    }

    @Test
    fun `le groupe annonce a part ne vaut que pour une entree`() {
        val texte = "#EXTM3U\n#EXTINF:-1,Une\n#EXTGRP:Info\n$S/1\n#EXTVLCOPT:x=y\n#EXTINF:-1,Deux\n$S/2\n"
        assertEquals(listOf("Info", ""), lire(texte).map { it.groupe })
    }

    @Test
    fun `guides et relecture annonces en tete`() {
        val entete = "#EXTM3U x-tvg-url=\"$S/a.xml,$S/b.xml.gz\" catchup=\"shift\" catchup-days=\"2\"\n"
        val c = lire(entete + "#EXTM3U url-tvg=\"$S/a.xml\"\n#EXTINF:0,Une\n$S/1\n").single()
        assertEquals(listOf("$S/a.xml", "$S/b.xml.gz"), infos.guides)
        assertEquals("shift" to 2, c.relecture!!.mode to c.relecture!!.jours)
        assertEquals("shift", une("tvg-rec=\"3\",Une").relecture!!.mode)
        assertNull(une("tvg-rec=\"0\",Une").relecture)
        assertNull(une("catchup=\"http://x.invalid\",Une").relecture)
        val beaucoup = (1..50).joinToString("\n") { "#EXTM3U url-tvg=\"$S/$it.xml\"" }
        lire("$beaucoup\n#EXTINF:0,Une\n$S/1\n")
        assertEquals(10, infos.guides.size)
    }

    @Test
    fun `les entrees illisibles sont comptees, les autres gardees`() {
        val texte =
            listOf(
                "#EXTM3U",
                "#EXTINF:-1,Sans adresse",
                "#EXTINF:-1,Bonne 1",
                "$S/1",
                "$S/sans-nom",
                "#EXTINF:-1,Genre inconnu",
                "fichier:///x",
                "#EXTINF:-1,Trop longue " + "x".repeat(70_000),
                "$S/perdue",
                "# commentaire",
                "#EXTINF:-1,Bonne 2",
                "rtsp://tele.invalid/2",
                "#EXTINF:-1,Film",
                "$S/movie/moi/code/7.mp4",
                "#EXTINF:-1,Dernière sans adresse",
            ).joinToString("\r\n")
        assertEquals(listOf("Bonne 1", "Bonne 2"), lire(texte).map { it.nom })
        assertEquals(5 to 1, infos.ignorees to infos.films)
    }

    @Test
    fun `ce qui n'est pas une liste est refuse avec sa cause`() {
        val video = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\n1.ts\n"
        val maitre = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nbas.m3u8\n"
        listOf("<html></html>", "{\"a\":1}", "[1]", "G\u0000\u0000", video, maitre, "bonjour\nà tous", "$S/1").forEach {
            assertEquals(it, CauseEchec.PAS_UNE_LISTE, cause { lire(it) })
        }
        assertEquals(CauseEchec.VIDE, cause { lire("") })
        assertEquals(CauseEchec.VIDE, cause { lire("#EXTM3U\n") })
        assertEquals(CauseEchec.AUCUNE_CHAINE, cause { lire("#EXTM3U\n#EXTINF:-1,Une\n") })
    }

    @Test
    fun `une tres grande liste est lue au fil de l'eau`() {
        val flux = m3uFabriquee(400_000)
        val chaines = LecteurM3u(ouvrirFlux(flux)).chaines().iterator()
        assertEquals("Chaîne d'essai 1 HD", chaines.next().nom)
        assertTrue("${flux.fournis} octets", flux.fournis < 1_000_000)
    }

    @Test
    fun `dix mille chaines gardent chacune leur cle et leur repere`() {
        val chaines = LecteurM3u(ouvrirFlux(m3uFabriquee(10_000))).chaines().toList()
        assertEquals(10_000, chaines.map { it.cle }.toSet().size)
        assertEquals(10_000, chaines.map { it.repere }.toSet().size)
        assertTrue(chaines.none { it.repere!!.contains("invente") })
    }
}
