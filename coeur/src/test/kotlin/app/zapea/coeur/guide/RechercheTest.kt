package app.zapea.coeur.guide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RechercheTest {
    private fun mots(texte: String) = recherche(texte)?.mots

    private fun demandes(texte: String) = recherche(texte)!!.demandes

    @Test
    fun `accents, majuscules et signes ne comptent pas`() {
        assertEquals(listOf("tele", "ete"), mots("  TÉLÉ-Été ! "))
        assertEquals(listOf("l", "equipe"), mots("L'Équipe"))
        assertEquals(listOf("coeur"), mots("Cœur"))
        assertEquals(listOf("journal"), mots("journal Journal"))
        assertEquals("13", mots("13")!!.single())
        listOf("", " ", "a", "é", "?!", "* -").forEach { assertNull(it, recherche(it)) }
        assertEquals(8, mots((1..30).joinToString(" ") { "m$it" })!!.size)
    }

    @Test
    fun `la demande ne contient aucun signe special`() {
        assertEquals(listOf("journal* near* or*"), demandes("journal\" NEAR(* OR -:^"))
        assertEquals(listOf("equipe*"), demandes("l'équipe"))
        assertEquals(listOf("a b"), demandes("a b"))
        assertEquals(listOf("coeur*", "cœur*"), demandes("coeur"))
    }

    @Test
    fun `les programmes proches de maintenant passent d'abord`() {
        val passes = listOf(Place(1, 0, 10), Place(5, 50, 100))
        val places = passes + listOf(Place(2, 95, 105), Place(3, 200, 210), Place(4, 110, 120))
        assertEquals(listOf(2L, 4L, 3L, 5L, 1L), ordonner(places, 100).map { it.id })
    }
}
