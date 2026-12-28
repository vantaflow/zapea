package app.zapea.coeur.lecture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlancheTest {
    @Test
    fun `aux quatre bords rien ne bouge`() {
        val planche = Planche(nombre = 12, colonnes = 4, lignes = 2)
        assertSame(planche, planche.deplacer(-1, 0))
        assertSame(planche, planche.deplacer(0, -1))
        val fin = planche.viser(11)
        assertSame(fin, fin.deplacer(1, 0))
        assertSame(fin, fin.deplacer(0, 1))
        assertTrue(planche.auBordGauche)
        assertFalse(fin.auBordGauche)
    }

    @Test
    fun `gauche et droite ne changent jamais de ligne`() {
        val planche = Planche(12, 4, 2).viser(3)
        assertSame(planche, planche.deplacer(1, 0))
        assertEquals(2, planche.deplacer(-1, 0).choisi)
        assertEquals(7, planche.deplacer(0, 1).choisi)
    }

    @Test
    fun `sous une derniere ligne courte, bas vise le dernier titre`() {
        val planche = Planche(10, 4, 2).viser(7)
        val bas = planche.deplacer(0, 1)
        assertEquals(9, bas.choisi)
        assertEquals(1, bas.premiere)
        assertEquals(4..9, bas.visibles)
        assertSame(bas, bas.deplacer(1, 0))
        assertEquals(5, bas.deplacer(0, -1).choisi)
    }

    @Test
    fun `la grille defile pour garder le choix visible`() {
        var planche = Planche(20_000, 6, 2)
        repeat(100) { planche = planche.deplacer(0, 1) }
        assertEquals(600 to 99, planche.choisi to planche.premiere)
        planche = planche.deplacer(0, 5_000)
        assertEquals(19_998, planche.choisi)
        assertEquals(planche.choisi, planche.deplacer(-1, 0).choisi)
        assertTrue(planche.choisi in planche.visibles)
        assertEquals(19_992..19_999, planche.visibles)
        assertEquals(0, planche.deplacer(0, -9_999).choisi)
    }

    @Test
    fun `un chargement ou une autre taille garde le titre choisi`() {
        val planche = Planche(100, 5, 2).viser(47)
        assertEquals(planche.copy(nombre = 200), planche.agrandir(200))
        assertSame(planche, planche.agrandir(100))
        assertEquals(9, planche.agrandir(10).choisi)
        val autre = planche.cadrer(7, 3)
        assertEquals(47, autre.choisi)
        assertTrue(47 in autre.visibles)
        assertSame(autre, autre.cadrer(7, 3))
    }

    @Test
    fun `une grille vide ne montre rien`() {
        val vide = Planche(0, 4, 2)
        assertTrue(vide.visibles.isEmpty())
        assertSame(vide, vide.deplacer(1, 1))
        val videe = Planche(5, 4, 2).viser(4).agrandir(0)
        assertTrue(videe.visibles.isEmpty())
    }
}
