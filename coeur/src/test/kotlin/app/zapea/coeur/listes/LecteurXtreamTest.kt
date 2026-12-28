package app.zapea.coeur.listes

import app.zapea.coeur.essai.xtreamFabrique
import app.zapea.coeur.secrets.Acces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LecteurXtreamTest {
    private fun flux(texte: String) = texte.toByteArray().inputStream()

    private fun lecteur(texte: String) = LecteurXtream(flux(texte), mapOf("4" to "Info"), "guide", "Europe/Paris")

    private fun lire(texte: String) = lecteur(texte).chaines().toList()

    @Test
    fun `le json courant et ses pieges sont lus`() {
        val texte = "{\"a\":[1,-2.5,true,null],\"b\":\"\\u00e9\\/\\n\\\"\",\"c\":{}}"
        val attendu = mapOf("a" to listOf(1L, -2.5, true, null), "b" to "é/\n\"", "c" to emptyMap<String, Any>())
        assertEquals(attendu, analyserJson(texte))
        listOf("", "{", "{\"a\"}", "[1,]", "\"\\x\"", "tru", "1 2", "\"\\u12\"", "[".repeat(100)).forEach {
            assertThrows(it, JsonInvalide::class.java) { analyserJson(it) }
        }
    }

    @Test
    fun `un tableau ou un objet indexe rend les memes objets, abimes compris`() {
        val attendu = listOf(mapOf("a" to "}{\\\""), null, mapOf("a" to 2L))
        val objets = "{\"a\":\"}{\\\\\\\"\"}|{abime}|{\"a\":2}".split('|')
        assertEquals(attendu, objetsJson(flux(objets.joinToString(",", " [", "]"))).toList())
        val indexe = objets.withIndex().joinToString(",", "{", "}") { "\"${it.index}\":${it.value}" }
        assertEquals(attendu, objetsJson(flux(indexe)).toList())
        assertEquals(CauseEchec.COUPEE, cause { objetsJson(flux("[{\"a\":1},{\"a\"")).toList() })
        assertEquals(CauseEchec.PAS_UNE_LISTE, cause { objetsJson(flux("<html>")).toList() })
    }

    @Test
    fun `un objet demesure est saute sans remplir la memoire`() {
        val grand = "{\"a\":\"${"x".repeat(300_000)}\"}"
        assertEquals(listOf(null, mapOf("a" to 1L)), objetsJson(flux("[$grand,{\"a\":1}]")).toList())
    }

    @Test
    fun `les chaines sont lues avec nombres en texte et champs absents`() {
        val une =
            "{\"num\":\"3\",\"name\":\" Cha\\u00eene \",\"stream_id\":\"12\"," +
                "\"stream_icon\":\"http:\\/\\/x.invalid\\/1.png\",\"category_id\":4," +
                "\"epg_channel_id\":\"un.fr\",\"tv_archive\":\"1\",\"tv_archive_duration\":7}"
        val deux = "{\"name\":\"Deux\",\"stream_id\":13,\"stream_icon\":\"\",\"category_ids\":[4,5],\"tv_archive\":0}"
        val (a, b) = lire("[$une,$deux]")
        assertEquals(listOf("Chaîne", "Info", "x:12", 3, "un.fr"), listOf(a.nom, a.groupe, a.cle, a.numero, a.tvg))
        assertEquals("xtream" to 7, a.relecture!!.mode to a.relecture!!.jours)
        assertEquals(listOf("Deux", "Info", "x:13", null, null), listOf(b.nom, b.groupe, b.cle, b.logo, b.relecture))
        assertNull(a.adresse ?: a.repere)
    }

    @Test
    fun `quelques entrees abimees sont comptees, trop d'entrees abimees refusent la reponse`() {
        val bonnes = List(97) { "{\"stream_id\":$it,\"name\":\"C$it\"}" }
        val abimees = listOf("{abime}", "{\"name\":\"sans numéro\"}", "{\"stream_id\":5,\"name\":\"\"}")
        val lecteur = lecteur((bonnes + abimees).joinToString(",", "[", "]"))
        assertEquals(97, lecteur.chaines().count())
        assertEquals(3, lecteur.infos().ignorees)
        assertEquals(CauseEchec.PAS_UNE_LISTE, cause { lire("{\"user_info\":{\"auth\":1}}") })
        assertEquals(CauseEchec.VIDE, cause { lire("[]") })
    }

    @Test
    fun `un compte refuse ou expire est reconnu sous toutes ses formes`() {
        listOf("\"auth\":0", "\"auth\":\"0\"", "\"auth\":false").forEach {
            assertEquals(it, CauseEchec.REFUSE, cause { lireCompte(flux("{\"user_info\":{$it}}")) })
        }
        listOf("\"auth\":1,\"status\":\"Expired\"", "\"auth\":0,\"status\":\"Banned\"").forEach {
            assertEquals(it, CauseEchec.EXPIRE, cause { lireCompte(flux("{\"user_info\":{$it}}")) })
        }
        val bon = "{\"user_info\":{\"auth\":1,\"status\":\"Active\"},\"server_info\":{\"timezone\":\"Europe\\/Paris\"}}"
        assertEquals("Europe/Paris", lireCompte(flux(bon)).fuseau)
        listOf("[]", "{}", "<html>", "{\"user_info\"").forEach {
            assertEquals(it, CauseEchec.PAS_UNE_LISTE, cause { lireCompte(flux(it)) })
        }
        assertEquals(CauseEchec.VIDE, cause { lireCompte(flux("")) })
    }

    @Test
    fun `le serveur est accepte comme les fournisseurs l'ecrivent`() {
        val attendu = "http://tele.invalid:8080/sous/player_api.php?user" + "name=a%26b&pass" + "word=c+d%2F"
        val base = "http://tele.invalid:8080/sous"
        listOf("tele.invalid:8080/sous", "$base/", " $base/get.php?x=y ")
            .forEach { assertEquals(attendu, CompteXtream(Acces.Xtream(it, "a&b", "c d/")).compte) }
        assertTrue(CompteXtream(Acces.Xtream("https://x", "a", "b")).guide.startsWith("https://x/xmltv.php?"))
    }

    @Test
    fun `l'etat du compte est lu, ou inconnu`() {
        fun etat(champs: String) = lireEtatCompte(flux("{\"user_info\":{$champs}}"))
        assertEquals(EtatCompte.COMPLET, etat("\"auth\":1,\"active_cons\":\"1\",\"max_connections\":\"1\""))
        assertEquals(EtatCompte.ACTIF, etat("\"auth\":1,\"active_cons\":0,\"max_connections\":1"))
        assertEquals(EtatCompte.ACTIF, etat("\"auth\":1,\"active_cons\":3,\"max_connections\":0"))
        assertEquals(EtatCompte.ACTIF, etat("\"auth\":1,\"max_connections\":null"))
        assertEquals(EtatCompte.INACTIF, etat("\"auth\":0"))
        assertEquals(EtatCompte.INACTIF, etat("\"status\":\"Expired\",\"active_cons\":1,\"max_connections\":1"))
        listOf("<html>", "[]", "{}", "{\"user_info\":[]}").forEach { assertNull(it, lireEtatCompte(flux(it))) }
    }

    @Test
    fun `le nombre de videos permises est lu, ou inconnu`() {
        fun lues(champs: String): List<Int?> {
            val texte = "{\"user_info\":{\"auth\":1$champs}}"
            return listOf(lireCompte(flux(texte)).connexions, lireInfosCompte(flux(texte))!!.connexions)
        }
        listOf("2", "\"2\"", "\" 2 \"", "2.0").forEach {
            assertEquals(it, listOf(2, 2), lues(",\"max_connections\":$it"))
        }
        listOf("null", "\"\"", "\"illimité\"", "true", "[]", "99999999999", "2.5", "0", "\"0\"", "-1").forEach {
            assertEquals(it, listOf(null, null), lues(",\"max_connections\":$it"))
        }
        assertEquals("absent", listOf(null, null), lues(""))
        listOf("<html>", "[]", "{}", "{\"user_info\":[]}").forEach { assertNull(it, lireInfosCompte(flux(it))) }
    }

    @Test
    fun `l'adresse de lecture encode les identifiants comme un chemin`() {
        val compte = CompteXtream(Acces.Xtream("tele.invalid:80/sous/", "a b&é", "c/d+"))
        assertEquals("http://tele.invalid:80/sous/live/a%20b%26%C3%A9/c%2Fd%2B/12.ts", compte.direct("x:12"))
        listOf("12", "m:|Une", "x:", "x:../a", "x:1 2").forEach { assertNull(it, compte.direct(it)) }
    }

    @Test
    fun `les groupes gardent leur nom`() {
        val info = "{\"category_id\":\"1\",\"category_name\":\"Info\"}"
        val texte = "[$info,{\"category_id\":2,\"category_name\":\"Sport\"},{}]"
        assertEquals(mapOf("1" to "Info", "2" to "Sport"), lireGroupes(flux(texte)))
        assertEquals(CauseEchec.COUPEE, cause { lireGroupes(flux(texte.dropLast(3))) })
        assertEquals(emptyMap<String, String>(), lireGroupes(flux("[]")))
        assertEquals(CauseEchec.PAS_UNE_LISTE, cause { lireGroupes(flux("{\"user_info\":{\"auth\":0}}")) })
        val trop = (0..10_000).joinToString(",", "[", "]") { "{\"category_id\":$it}" }
        assertEquals(CauseEchec.TROP_GROS, cause { lireGroupes(flux(trop)) })
    }

    @Test
    fun `un identifiant ou un fuseau suspect n'est jamais garde`() {
        listOf("http://x.invalid/a", "a b", "x".repeat(65)).forEach {
            assertEquals(CauseEchec.PAS_UNE_LISTE, cause { lire("[{\"stream_id\":\"$it\",\"name\":\"Une\"}]") })
        }
        val compte = "{\"user_info\":{\"auth\":1},\"server_info\":{\"timezone\":\"http://x.invalid/a\"}}"
        assertNull(lireCompte(flux(compte)).fuseau)
        assertThrows(JsonInvalide::class.java) { analyserJson("9".repeat(41)) }
    }

    @Test
    fun `une grande reponse est lue au fil de l'eau`() {
        val grande = xtreamFabrique(500_000)
        val chaines = LecteurXtream(ouvrirFlux(grande), emptyMap(), "guide", null).chaines().iterator()
        assertEquals("Chaîne 1", chaines.next().nom)
        assertTrue(grande.fournis < 1_000_000)
        val infos = LecteurXtream(flux("[]"), emptyMap(), "guide-secret", null).infos()
        assertFalse(infos.toString().contains("guide-secret"))
    }

    @Test
    fun `seul le mot de passe peut changer sans changer de compte`() {
        val compte = CompteXtream(Acces.Xtream("tele.invalid:80", "moi", "a"))
        assertTrue(compte.memeCompte(CompteXtream(Acces.Xtream("http://TELE.invalid:80/", "moi", "b"))))
        assertFalse(compte.memeCompte(CompteXtream(Acces.Xtream("tele.invalid:80", "autre", "a"))))
        assertFalse(compte.memeCompte(CompteXtream(Acces.Xtream("autre.invalid:80", "moi", "a"))))
    }

    @Test
    fun `fiches et videos n'acceptent que leur genre de cle et un conteneur connu`() {
        val compte = CompteXtream(Acces.Xtream("tele.invalid:80", "a b", "c/d"))
        val base = compte.compte
        assertEquals("$base&action=get_vod_info&vod_id=12", compte.fiche("f:12"))
        assertEquals("$base&action=get_series_info&series_id=9", compte.fiche("s:9"))
        assertEquals("http://tele.invalid:80/movie/a%20b/c%2Fd/12.mkv", compte.video("f:12", "mkv"))
        assertEquals("http://tele.invalid:80/series/a%20b/c%2Fd/7.avi", compte.video("e:7", "AVI"))
        assertEquals("http://tele.invalid:80/movie/a%20b/c%2Fd/12.mp4", compte.video("f:12", "../a"))
        listOf("12", "x:12", "e:7", "f:../a", "f:", "m:|Film").forEach { assertNull(it, compte.fiche(it)) }
        listOf("12", "x:12", "s:9", "e:1&a=2", "f:", "sm:une").forEach { assertNull(it, compte.video(it, "mkv")) }
    }
}
