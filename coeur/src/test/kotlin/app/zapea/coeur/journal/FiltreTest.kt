package app.zapea.coeur.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

class FiltreTest {
    private val serveur = "tele.exemple.invalid"

    @Test
    fun `toute forme d'adresse ou d'identifiant retire la ligne`() {
        listOf(
            "http://$serveur:8080/live/moi/SECRET/1.ts",
            "HTTPS://$serveur/a?username=moi&password=SECRET mot SECRET",
            "rtsp://moi:SECRET@$serveur/1",
            "http%3A%2F%2F$serveur%2FSECRET",
            "moi:SECRET@$serveur",
            "get.php?password=SECRET",
            "$serveur a refusé SECRET",
            "192.0.2.7:8080 SECRET",
            "[2001:db8::1:2]:80 SECRET",
            "GET /live/moi/SECRET/12.m3u8",
            "serveur:8080 SECRET",
            "{\"password\":\"SECRET\"}",
            "password: SECRET",
            "pwd=SECRET",
            "password%3DSECRET",
            "code SECRET par http://x.invalid",
        ).forEach {
            assertEquals(it, "[retiré]", sansAdresses("Échec de $it"))
        }
    }

    @Test
    fun `un texte sans adresse n'est pas touche, ligne par ligne`() {
        val texte = "Lecture arrêtée à 20:35\nformat h264, 1920x1080\nImport : 12 chaînes, 3 ignorées, 4 s"
        assertEquals(texte, sansAdresses(texte))
        assertEquals("a\n[retiré]\nb", sansAdresses("a\nhttp://x/SECRET\nb"))
    }

    @Test
    fun `une erreur est decrite sans aucun message`() {
        val erreur = IOException("http://$serveur/SECRET", UnknownHostException(serveur))
        val texte = decrire(erreur)
        assertTrue(texte, texte.startsWith("IOException (FiltreTest:") && texte.contains("UnknownHostException"))
        assertFalse(texte, texte.contains("SECRET") || texte.contains("exemple"))
    }

    @Test
    fun `des causes en boucle ne bloquent pas`() {
        val une = IOException("a")
        val deux = IOException("b", une)
        une.initCause(deux)
        assertEquals(8, decrire(une).split(" < ").size)
    }
}
