package app.zapea.tv.listes

import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.essai.ServeurEssai
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

class TelechargementTest {
    private val notes = mutableListOf<String>()
    private val bloque = CountDownLatch(1)
    private val serveur = ServeurEssai(lire = { null }, dynamique = ::repondre)
    private val telechargement =
        Telechargement({ quoi, e -> notes += "$quoi ${e?.javaClass?.simpleName}" }, 50_000, Delais(2_000, 2_000, 8_000))

    @After
    fun fermer() {
        bloque.countDown()
        serveur.close()
    }

    private fun texte(
        contenu: String,
        longueur: Long? = null,
    ) = ReponseEssai(corps = contenu.toByteArray().inputStream(), longueur = longueur)

    private fun gzip(contenu: ByteArray): InputStream {
        val sortie = ByteArrayOutputStream()
        GZIPOutputStream(sortie).use { it.write(contenu) }
        return sortie.toByteArray().inputStream()
    }

    private fun repondre(adresse: String): ReponseEssai? =
        when (val chemin = adresse.substringBefore('?')) {
            "/bon" -> texte("contenu ${adresse.substringAfter('?', "")}")
            "/relatif" -> ReponseEssai("302 Found", vers = "bon?" + adresse.substringAfter('?', ""))
            "/boucle" -> ReponseEssai("301 Moved", vers = "/boucle")
            "/fichier" -> ReponseEssai("302 Found", vers = "file:///etc/hosts")
            "/compresse" -> ReponseEssai(corps = gzip("contenu".toByteArray()))
            "/bombe" -> ReponseEssai(corps = gzip(ByteArray(1_000_000)))
            "/annonce" -> texte("x", longueur = 60_000)
            "/coupe" -> texte("debut", longueur = 100)
            "/bloque" -> ReponseEssai(corps = Bloquant())
            else -> chemin.removePrefix("/code/").toIntOrNull()?.let { ReponseEssai("$it Etat") }
        }

    private inner class Bloquant : InputStream() {
        override fun read(): Int {
            bloque.await(30, TimeUnit.SECONDS)
            return -1
        }
    }

    private fun lire(chemin: String) =
        runBlocking {
            telechargement.lire("http://127.0.0.1:${serveur.port}$chemin") { it.flux.readBytes().decodeToString() }
        }

    private fun cause(adresse: String): CauseEchec =
        assertThrows(EchecLecture::class.java) {
            if (adresse.startsWith("/")) lire(adresse) else runBlocking { telechargement.lire(adresse) { } }
        }.raison

    @Test
    fun `le contenu arrive, meme compresse ou deplace, parametres compris`() {
        assertEquals("contenu a=1", lire("/bon?a=1"))
        assertEquals("contenu a=1", lire("/relatif?a=1"))
        assertEquals("contenu", lire("/compresse"))
    }

    @Test
    fun `chaque refus du serveur a sa cause`() {
        val attendus =
            mapOf(
                401 to CauseEchec.REFUSE,
                403 to CauseEchec.REFUSE,
                404 to CauseEchec.INTROUVABLE,
                410 to CauseEchec.INTROUVABLE,
                429 to CauseEchec.SERVEUR,
                500 to CauseEchec.SERVEUR,
            )
        attendus.forEach { (code, raison) -> assertEquals("$code", raison, cause("/code/$code")) }
    }

    @Test
    fun `une redirection sans fin ou vers un fichier local est refusee`() {
        assertEquals(CauseEchec.SERVEUR, cause("/boucle"))
        assertEquals(CauseEchec.ADRESSE_INVALIDE, cause("/fichier"))
    }

    @Test
    fun `les tailles anormales sont arretees`() {
        assertEquals(CauseEchec.TROP_GROS, cause("/bombe"))
        assertEquals(CauseEchec.TROP_GROS, cause("/annonce"))
        assertEquals(CauseEchec.COUPEE, cause("/coupe"))
    }

    @Test
    fun `les adresses impossibles sont reconnues`() {
        listOf("", "nimporte", "ftp://x.invalid/a", "file:///etc/hosts", "http://", "http://x y/").forEach {
            assertTrue(it, cause(it) in setOf(CauseEchec.ADRESSE_INVALIDE, CauseEchec.INTROUVABLE))
        }
        assertEquals(CauseEchec.SANS_REPONSE, cause("http://127.0.0.1:1/"))
    }

    @Test
    fun `une annulation libere vite une lecture bloquee`() =
        runBlocking {
            val adresse = "http://127.0.0.1:${serveur.port}/bloque"
            val lecture = async(Dispatchers.IO) { telechargement.lire(adresse) { it.flux.readBytes() } }
            delay(500)
            withTimeout(1_500) { lecture.cancelAndJoin() }
            assertTrue(lecture.isCancelled)
        }

    @Test
    fun `le journal ne recoit que des genres d'erreur`() {
        cause("http://127.0.0.1:1/SECRET")
        cause("/coupe?SECRET")
        assertTrue(notes.isNotEmpty())
        assertFalse(notes.toString().contains("SECRET") || notes.toString().contains("127.0.0.1"))
    }
}
