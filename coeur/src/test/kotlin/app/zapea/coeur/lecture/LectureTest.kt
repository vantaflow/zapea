package app.zapea.coeur.lecture

import app.zapea.coeur.essai.Constat
import app.zapea.coeur.essai.Piste
import app.zapea.coeur.essai.TypePiste
import app.zapea.coeur.essai.nomCodec
import app.zapea.coeur.listes.Trace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LectureTest {
    private fun vue(
        nom: String,
        groupe: String? = null,
    ) = Vue(1, groupe, Trace("m:|$nom", "e$nom"))

    @Test
    fun `la ligne choisie reste visible partout`() {
        var f = Fenetre(nombre = 10_000, lignes = 9)
        assertSame(f, f.deplacer(-1))
        repeat(3_000) {
            f = f.deplacer(if (it % 5 == 4) -3 else 7)
            assertTrue(f.choisie in f.visibles && f.visibles.count() == 9)
        }
        f = f.viser(9_999)
        assertEquals(9_991..9_999, f.visibles)
        assertSame(f, f.deplacer(1))
        assertEquals(4_996..5_004, f.centrer(5_000).visibles)
    }

    @Test
    fun `une colonne vide ou courte ne plante pas`() {
        val vide = Fenetre(0, 9)
        assertTrue(vide.visibles.isEmpty())
        assertSame(vide, vide.deplacer(1))
        assertEquals(0..2, Fenetre(3, 9).viser(2).visibles)
    }

    @Test
    fun `deux appuis reviennent a la premiere chaine`() {
        val vues = Vues().voir(vue("a", "Info")).voir(vue("b"))
        assertEquals(vue("a", "Info"), vues.avantDe(vue("b")))
        val retour = vues.voir(vue("a", "Info"))
        assertEquals(vue("b"), retour.avantDe(vue("a")))
        // Une chaîne en panne n'est pas retenue : on revient à la dernière vraiment vue.
        assertEquals(vue("b"), vues.avantDe(vue("panne")))
        assertNull(Vues().avantDe(vue("a")))
        assertEquals(vues, vues.voir(vue("b")))
    }

    @Test
    fun `les chaines vues se relisent, un texte abime est ignore`() {
        val favori = vue("c").copy(favoris = true)
        listOf(Vues(), Vues(vue("a")), Vues(vue("a", ""), vue("b", "+Info -")), Vues(favori, vue("a", "*"))).forEach {
            assertEquals(it, Vues.depuis(it.enTexte()))
        }
        listOf(null, "", "abc", "1\n-", "x\n-\na\nb").forEach { assertEquals(Vues(), Vues.depuis(it)) }
    }

    @Test
    fun `un numero se tape chiffre par chiffre`() {
        fun taper(vararg chiffres: Int) = chiffres.fold(Numero()) { n, c -> n.ajouter(c) }
        assertEquals(12, taper(0, 1, 2).valeur)
        assertEquals("0", taper(0, 0).chiffres)
        assertEquals("12345", taper(1, 2, 3, 4, 5, 6).chiffres)
        assertEquals(1, taper(1, 2).effacer().valeur)
        assertNull(Numero().effacer().valeur)
    }

    @Test
    fun `une radio commence sans image, une video non`() {
        val son = Piste(TypePiste.SON, "mp4a-latm")
        val image = Piste(TypePiste.IMAGE, "avc")
        assertTrue(Constat(listOf(son), enLecture = true).commencee)
        assertFalse(Constat(listOf(son, image), enLecture = true).commencee)
        assertTrue(Constat(listOf(son, image), imageAffichee = true).commencee)
        assertFalse(Constat(enLecture = true).commencee)
        assertEquals(listOf("H.264", "AAC", "inconnu"), listOf("avc", "mp4a-latm", "inconnu").map(::nomCodec))
    }
}
