package app.zapea.coeur.listes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LecteurFichesTest {
    private fun flux(texte: String) = texte.toByteArray().inputStream()

    private fun film(texte: String) = lireFicheFilm(flux(texte))

    private fun serie(episodes: String) = lireFicheSerie(flux("{\"info\":[],\"episodes\":$episodes}"))

    private fun un(
        id: Int,
        numero: Int,
        saison: Int? = null,
    ): String {
        val annonce = saison?.let { ",\"season\":$it" }.orEmpty()
        return "{\"id\":\"$id\",\"episode_num\":$numero,\"title\":\"E$id\"$annonce,\"container_extension\":\"mkv\"}"
    }

    private fun ordre(fiche: FicheSerie) = fiche.episodes.map { "${it.cle} ${it.saison}x${it.numero}" }

    @Test
    fun `une fiche de film est lue avec ses champs`() {
        val fiche =
            film(
                "{\"info\":{\"plot\":\"Une \\n histoire\",\"genre\":\"Drame\",\"releasedate\":\"2019-04-01\"," +
                    "\"rating\":\"7.5\",\"duration_secs\":6120},\"movie_data\":{\"container_extension\":\"MKV\"}}",
            )
        assertEquals(listOf("Une histoire", "Drame", "2019"), listOf(fiche.resume, fiche.genre, fiche.annee))
        assertEquals(listOf("7.5", 6_120_000L, "mkv"), listOf(fiche.note, fiche.dureeMs, fiche.conteneur))
    }

    @Test
    fun `une duree ecrite en heures est comprise, une duree folle est inconnue`() {
        fun duree(champs: String) = film("{\"info\":{$champs}}").dureeMs
        assertEquals(6_120_000L, duree("\"duration\":\"01:42:00\""))
        assertEquals(6_120_000L, duree("\"duration_secs\":0,\"duration\":\"01:42:00\""))
        assertEquals(0L, duree("\"duration_secs\":999999999"))
        assertEquals(0L, duree("\"duration\":\"bientôt\""))
    }

    @Test
    fun `une fiche sans rien a dire n'est pas une erreur`() {
        val vide = film("{\"info\":[],\"movie_data\":{}}")
        assertNull(vide.resume ?: vide.genre ?: vide.annee ?: vide.note ?: vide.conteneur)
        assertEquals(0, serie("[]").episodes.size)
        assertEquals(0, serie("null").episodes.size)
    }

    @Test
    fun `les trois formes d'episodes donnent le meme ordre`() {
        val attendu = listOf("e:11 1x1", "e:12 1x2", "e:21 2x1", "e:22 2x10", "e:1 0x1")
        val speciaux = "[${un(1, 1)}]"
        val une = "[${un(12, 2)},${un(11, 1)}]"
        val deux = "[${un(22, 10)},${un(21, 1)}]"
        assertEquals(attendu, ordre(serie("{\"2\":$deux,\"0\":$speciaux,\"1\":$une}")))
        assertEquals(attendu, ordre(serie("[$speciaux,$une,$deux]")))
        val plate = listOf(un(22, 10, 2), un(1, 1, 0), un(12, 2, 1), un(21, 1, 2), un(11, 1, 1))
        assertEquals(attendu, ordre(serie(plate.joinToString(",", "[", "]"))))
    }

    @Test
    fun `la saison de l'episode l'emporte, et une place remplace un numero absent`() {
        assertEquals(listOf("e:7 3x4"), ordre(serie("{\"1\":[${un(7, 4, 3)}]}")))
        assertEquals(listOf("e:5 2x1", "e:6 2x2"), ordre(serie("{\"2\":[{\"id\":5},{\"id\":6}]}")))
        assertEquals(listOf("e:5 1x1"), ordre(serie("{\"autre\":[{\"id\":5}]}")))
        // Des numéros fous sont ignorés, comme s'ils manquaient.
        assertEquals(listOf("e:7 1x1"), ordre(serie("{\"1\":[${un(7, 2_000_000_000, 99_999)}]}")))
        assertEquals(listOf("e:5 9999x1"), ordre(serie("{\"2000000000\":[{\"id\":5}]}")))
    }

    @Test
    fun `doublons et identifiants douteux partent`() {
        val douteux = "{\"id\":\"../9\",\"episode_num\":2}"
        assertEquals(listOf("e:5 1x1"), ordre(serie("{\"1\":[${un(5, 1)},${un(5, 1)},$douteux,\"rien\",null]}")))
    }

    @Test
    fun `aucune adresse ne passe dans un texte`() {
        val fiche = film("{\"info\":{\"plot\":\"Voir http://x.invalid/secret\"}}")
        assertEquals("Voir", fiche.resume)
    }

    @Test
    fun `une longue serie est lue, une reponse demesuree est refusee`() {
        val mille = (1..4_000).joinToString(",", "{\"1\":[", "]}") { "{\"id\":$it,\"title\":\"${"x".repeat(200)}\"}" }
        assertEquals(4_000, serie(mille).episodes.size)

        fun texte(longueur: Int) = "{\"info\":{\"plot\":\"${"x".repeat(longueur)}\"}}"
        assertEquals(CauseEchec.PAS_UNE_LISTE, cause { lireFicheSerie(flux(texte(2_100_000))) })
        // Une fiche de film est petite : la même taille y est refusée bien plus tôt.
        assertEquals("x".repeat(2_000), lireFicheSerie(flux(texte(300_000))).resume)
        assertEquals(CauseEchec.PAS_UNE_LISTE, cause { film(texte(300_000)) })
    }

    @Test
    fun `une reponse inutilisable est refusee avec sa cause`() {
        val attendues =
            mapOf(
                "" to CauseEchec.VIDE,
                "[]" to CauseEchec.PAS_UNE_LISTE,
                "<html>" to CauseEchec.PAS_UNE_LISTE,
                "{\"info\":{" to CauseEchec.PAS_UNE_LISTE,
                "{\"user_info\":{\"auth\":0}}" to CauseEchec.REFUSE,
                "{\"user_info\":{\"auth\":1,\"status\":\"Expired\"}}" to CauseEchec.EXPIRE,
            )
        attendues.forEach { (texte, raison) ->
            assertEquals(texte, raison, cause { film(texte) })
            assertEquals(texte, raison, cause { lireFicheSerie(flux(texte)) })
        }
    }
}
