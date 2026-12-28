package app.zapea.coeur.guide

import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.essai.guideXmltv
import app.zapea.coeur.essai.heure
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.ouvrirFlux
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

private const val HEURE = 3_600_000L

class XmltvTest {
    private val maintenant = heureXmltv("20261227200000 +0000")!!

    private fun lecteur(
        texte: String,
        vararg cles: String,
        jours: Int = 1,
        octets: ByteArray = texte.toByteArray(),
    ) = LecteurXmltv(octets.inputStream(), Connues(cles.associateWith { jours }, maintenant))

    private fun programme(
        titre: String,
        chaine: String = "a",
        debut: String = "20261227200000 +0000",
        fin: String? = "20261227210000 +0000",
        suite: String = "",
    ): String {
        val stop = fin?.let { "stop=\"$it\"" }.orEmpty()
        return "<programme start=\"$debut\" $stop channel=\"$chaine\"><title>$titre</title>$suite</programme>"
    }

    private fun titres(lecteur: LecteurXmltv) = lecteur.programmes().map { it.titre }.toList()

    @Test
    fun `les heures se lisent avec leur decalage`() {
        assertEquals(1_798_398_000_000 + 3 * HEURE, heureXmltv("20261227220000 +0000"))
        val attendue = heureXmltv("20261227190000 +0000")
        val pareilles = listOf("20261227200000 +0100", "20261227200000 +01:00", "202612271900", "20261227190000Z")
        (pareilles + "20261227140000 -0500").forEach { assertEquals(it, attendue, heureXmltv(it)) }
        assertEquals(24 * HEURE, heureXmltv("20280301000000")!! - heureXmltv("20280229000000")!!)
        assertEquals(24 * HEURE, heureXmltv("20270101000000")!! - heureXmltv("20261231000000")!!)
        val fausses = listOf("", "demain", "20261327000000", "20261200000000", "20261227250000")
        fausses.forEach { assertNull(it, heureXmltv(it)) }
        assertEquals("20261227220000 +0000", heure(heureXmltv("20261227220000 +0000")!!))
        assertEquals("20280229233000 +0000", heure(heureXmltv("20280229233000 +0000")!!))
    }

    @Test
    fun `un programme garde titre, resume et heures`() {
        val suite = "<sub-title>Épisode 3</sub-title><desc lang=\"fr\">Un &amp; deux</desc>"
        val lecteur = lecteur("<tv>${programme("Le journal", suite = suite)}</tv>", "i:a")
        val lu = lecteur.programmes().single()
        assertEquals(listOf("Le journal", "Un & deux"), listOf(lu.titre, lu.resume))
        assertEquals(maintenant to maintenant + HEURE, lu.debut to lu.fin)
        assertEquals(setOf("i:a"), lu.canal.cles)
        assertTrue(lecteur.bilan().complet)
        val sansResume = lecteur(programme("X", suite = "<sub-title>Épisode 3</sub-title>"), "i:a")
        assertEquals("Épisode 3", sansResume.programmes().single().resume)
    }

    @Test
    fun `une chaine se rattache par son identifiant, sinon par son nom s'il est unique`() {
        assertEquals("i:un.fr", cleGuide(" UN.fr ", "Autre"))
        assertEquals("n:tele ete", cleGuide("", " Télé   Été "))
        assertEquals("", cleGuide(" ", " "))
        val chaines =
            "<channel id=\"1\"><display-name>Télé Été</display-name></channel>" +
                "<channel id='2'><display-name>Double</display-name></channel>" +
                "<channel id=\"3\"><display-name>double</display-name></channel>"
        val texte = "<tv>$chaines${listOf("1", "2", "3", "4").joinToString("") { programme("P$it", it) }}</tv>"
        assertEquals(listOf("P1"), titres(lecteur(texte, "n:tele ete", "n:double")))
        assertEquals(listOf("P2", "P4"), titres(lecteur(texte, "i:2", "i:4")))
    }

