package app.zapea.coeur.listes

import app.zapea.coeur.listes.Genre.FAVORI
import app.zapea.coeur.listes.Genre.MASQUE
import app.zapea.coeur.listes.Genre.VERROU
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        assertEquals("a/1", suivre("a/1", "a/1", "a/1 a/7 z/1", MASQUE))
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
    fun `la saisie est completee ou refusee`() {
        assertEquals("http://x.invalid/a", accesM3u(" x.invalid/a ")!!.adresse)
        assertEquals("https://x.invalid", accesM3u("https://x.invalid")!!.adresse)
        assertNull(accesM3u("  "))
        assertEquals("moi", accesXtream("x.invalid", " moi ", "code")!!.utilisateur)
        listOf(listOf("", "a", "b"), listOf("x", " ", "b"), listOf("x", "a", "")).forEach { (s, u, c) ->
            assertNull(accesXtream(s, u, c))
        }
    }
}
