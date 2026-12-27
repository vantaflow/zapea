package app.zapea.coeur.listes

import app.zapea.coeur.listes.Genre.FAVORI
import app.zapea.coeur.listes.Genre.MASQUE
import app.zapea.coeur.listes.Genre.VERROU
import app.zapea.coeur.listes.Genre.ZOOM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RapprochementTest {
    private fun t(texte: String) = Trace(texte.substringBefore('/'), texte.substringAfter('/'))

    private fun suivre(
        marques: String,
        avant: String,
        apres: String,
        genre: Genre = FAVORI,
    ): String {
        fun traces(texte: String) = texte.split(' ').filter { it.isNotEmpty() }.map(::t)
        val resultat = rapprocher(traces(marques).map { Marque(genre, it) }, traces(avant), traces(apres))
        return resultat.map { "${it.trace.cle}/${it.trace.empreinte}" }.sorted().joinToString(" ")
    }

    @Test
    fun `une chaine inchangee garde sa marque, quel que soit l'ordre`() {
        assertEquals("a/1", suivre("a/1", "a/1 b/2", "b/2 a/1"))
        assertEquals("a/", suivre("a/", "a/ b/", "b/ a/"))
    }

    @Test
    fun `une adresse ou un nom qui change est suivi, meme l'un apres l'autre`() {
        assertEquals("a/9", suivre("a/1", "a/1 b/2", "a/9 b/2"))
        assertEquals("z/1", suivre("a/1", "a/1 b/2", "z/1 b/2"))
        assertEquals("z/9", suivre(suivre("a/1", "a/1", "z/1"), "z/1", "z/9"))
    }

    @Test
    fun `un doublon deja present ou ajoute ne prend pas la marque`() {
        assertEquals("a/1", suivre("a/1", "a/1", "a/7 a/1"))
        assertEquals("a/1", suivre("a/1", "a/1 a/2", "a/2"))
    }

    @Test
    fun `entre doublons, chacun garde son rang`() {
        assertEquals("a/12", suivre("a/2", "a/1 a/2", "a/11 a/12"))
        assertEquals("a/11 a/12", suivre("a/1 a/2", "a/1 a/2", "a/11 a/12"))
        assertEquals("a/11", suivre("a/2", "a/1 a/2", "a/11"))
    }

    @Test
    fun `une chaine partie attend son retour`() {
        val partie = suivre("a/1", "a/1 b/2", "b/2")
        assertEquals("a/1", partie)
        assertEquals("a/5", suivre(partie, "b/2", "b/2 a/5"))
    }

    @Test
    fun `un verrou s'etend aux nouveaux doublons, pas les autres marques`() {
        assertEquals("a/1 a/7 z/1", suivre("a/1", "a/1", "a/1 a/7 z/1", VERROU))
        listOf(MASQUE, ZOOM).forEach { assertEquals("a/1", suivre("a/1", "a/1", "a/1 a/7 z/1", it)) }
        assertEquals("z/1", suivre("a/1", "a/1", "z/1", ZOOM))
        assertEquals("a/8 a/9", suivre("a/1", "a/1", "a/8 a/9", VERROU))
    }

    @Test
    fun `les trois genres sont suivis separement`() {
        val marques = listOf(Marque(FAVORI, t("a/1")), Marque(VERROU, t("a/1")), Marque(MASQUE, t("b/2")))
        val suivies = rapprocher(marques, listOf(t("a/1"), t("b/2")), listOf(t("a/3"), t("b/2")))
        assertEquals(listOf(Marque(FAVORI, t("a/3")), Marque(VERROU, t("a/3")), Marque(MASQUE, t("b/2"))), suivies)
    }

    @Test
    fun `une empreinte vide ne rapproche rien`() {
        assertEquals("a/", suivre("a/", "a/", "b/"))
    }

    @Test
    fun `une marque de groupe traverse un import sans changer, groupe present ou non`() {
        val groupe = Marque(MASQUE, Trace(cleGroupe("Info"), ""))
        assertEquals(listOf(groupe), rapprocher(listOf(groupe), listOf(t("a/1")), listOf(t("b/2"), t("g/"))))
    }

    @Test
    fun `des milliers de marques se suivent vite`() {
        val avant = List(20_000) { Trace("c$it", "e$it") }
        val apres = avant.map { it.copy(empreinte = "n" + it.empreinte) }
        val debut = System.nanoTime()
        val suivies = rapprocher(avant.map { Marque(VERROU, it) }, avant, apres)
        val duree = (System.nanoTime() - debut) / 1_000_000
        assertEquals(apres.toSet(), suivies.map { it.trace }.toSet())
        assertTrue("$duree ms", duree < 5_000)
    }

    @Test
    fun `un meme nom repete des milliers de fois reste rapide`() {
        val avant = List(20_000) { Trace("c", "e$it") }
        val apres = List(20_000) { Trace("c", "n$it") }
        val debut = System.nanoTime()
        val suivies = rapprocher(avant.map { Marque(VERROU, it) }, avant, apres)
        val duree = (System.nanoTime() - debut) / 1_000_000
        assertTrue("$duree ms", duree < 5_000)
        assertTrue(suivies.map { it.trace }.containsAll(apres))
    }

    @Test
    fun `une famille se suit de proche en proche`() {
        val toutes = listOf("a/1", "a/2", "b/2", "b/3", "c/9", "x/", "y/").map(::t)
        assertEquals(listOf("a/1", "a/2", "b/2", "b/3").map(::t).toSet(), famille(setOf(t("a/1")), toutes))
        assertEquals(setOf(t("x/")), famille(setOf(t("x/")), toutes))
        assertEquals(setOf(t("z/0")), famille(setOf(t("z/0")), toutes))
    }

    @Test
    fun `la saisie est completee ou refusee`() {
        assertEquals("http://x.invalid/a", accesM3u(" x.invalid/a ")!!.adresse)
        assertEquals("https://x.invalid", accesM3u("https://x.invalid")!!.adresse)
        assertNull(accesM3u("  "))
        assertEquals("moi", accesXtream("x.invalid", " moi ", "code")!!.utilisateur)
        listOf(listOf("", "a", "b"), listOf("x", " ", "b"), listOf("x", "a", "")).forEach { (s, u, c) ->
            assertNull(accesXtream(s, u, c))
        }
    }

    @Test
    fun `le compte se retrouve dans un lien de fournisseur`() {
        fun lien(
            nom: String,
            code: String,
        ) = "x.invalid:80/a/get.php?username=$nom&password=$code&type=m3u_plus#z"
        val compte = compteDansLien(" http://${lien("m%26oi", "c+d")} ")!!
        val lus = listOf(compte.serveur, compte.utilisateur, compte.motDePasse)
        assertEquals(listOf("http://x.invalid:80/a", "m&oi", "c d"), lus)
        assertEquals("%zz", compteDansLien(lien("a", "%zz"))!!.motDePasse)
        val autres = listOf("", lien("a", "b").replace("get.php", "liste.m3u"), "x.invalid/get.php?username=a")
        autres.forEach { assertNull(it, compteDansLien(it)) }
    }
}
