package app.zapea.coeur.lecture

import app.zapea.coeur.essai.Piste
import app.zapea.coeur.essai.TypePiste
import app.zapea.coeur.listes.Genre
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageTest {
    private fun taille(
        format: FormatImage,
        ratio: Float,
    ): Pair<Int, Int> {
        val (largeur, hauteur) = cadre(format, ratio, 1_600f, 900f)
        return Math.round(largeur) to Math.round(hauteur)
    }

    @Test
    fun `chaque format place l'image comme annonce`() {
        val carree = 4f / 3
        assertEquals(1_200 to 900, taille(FormatImage.AJUSTE, carree))
        assertEquals(1_600 to 1_200, taille(FormatImage.ZOOM, carree))
        assertEquals(1_600 to 800, taille(FormatImage.AJUSTE, 2f))
        assertEquals(1_800 to 900, taille(FormatImage.ZOOM, 2f))
        FormatImage.entries.forEach { assertEquals(1_600 to 900, taille(it, 16f / 9)) }
        listOf(carree, 2f).forEach { assertEquals(1_600 to 900, taille(FormatImage.REMPLI, it)) }
        listOf(0f, -1f, 0.0001f, 100_000f, Float.NaN, Float.POSITIVE_INFINITY).forEach { absurde ->
            FormatImage.entries.forEach { assertEquals("$absurde", 1_600 to 900, taille(it, absurde)) }
        }
    }

    @Test
    fun `le format se relit depuis les marques de la chaine`() {
        FormatImage.entries.forEach { assertEquals(it, FormatImage.depuis(listOfNotNull(it.genre, Genre.FAVORI))) }
        assertEquals(FormatImage.ZOOM, FormatImage.depuis(listOf(Genre.REMPLI, Genre.ZOOM)))
    }

    @Test
    fun `une piste choisie se retrouve apres une reconnexion`() {
        val francais = Piste(TypePiste.SON, "aac", langue = "fr")
        val anglais = Piste(TypePiste.SON, "aac", langue = "en")
        assertEquals(1, retrouverPiste(listOf(francais, anglais), anglais, 1))
        assertEquals(0, retrouverPiste(listOf(anglais, francais), anglais.copy(choisie = true), 1))
        assertEquals(1, retrouverPiste(listOf(francais, francais), francais, 1))
        assertNull(retrouverPiste(listOf(francais), anglais, 1))
    }
}
