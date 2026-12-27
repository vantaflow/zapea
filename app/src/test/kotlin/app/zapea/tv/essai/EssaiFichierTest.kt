package app.zapea.tv.essai

import org.junit.Assert.assertEquals
import org.junit.Test

class EssaiFichierTest {
    @Test
    fun `chaque resultat a son message`() {
        val resultats =
            listOf(
                ResultatFichier.Ouvert("liste.m3u", 12),
                ResultatFichier.Cree("essai.txt"),
                ResultatFichier.Annule,
                ResultatFichier.SelecteurAbsent,
                ResultatFichier.Erreur("IOException"),
            )
        assertEquals(resultats.size, resultats.map { messageFichier(it).texte }.toSet().size)
    }

    @Test
    fun `le nom et la taille sont donnes au message`() {
        assertEquals(listOf<Any>("liste.m3u", 12L), messageFichier(ResultatFichier.Ouvert("liste.m3u", 12)).valeurs)
    }

    @Test
    fun `une cle presente et une cle absente se distinguent`() {
        assertEquals(listOf<Any>("KINGSTON"), messageCle(listOf("KINGSTON")).valeurs)
        assertEquals(emptyList<Any>(), messageCle(emptyList()).valeurs)
    }
}
