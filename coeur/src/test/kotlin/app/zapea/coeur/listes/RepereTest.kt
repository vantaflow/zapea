package app.zapea.coeur.listes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class RepereTest {
    private val s = "http://tele.invalid:8080"
    private val compte = "moi" to "c@de"

    @Test
    fun `les formes d'une meme chaine donnent le meme repere`() {
        val attendu = "tele.invalid:8080/1?"
        assertEquals(attendu, repere("$s/live/moi/c%40de/1.ts", compte))
        assertEquals(attendu, repere("$s/live/moi/c%40de/1.ts"))
        assertEquals(attendu, repere("$s/live/autre/nouveau/1.m3u8"))
        assertEquals(attendu, repere("$s/moi/c%40de/1", compte))
        assertEquals(attendu, repere("$s/moi/c@de/1.ts|User-Agent=x", compte))
        assertEquals("tele.invalid/moi/abc/1?", repere("https://TELE.invalid:443/moi/abc/1"))
    }

    @Test
    fun `les parametres secrets partent, les autres restent, tries`() {
        val adresse = "$s/lire.php?stream=12&mac=00:11&ext=ts&play_token=abc&pass" + "word=x&user" + "name=y"
        assertEquals("tele.invalid:8080/lire.php?ext=ts&stream=12", repere(adresse))
    }

    @Test
    fun `deux chaines differentes ne sont jamais confondues`() {
        assertNotEquals(repere("$s/hls/tf1/1.m3u8"), repere("$s/hls/m6/1.m3u8"))
        assertNotEquals(repere("$s/movie/moi/c@de/5.mp4", compte), repere("$s/live/moi/c@de/5.ts", compte))
        assertNotEquals(repere("$s/a?stream=1"), repere("$s/a?stream=2"))
    }

    @Test
    fun `sans rien de propre a la chaine, il n'y a pas de repere`() {
        listOf("", "nimporte", s, "$s/", "$s?token=abc").forEach { assertNull(it, repere(it)) }
    }

    @Test
    fun `aucun identifiant ne reste`() {
        val adresses = listOf("http://moi:c@de@tele.invalid/x/1", "$s/live/moi/c@de/1.ts", "$s/moi/c@de/1?token=moi")
        adresses.forEach { assertFalse(it, repere(it, compte)!!.contains(Regex("moi|c@de"))) }
    }

    @Test
    fun `le compte est lu dans l'adresse de la liste`() {
        val liste = "$s/get.php?type=m3u&user" + "name=moi&pass" + "word=c%40de&output=ts"
        assertEquals(compte, compteDe(liste))
        assertNull(compteDe("$s/liste.m3u"))
    }

    @Test
    fun `un nom est nettoye sans abimer les noms de sites`() {
        assertEquals("France.tv Sport", nettoyerNom("  France.tv \t Sport\u0000 "))
        assertEquals("Chaîne", nettoyerNom("Chaîne http://x.invalid/SECRET"))
        assertEquals("Chaîne", nettoyerNom("Chaîne get?user" + "name=SECRET"))
        assertEquals(200, nettoyerNom("x".repeat(1_000)).length)
    }

    @Test(timeout = 5_000)
    fun `un nom demesure est nettoye sans delai`() {
        val long = "x".repeat(250_000)
        assertEquals(200, nettoyerNom(long).length)
        assertEquals("a", nettoyerNom("a $long://"))
        assertEquals("a", nettoyerNom("a ${"username".repeat(30_000)}=b"))
    }

    @Test
    fun `une redirection d'internet vers la maison est refusee`() {
        fun ip(texte: String) = listOf(InetAddress.getByName(texte))
        val publique = ip("203.0.113.5")
        val anciennes = listOf("127.0.0.1", "192.168.1.1", "10.0.0.1", "169.254.1.1", "100.64.0.1", "0.0.0.0")
        (anciennes + listOf("::1", "fd00::1", "fe80::1")).forEach {
            assertFalse(it, redirectionPermise(publique, ip(it)))
            assertTrue(it, redirectionPermise(ip("192.168.1.2"), ip(it)))
        }
        // Un nom qui répond à la fois sur internet et à la maison compte comme internet.
        assertFalse(redirectionPermise(publique + ip("192.168.1.1"), ip("192.168.1.1")))
        assertTrue(redirectionPermise(publique, ip("198.51.100.7")))
        assertTrue(redirectionPermise(publique, ip("2001:db8::1")))
    }

    @Test
    fun `la cle ne depend pas de l'ecriture des accents`() {
        assertEquals(cleM3u("a", "T\u00e9l\u00e9"), cleM3u("a", "Te\u0301le\u0301"))
        assertNotEquals(cleM3u("a|b", "c"), cleM3u("a", "b|c"))
    }

    @Test
    fun `un film garde son repere quand le code change, meme si la liste ne dit pas le compte`() {
        listOf("movie" to "5.mkv", "series" to "5.avi").forEach { (dossier, fichier) ->
            val attendu = "tele.invalid:8080/$dossier/5?"
            assertEquals(attendu, repere("$s/$dossier/moi/c%40de/$fichier", film = true))
            assertEquals(attendu, repere("$s/$dossier/moi/nouveau/$fichier", film = true))
            assertEquals(attendu, repere("$s/$dossier/moi/c%40de/$fichier", compte, film = true))
        }
        assertNotEquals(repere("$s/movie/a/b/5.mkv", film = true), repere("$s/series/a/b/5.mkv", film = true))
    }

    /** Ces empreintes sont déjà gardées sur les télés : favoris et verrous en dépendent. */
    @Test
    fun `le repere d'une chaine ne change pas, meme rangee dans un dossier de films`() {
        assertEquals("tele.invalid:8080/movie/moi/abc/5.ts?", repere("$s/movie/moi/abc/5.ts"))
        assertEquals("tele.invalid:8080/series/moi/abc/5?", repere("$s/series/moi/abc/5|User-Agent=x"))
    }
}
