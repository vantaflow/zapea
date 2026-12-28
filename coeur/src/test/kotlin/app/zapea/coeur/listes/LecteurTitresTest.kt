package app.zapea.coeur.listes

import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.essai.titresFabriques
import app.zapea.coeur.secrets.Acces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LecteurTitresTest {
    private fun lecteur(
        texte: String,
        sorte: Sorte = Sorte.FILM,
    ) = LecteurTitres(texte.toByteArray().inputStream(), sorte, "5")

    private fun lire(
        texte: String,
        sorte: Sorte = Sorte.FILM,
    ) = lecteur(texte, sorte).titres().toList()

    private fun un(champs: String) = lire("[{\"stream_id\":1,\"name\":\"Un\",$champs}]").single()

    private fun films(
        nombre: Int,
        categorie: String = "5",
    ) = List(nombre) { "{\"stream_id\":$it,\"name\":\"F$it\",\"category_id\":\"$categorie\"}" }

    private fun tableau(objets: List<String>) = objets.joinToString(",", "[", "]")

    @Test
    fun `un film est lu avec tous ses champs`() {
        val film =
            un(
                "\"stream_icon\":\"http:\\/\\/x.invalid\\/1.jpg\",\"rating\":\"7.5\",\"is_adult\":\"0\"," +
                    "\"releaseDate\":\"2019-04-01\",\"category_id\":5,\"category_ids\":[5,\"12\"]," +
                    "\"container_extension\":\"MKV\",\"plot\":\"Long\"",
            )
        assertEquals(listOf("f:1", "Un", "mkv", false), listOf(film.cle, film.nom, film.conteneur, film.adulte))
        assertEquals(listOf("http://x.invalid/1.jpg", "2019", "7.5"), listOf(film.affiche, film.annee, film.note))
        assertEquals(listOf("5", "12") to Sorte.FILM, film.categories to film.sorte)
        assertNull(film.adresse ?: film.repere)
        assertEquals("TitreImporte(f:1)", film.toString())
    }

    @Test
    fun `une serie est lue avec ses propres champs`() {
        val serie =
            "[{\"series_id\":\"9\",\"name\":\"Une\",\"cover\":\"https://x.invalid/9.jpg\",\"releaseDate\":\"2021\"," +
                "\"rating\":8,\"category_id\":\"5\",\"is_adult\":1}]"
        val lue = lire(serie, Sorte.SERIE).single()
        assertEquals(listOf("s:9", "Une", ""), listOf(lue.cle, lue.nom, lue.conteneur))
        assertEquals("2021" to "8", lue.annee to lue.note)
        assertEquals("https://x.invalid/9.jpg", lue.affiche)
        assertEquals(false to Sorte.SERIE, lue.adulte to lue.sorte)
    }

    @Test
    fun `la marque adulte est reconnue sous ses trois formes`() {
        listOf("1", "\"1\"", "true").forEach { assertTrue(it, un("\"is_adult\":$it").adulte) }
        listOf("0", "\"0\"", "false", "null", "\"\"").forEach { assertEquals(it, false, un("\"is_adult\":$it").adulte) }
    }

    @Test
    fun `un champ douteux est remplace ou laisse de cote`() {
        listOf("\"../a\"", "\"mkv?x\"", "\"abcdef\"", "\"\"", "null", "{}").forEach {
            assertEquals(it, "mp4", un("\"container_extension\":$it").conteneur)
        }
        listOf("0", "\"0\"", "\"0.0\"", "\"N/A\"", "\"\"", "150").forEach { assertNull(it, un("\"rating\":$it").note) }
        listOf("\"\"", "\"0000-00-00\"", "\"bientôt\"").forEach { assertNull(it, un("\"releaseDate\":$it").annee) }
        assertNull(un("\"stream_icon\":\"fichier:///x\"").affiche)
        // Sans catégorie annoncée, le titre est de celle qui a été demandée.
        assertEquals(listOf("5"), un("\"category_id\":null").categories)
    }

    @Test
    fun `les titres d'autres categories sont sautes et comptes a part`() {
        val lecteur = lecteur(tableau(films(30, "6") + films(2)))
        assertEquals(2, lecteur.titres().count())
        assertEquals(30 to 0, lecteur.etrangers to lecteur.ignores)
        assertEquals(CauseEchec.PAS_UNE_LISTE, cause { lire(tableau(films(3, "6"))) })
    }

    @Test
    fun `quelques entrees abimees sont comptees, trop d'entrees abimees refusent la reponse`() {
        val abimees = listOf("{abime}", "{\"name\":\"sans numéro\"}", "{\"stream_id\":\"a/b\",\"name\":\"Un\"}")
        val lecteur = lecteur(tableau(films(3) + abimees))
        assertEquals(3, lecteur.titres().count())
        assertEquals(3, lecteur.ignores)
        assertEquals(CauseEchec.PAS_UNE_LISTE, cause { lire(tableau(films(2) + abimees)) })
    }

    @Test
    fun `une reponse inutilisable est refusee avec sa cause`() {
        val attendues =
            mapOf(
                "" to CauseEchec.VIDE,
                "[]" to CauseEchec.VIDE,
                "<html>" to CauseEchec.PAS_UNE_LISTE,
                "{\"user_info\":{\"auth\":0}}" to CauseEchec.REFUSE,
                "{\"user_info\":{\"auth\":1,\"status\":\"Expired\"}}" to CauseEchec.EXPIRE,
                "{\"user_info\":{\"auth\":1,\"status\":\"Active\"}}" to CauseEchec.PAS_UNE_LISTE,
                tableau(films(4)).dropLast(1) to CauseEchec.COUPEE,
            )
        attendues.forEach { (texte, raison) -> assertEquals(texte, raison, cause { lire(texte) }) }
    }

    @Test
    fun `cinq cent mille titres se lisent au fil de l'eau`() {
        val grande = titresFabriques(500_000)
        val titres = LecteurTitres(ouvrirFlux(grande, Long.MAX_VALUE), Sorte.FILM, "1").titres().iterator()
        assertEquals("Film inventé numéro 1", titres.next().nom)
        assertTrue("${grande.fournis} octets", grande.fournis < 1_000_000)
        var lus = 1
        val raison =
            cause {
                while (titres.hasNext()) {
                    titres.next()
                    lus++
                }
            }
        // Le plafond de textes arrive bien après les 50 000 titres qu'une catégorie peut garder.
        assertEquals(CauseEchec.TROP_GROS, raison)
        assertTrue("$lus lus", lus > 150_000)
        assertTrue("${grande.fournis / lus} octets par titre", grande.fournis / lus in 350..450)

        // Un fournisseur qui ignore la demande envoie tout : lu jusqu'au bout, sans rien garder.
        val tout = titresFabriques(500_000)
        val lecteur = LecteurTitres(ouvrirFlux(tout, Long.MAX_VALUE), Sorte.FILM, "2")
        assertEquals(CauseEchec.PAS_UNE_LISTE, cause { lecteur.titres().count() })
        assertEquals(500_000, lecteur.etrangers)
    }

    @Test
    fun `l'adresse ne demande qu'une categorie, et jamais un identifiant douteux`() {
        val compte = CompteXtream(Acces.Xtream("tele.invalid", "a", "b"))
        val base = compte.compte
        assertEquals("$base&action=get_vod_streams&category_id=12", compte.titres(Sorte.FILM, "12"))
        assertEquals("$base&action=get_series&category_id=12", compte.titres(Sorte.SERIE, "12"))
        assertEquals("$base&action=get_vod_categories", compte.categoriesFilms)
        assertEquals("$base&action=get_series_categories", compte.categoriesSeries)
        listOf("", "1&x=2", "../a", "é").forEach { assertNull(it, compte.titres(Sorte.FILM, it)) }
    }

    @Test
    fun `un titre range dans trop de categories est ignore, sans perdre aucune des autres`() {
        fun range(nombre: Int) = "\"category_ids\":" + (1..nombre).joinToString(",", "[", "]")
        val trop = "{\"stream_id\":1,\"name\":\"Un\",${range(101)}}"
        val lecteur = lecteur("[$trop,{\"stream_id\":2,\"name\":\"Deux\",${range(100)}}]")
        val lu = lecteur.titres().single()
        assertEquals("f:2" to 100, lu.cle to lu.categories.size)
        assertEquals(1 to 0, lecteur.ignores to lecteur.etrangers)
    }

    @Test
    fun `des titres demesures arretent la lecture avant de remplir la memoire`() {
        val affiche = "http://x.invalid/" + "x".repeat(8_000)
        val suite = "\"name\":\"Un\",\"stream_icon\":\"$affiche\"},"
        val entrees = (1..5_000).asSequence().map { "{\"stream_id\":$it,$suite" }
        val flux = FluxFabrique(sequenceOf("[") + entrees)
        var lus = 0
        val titres = LecteurTitres(flux, Sorte.FILM, "5").titres()
        assertEquals(CauseEchec.TROP_GROS, cause { titres.forEach { _ -> lus++ } })
        assertTrue("$lus lus", lus in 1_900..2_000)
    }

    @Test(timeout = 20_000)
    fun `un numero repete n'est garde qu'une fois`() {
        val un = "{\"stream_id\":7,\"name\":\"Un\"}"
        val deux = "{\"stream_id\":8,\"name\":\"Deux\"}"
        val flux = FluxFabrique(sequenceOf("[$un") + generateSequence { ",$un" }.take(49_999) + sequenceOf(",$deux]"))
        val lecteur = LecteurTitres(flux, Sorte.FILM, "5")
        assertEquals(listOf("f:7", "f:8"), lecteur.titres().map { it.cle }.toList())
        assertEquals(49_999 to 0, lecteur.doublons to lecteur.ignores)
    }
}
