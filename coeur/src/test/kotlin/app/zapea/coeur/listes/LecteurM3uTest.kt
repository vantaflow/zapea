package app.zapea.coeur.listes

import app.zapea.coeur.essai.FluxFabrique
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

    private fun films(texte: String): List<TitreImporte> {
        val lecteur = LecteurM3u(ouvrirFlux(texte.toByteArray().inputStream()), garderFilms = true)
        lecteur.chaines().count()
        infos = lecteur.infos()
        return lecteur.filmsGardes
    }

    private val chaine = "#EXTM3U\n#EXTINF:-1,Une\n$S/1.ts\n"

    @Test
    fun `les films sont gardes a part avec leur groupe, et les episodes avec leur serie`() {
        val texte =
            chaine +
                "#EXTINF:-1 tvg-logo=\"$S/a.jpg\" group-title=\"Drames\",Film A\n$S/movie/moi/code/7.MKV\n" +
                "#EXTINF:-1 group-title=\"Séries\",Ma Série S01E02 Le début\n$S/series/moi/code/8.avi?x=1\n" +
                "#EXTINF:-1 group-title=\"Séries\",Sans numéro\n$S/series/moi/code/9\n" +
                "#EXTINF:-1,\n$S/movie/moi/code/10.mp4\n#EXTINF:-1,Illisible\nfichier:///movie/a/b/1.mp4\n" +
                "#EXTINF:-1,Film S01E02\n$S/movie/moi/code/11.mp4\n"
        val gardes = films(texte)
        assertEquals(listOf("Film A", "Ma Série S01E02 Le début", "Sans numéro", "Film S01E02"), gardes.map { it.nom })
        assertEquals(listOf("Drames", "Séries", "Séries", ""), gardes.map { it.groupe })
        assertEquals(listOf("mkv", "avi", "mp4", "mp4"), gardes.map { it.conteneur })
        assertEquals(listOf(Sorte.FILM, Sorte.SERIE, Sorte.SERIE, Sorte.FILM), gardes.map { it.sorte })
        assertEquals(listOf(null, NomEpisode("Ma Série", 1, 2, "Le début"), null, null), gardes.map { it.episode })
        assertEquals(listOf("m:|Film A", "$S/a.jpg"), listOf(gardes[0].cle, gardes[0].affiche))
        assertEquals("$S/movie/moi/code/7.MKV", gardes[0].adresse)
        assertEquals(0 to 6, infos.ignorees to infos.films)
        assertEquals("TitreImporte(m:|Film A)", gardes[0].toString())
    }

    @Test
    fun `au dela du plafond les films sont comptes mais pas gardes`() {
        fun liste(garder: Boolean): LecteurM3u {
            val films = (1..50_010).asSequence().map { "#EXTINF:-1,Film $it\n$S/movie/moi/code/$it.mkv\n" }
            val lecteur = LecteurM3u(ouvrirFlux(FluxFabrique(sequenceOf(chaine) + films)), garderFilms = garder)
            assertEquals(1, lecteur.chaines().count())
            assertEquals(50_010, lecteur.infos().films)
            return lecteur
        }
        assertEquals(50_000, liste(garder = true).filmsGardes.size)
        assertEquals(0, liste(garder = false).filmsGardes.size)
    }

    @Test
    fun `des adresses demesurees ne remplissent pas la memoire`() {
        val longue = "x".repeat(8_000)
        val films = (1..3_000).asSequence().map { "#EXTINF:-1,Film $it\n$S/movie/moi/code/$longue$it.mkv\n" }
        val lecteur = LecteurM3u(ouvrirFlux(FluxFabrique(sequenceOf(chaine) + films)), garderFilms = true)
        lecteur.chaines().count()
        val gardes = lecteur.filmsGardes
        assertEquals(3_000, lecteur.infos().films)
        assertTrue("${gardes.size} gardés", gardes.size in 900..1_100)
        assertTrue(gardes.sumOf { it.adresse!!.length + it.repere!!.length } <= 16_000_000)
    }
}