    @Test
    fun `une erreur au milieu n'emporte pas la suite`() {
        val longs = "x".repeat(300_000)
        val texte =
            "<tv>" + programme("A") +
                "<programme start=\"20261227200000\" channel=\"a\"><title>Jamais fermé" +
                programme("B") +
                programme("x").replace("</title>", "</desc>") +
                programme("C", debut = "n'importe quoi") +
                programme("D", debut = "20261227230000 +0000") +
                programme(longs) +
                programme("Tom & Jerry &eacute;") +
                programme("Bell\u0007e") +
                programme("") +
                programme("E") + "</tv>"
        val lecteur = lecteur(texte, "i:a")
        assertEquals(listOf("A", "B", "Tom & Jerry &eacute;", "Bell e", "E"), titres(lecteur))
        assertEquals(6, lecteur.bilan().ignores)
        assertEquals(5, lecteur.bilan().gardes)
    }

    @Test
    fun `une fin absente vient du programme suivant`() {
        val texte =
            programme("A", fin = null) +
                programme("Autre chaîne", "b", debut = "20261227201000 +0000") +
                programme("B", debut = "20261227203000 +0000", fin = null)
        val lus = lecteur(texte, "i:a", "i:b").programmes().associate { it.titre to it.fin - it.debut }
        assertEquals(mapOf("Autre chaîne" to 50 * 60_000L, "A" to 30 * 60_000L, "B" to HEURE), lus)
        val trop = lecteur(programme("Long", fin = "20270105000000 +0000"), "i:a").programmes().single()
        assertEquals(24 * HEURE, trop.fin - trop.debut)
    }

    @Test
    fun `les anciens codages sont lus`() {
        val texte = "<tv>${programme("Été à Noël")}</tv>"
        val windows = lecteur("", "i:a", octets = texte.toByteArray(charset("windows-1252")))
        assertEquals(listOf("Été à Noël"), titres(windows))
        val grec = "<?xml version=\"1.0\" encoding=\"ISO-8859-7\"?><tv>${programme("Ειδήσεις")}</tv>"
        assertEquals(listOf("Ειδήσεις"), titres(lecteur("", "i:a", octets = grec.toByteArray(charset("ISO-8859-7")))))
    }

    @Test
    fun `aucune entite ni definition exterieure n'est ouverte`() {
        val entites =
            "<!DOCTYPE tv SYSTEM \"http://x.invalid/a.dtd\" [<!ENTITY f SYSTEM \"file:///etc/passwd\">" +
                "<!ENTITY a \"aaaa\"><!ENTITY b \"&a;&a;&a;\">]>"
        val texte = "$entites<tv><!-- ${programme("Caché")} -->${programme("Lu &f; &b;")}${programme("Suite")}</tv>"
        assertEquals(listOf("Lu &f; &b;", "Suite"), titres(lecteur(texte, "i:a")))
        // Même une définition glissée dans un bloc reste sans effet.
        val dedans = programme("X").replace("<title>", "<!DOCTYPE tv SYSTEM \"file:///etc/passwd\"><title>")
        assertEquals(listOf("Suite"), titres(lecteur(dedans + programme("Suite"), "i:a")))
    }

    @Test
    fun `seule la periode utile est gardee, selon la relecture`() {
        val ids = listOf("a")
        val debut = maintenant - 10 * JOUR_MS

        fun gardes(jours: Int): Int {
            val flux = FluxFabrique(guideXmltv(ids, debut, 20 * 24))
            return LecteurXmltv(flux, Connues(mapOf("i:a" to jours), maintenant)).programmes().count()
        }
        assertEquals(listOf(4, 4, 6, 10, 10), listOf(0, 1, 3, 7, 30).map { gardes(it) / 24 })
        val inconnues = LecteurXmltv(FluxFabrique(guideXmltv(ids, debut, 50)), Connues(emptyMap(), maintenant))
        assertEquals(0, inconnues.programmes().count())
        assertEquals(0, inconnues.bilan().ignores)
    }

