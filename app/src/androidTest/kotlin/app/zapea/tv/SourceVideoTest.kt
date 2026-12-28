package app.zapea.tv

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.lecture.SourcesVideo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SourceVideoTest : EssaiListes() {
    private val octets = ByteArray(50_000) { (it % 251).toByte() }
    private val base get() = "http://localhost:${http.port}"

    /** « localhost » passe pour un serveur d'internet, « 127.0.0.1 » reste la maison. */
    private fun resoudre(hote: String): List<InetAddress> =
        listOf(InetAddress.getByName(if (hote == "localhost") "203.0.113.5" else hote))

    private fun sources(internet: Boolean) =
        if (internet) SourcesVideo("$base/a", ::resoudre) else SourcesVideo("$base/a")

    private fun lire(
        adresse: String,
        position: Long = 0,
        longueur: Long = C.LENGTH_UNSET.toLong(),
        internet: Boolean = true,
    ): Pair<ByteArray, String> {
        val source = sources(internet).createDataSource()
        val demande = DataSpec(Uri.parse(adresse), position, longueur)
        try {
            source.open(demande)
            val sortie = mutableListOf<Byte>()
            val tampon = ByteArray(7_000)
            while (true) {
                val lus = source.read(tampon, 0, tampon.size)
                if (lus < 0) break
                sortie += tampon.take(lus)
            }
            return sortie.toByteArray() to source.uri.toString()
        } finally {
            source.close()
        }
    }

    @Test
    fun uneRedirectionEstSuivieEtDonneLAdresseFinale() {
        reponses["/a"] = { ReponseEssai("302 Found", vers = "/b") }
        reponses["/b"] = { ReponseEssai(corps = octets.inputStream(), longueur = octets.size.toLong()) }
        val (lus, adresse) = lire("$base/a")
        assertArrayEquals(octets, lus)
        assertEquals("$base/b", adresse)
    }

    @Test
    fun uneChaineDInternetNAppellePasLaMaison() {
        var demandes = 0
        val maison = "http://127.0.0.1:${http.port}/maison"
        reponses["/maison"] = { texte("privé").also { demandes++ } }
        reponses["/a"] = { ReponseEssai("302 Found", vers = maison) }
        // Par une redirection, puis par un morceau de liste HLS.
        listOf("$base/a", maison).forEach { assertThrows(it, IOException::class.java) { lire(it) } }
        assertEquals(0, demandes)
        lire("$base/a", internet = false)
        assertEquals(1, demandes)
    }

    @Test
    fun laPositionEstRespecteeMemeParUnServeurQuiLIgnore() {
        reponses["/a"] = { ReponseEssai(corps = octets.inputStream(), longueur = octets.size.toLong()) }
        assertArrayEquals(octets.copyOfRange(30_000, 50_000), lire("$base/a", 30_000).first)
        assertArrayEquals(octets.copyOfRange(100, 600), lire("$base/a", 100, 500).first)
    }

    @Test
    fun uneBoucleDeRedirectionsSArrete() {
        var demandes = 0
        reponses["/a"] = { ReponseEssai("302 Found", vers = "/a").also { demandes++ } }
        assertThrows(IOException::class.java) { lire("$base/a") }
        assertEquals(6, demandes)
    }

    @Test
    fun fermerCoupeToutDeSuiteUneReponseQuiTarde() {
        reponses["/a"] = {
            try {
                Thread.sleep(6_000)
            } catch (_: InterruptedException) {
                // Le faux serveur se ferme à la fin de l'essai.
            }
            texte("trop tard")
        }
        val sources = SourcesVideo("$base/a")
        val fil = Executors.newSingleThreadExecutor()
        val ouverture = fil.submit { sources.createDataSource().open(DataSpec(Uri.parse("$base/a"))) }
        Thread.sleep(700)
        val debut = System.nanoTime()
        sources.fermer()
        val erreur = assertThrows(ExecutionException::class.java) { ouverture.get(3, TimeUnit.SECONDS) }
        assertTrue("${erreur.cause}", erreur.cause is IOException)
        assertTrue((System.nanoTime() - debut) / 1_000_000 < 2_000)
        // Et plus rien ne s'ouvre ensuite.
        assertThrows(IOException::class.java) { sources.createDataSource().open(DataSpec(Uri.parse("$base/a"))) }
        fil.shutdownNow()
    }

    /** Plus stricte que pour une chaîne (D-29) : la première adresse est contrôlée aussi. */
    @Test
    fun unFilmDUneListeDInternetNeViseJamaisLaMaison() {
        var demandes = 0
        val maison = "http://127.0.0.1:${http.port}/maison"
        reponses["/maison"] = { texte("privé").also { demandes++ } }
        reponses["/a"] = { ReponseEssai("302 Found", vers = maison) }

        fun ouvrir(
            adresse: String,
            liste: String?,
        ): Long {
            val sources = SourcesVideo(adresse, ::resoudre, fichier = true, origineListe = liste)
            val source = sources.createDataSource()
            return source.open(DataSpec(Uri.parse(adresse))).also { source.close() }
        }
        // Directement, puis par une redirection.
        listOf(maison, "$base/a").forEach {
            assertThrows(it, IOException::class.java) { ouvrir(it, "$base/liste") }
        }
        assertEquals(0, demandes)
        // Une liste de la maison le peut, et un fichier aussi : son origine est inconnue.
        ouvrir(maison, "http://127.0.0.1/liste")
        ouvrir(maison, null)
        assertEquals(2, demandes)
    }

    @Test
    fun unServeurSansSautsEstReconnuDesLaPremiereReponse() {
        val inconnue = C.LENGTH_UNSET.toLong()

        fun ouvrir(
            longueur: Long?,
            fichier: Boolean,
        ): Pair<Long, Boolean> {
            http.plages.clear()
            reponses["/a"] = { ReponseEssai(corps = octets.inputStream(), longueur = longueur) }
            val sources = SourcesVideo("$base/a", ::resoudre, fichier)
            val source = sources.createDataSource()
            return source.open(DataSpec(Uri.parse("$base/a"))).also { source.close() } to sources.sansSauts
        }
        // Un film trop gros pour être relu à chaque saut. Une taille est toujours dite, sinon il passerait pour du direct.
        assertEquals(9_000_000L to true, ouvrir(9_000_000, fichier = true))
        assertEquals(listOf("bytes=0-"), http.plages.toList())
        val (dite, sansSauts) = ouvrir(null, fichier = true)
        assertTrue("$dite", dite > 0 && sansSauts)
        // Petit, il se relit depuis le début.
        assertEquals(50_000L to false, ouvrir(50_000, fichier = true))
        // Une chaîne en direct n'annonce pas de taille : rien ne change pour elle, pas même la demande.
        assertEquals(inconnue to false, ouvrir(null, fichier = false))
        assertTrue(http.plages.isEmpty())
        // Donnée comme une chaîne, une grosse vidéo tait la sienne : le lecteur irait en chercher la durée à la fin.
        assertEquals(inconnue to true, ouvrir(9_000_000, fichier = false))
    }
}
