package app.zapea.coeur.listes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NomEpisodeTest {
    @Test
    fun `serie, saison et numero sont lus dans le nom`() {
        val attendus =
            mapOf(
                "Ma Série S01E02" to NomEpisode("Ma Série", 1, 2, ""),
                "Ma Série S01 E02" to NomEpisode("Ma Série", 1, 2, ""),
                "FR - Ma Série (2020) - s3e11 - La fin" to NomEpisode("FR - Ma Série (2020)", 3, 11, "La fin"),
                "Ma Série (S01E02) Le début" to NomEpisode("Ma Série", 1, 2, "Le début"),
                "Ma.Série.1x02.Le début" to NomEpisode("Ma.Série", 1, 2, "Le début"),
                "Ma Série 1920x1080 S2E104" to NomEpisode("Ma Série 1920x1080", 2, 104, ""),
                "Journal S2023E05" to NomEpisode("Journal", 2023, 5, ""),
            )
        attendus.forEach { (nom, attendu) -> assertEquals(nom, attendu, lireNomEpisode(nom)) }
    }

    @Test
    fun `un nom sans episode ou sans serie reste un titre simple`() {
        val simples =
            listOf(
                "",
                "Ma Série",
                "Film 1920x1080",
                "Film 720x480",
                "S01E02",
                " - 1x02",
                "Ma Série S01",
                "Ma Série E02",
                "Gares1E2",
                "Film 1x2",
                "Film x264",
            )
        simples.forEach { assertNull(it, lireNomEpisode(it)) }
    }
}
