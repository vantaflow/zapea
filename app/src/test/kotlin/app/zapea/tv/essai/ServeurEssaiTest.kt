package app.zapea.tv.essai

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL

class ServeurEssaiTest {
    private val contenu = ByteArray(1_000) { it.toByte() }
    private val serveur =
        ServeurEssai(
            lire = { nom -> contenu.takeIf { nom == "h264.ts" } },
            rediriger = { nom -> "http://localhost:1/essais/$nom" },
        )

    @After
    fun fermer() = serveur.close()

    private fun ouvrir(
        chemin: String,
        plage: String? = null,
    ): HttpURLConnection {
        val demande = URL("http://127.0.0.1:${serveur.port}$chemin").openConnection() as HttpURLConnection
        demande.instanceFollowRedirects = false
        if (plage != null) demande.setRequestProperty("Range", plage)
        return demande
    }

    private fun brut(demande: String): String =
        Socket("127.0.0.1", serveur.port).use {
            it.getOutputStream().write(demande.toByteArray())
            val reponse = it.getInputStream().bufferedReader()
            reponse.readLine().orEmpty()
        }

    @Test
    fun `le fichier entier puis une partie`() {
        assertArrayEquals(contenu, ouvrir("/essais/h264.ts").inputStream.readBytes())
        val partie = ouvrir("/essais/h264.ts", "bytes=990-")
        assertEquals(206, partie.responseCode)
        assertEquals("bytes 990-999/1000", partie.getHeaderField("Content-Range"))
        assertArrayEquals(contenu.copyOfRange(990, 1_000), partie.inputStream.readBytes())
        assertArrayEquals(contenu.copyOfRange(5, 8), ouvrir("/essais/h264.ts", "bytes=5-7").inputStream.readBytes())
    }

    @Test
    fun `une plage impossible est refusee`() {
        assertEquals(416, ouvrir("/essais/h264.ts", "bytes=1000-").responseCode)
    }

    @Test
    fun `un nom inconnu ou un autre dossier est refuse`() {
        listOf("/essais/autre.ts", "/", "/essais/", "/essais/../h264.ts").forEach {
            assertTrue(it, brut("GET $it HTTP/1.1\r\n\r\n").contains("404"))
        }
    }

    @Test
    fun `la redirection garde le nom`() {
        val reponse = ouvrir("/ailleurs/h264.ts")
        assertEquals(302, reponse.responseCode)
        assertEquals("http://localhost:1/essais/h264.ts", reponse.getHeaderField("Location"))
    }

    @Test
    fun `une demande mal formee ou trop longue ne bloque pas le serveur`() {
        assertTrue(brut("POST /essais/h264.ts HTTP/1.1\r\n\r\n").contains("400"))
        assertTrue(brut("GET /" + "a".repeat(20_000) + "\r\n\r\n").let { it.isEmpty() || it.contains("400") })
        assertEquals(200, ouvrir("/essais/h264.ts").responseCode)
    }

    @Test
    fun `des clients muets n'empechent pas la fermeture`() {
        val muets = List(20) { Socket("127.0.0.1", serveur.port) }
        serveur.close()
        muets.forEach {
            it.soTimeout = 3_000
            assertEquals(-1, runCatching { it.getInputStream().read() }.getOrDefault(-1))
            it.close()
        }
    }

    @Test
    fun `les parametres de l'adresse sont ignores`() {
        assertEquals(200, ouvrir("/essais/h264.ts?username=a&password=b").responseCode)
    }

    @Test
    fun `le serveur n'ecoute que sur la box`() {
        assertTrue(serveur.adresseLocale.isLoopbackAddress)
    }
}