    @Test
    fun `un gros guide passe vite et sans remplir la memoire`() {
        val ids = List(4_000) { "c$it" }
        val connues = Connues(ids.take(200).associate { "i:$it" to 1 }, maintenant)
        val debut = System.nanoTime()
        val lecteur = LecteurXmltv(FluxFabrique(guideXmltv(ids, maintenant, 48)), connues)
        assertEquals(200 * 48, lecteur.programmes().count())
        val duree = (System.nanoTime() - debut) / 1_000_000
        assertTrue("$duree ms", duree < 20_000)
        assertTrue(lecteur.bilan().complet)
    }

    @Test
    fun `une chaine ne peut pas avoir des milliers de programmes d'une seconde`() {
        val secondes = (10..59).joinToString("") { programme("S", fin = "202612272000$it +0000") }
        assertTrue(titres(lecteur(secondes, "i:a")).isEmpty())
        val flux = FluxFabrique(guideXmltv(listOf("a"), maintenant, 4_000, minutes = 1))
        val lecteur = LecteurXmltv(flux, Connues(mapOf("i:a" to 1), maintenant))
        assertEquals(2_000, lecteur.programmes().count())
        assertEquals(2_000, lecteur.bilan().ignores)
        // Commencé il y a mille ans et jamais fini : ramené à un jour, donc hors période.
        val ancien = programme("X", debut = "10261227200000 +0000", fin = "20271227200000 +0000")
        assertTrue(titres(lecteur(ancien, "i:a")).isEmpty())
    }

    @Test
    fun `des chaines sans fin ne remplissent pas la memoire`() {
        val chaines =
            generateSequence(0) { it + 1 }.take(400_000).map {
                "<channel id=\"x$it\"><display-name>${"n".repeat(150)}$it</display-name></channel>" +
                    "<programme start=\"20261227200000\" channel=\"y$it\"><title>T</title></programme>"
            }
        val lecteur = LecteurXmltv(FluxFabrique(chaines + programme("Bon")), Connues(mapOf("i:a" to 1), maintenant))
        val avant = memoire()
        var pendant = 0L
        assertEquals(1, lecteur.programmes().onEach { pendant = memoire() }.count())
        assertTrue("${pendant - avant} octets", pendant - avant < 60_000_000)
    }

    private fun memoire(): Long {
        System.gc()
        return Runtime.getRuntime().run { totalMemory() - freeMemory() }
    }

    @Test
    fun `un en-tete fabrique ne ralentit pas la lecture`() {
        val piege = "<programme ${"a".repeat(4_000)} channel=\"a\"></programme>"
        val debut = System.nanoTime()
        titres(lecteur(piege.repeat(2_000) + programme("Bon"), "i:a"))
        val duree = (System.nanoTime() - debut) / 1_000_000
        assertTrue("$duree ms", duree < 10_000)
    }

    @Test
    fun `un guide trop gros, coupe ou faux est reconnu`() {
        val sortie = ByteArrayOutputStream()
        GZIPOutputStream(sortie).use { gzip -> repeat(100) { gzip.write(ByteArray(100_000)) } }
        val bombe = ouvrirFlux(sortie.toByteArray().inputStream(), 1_000_000)
        assertEquals(CauseEchec.TROP_GROS, cause { LecteurXmltv(bombe, Connues(emptyMap(), 0)).programmes().count() })
        assertEquals(CauseEchec.PAS_UNE_LISTE, cause { titres(lecteur("<html>programme</html>", "i:a")) })
        val coupe = lecteur("<tv>${programme("A")}<programme start=", "i:a")
        assertEquals(listOf("A"), titres(coupe))
        assertFalse(coupe.bilan().complet)
    }

    private fun cause(action: () -> Unit) = assertThrows(EchecLecture::class.java) { action() }.raison
}
