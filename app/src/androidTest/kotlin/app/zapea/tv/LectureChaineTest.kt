package app.zapea.tv

import android.content.Context
import android.view.KeyEvent
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.lecture.LecteurMedia3
import app.zapea.tv.listes.Bilan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.CopyOnWriteArrayList

/** Paquet MPEG-TS vide : le lecteur l'ignore. */
private val PAQUET_VIDE = byteArrayOf(0x47, 0x1F, -1, 0x10) + ByteArray(184) { -1 }

/** Le vrai lecteur, sur un faux fournisseur : de la touche à l'image. */
@RunWith(AndroidJUnit4::class)
class LectureChaineTest : EssaiEcrans() {
    private lateinit var vrai: LecteurMedia3
    private val demandes = CopyOnWriteArrayList<String>()

    /** Ce que voit le fournisseur, dans l'ordre. */
    private val connexions = CopyOnWriteArrayList<String>()

    /** Comme une vraie chaîne : après l'image, le flux reste ouvert sans jamais finir. Fermé dès que la télé part. */
    private inner class SansFin(
        octets: ByteArray,
        private val nom: String,
    ) : InputStream() {
        private val debut = octets.inputStream()

        override fun read(): Int = throw UnsupportedOperationException("lu par blocs seulement")

        override fun read(
            tampon: ByteArray,
            depart: Int,
            longueur: Int,
        ): Int {
            val lus = debut.read(tampon, depart, longueur)
            if (lus > 0) return lus
            try {
                Thread.sleep(5)
            } catch (_: InterruptedException) {
                throw InterruptedIOException()
            }
            val nombre = minOf(longueur, PAQUET_VIDE.size)
            PAQUET_VIDE.copyInto(tampon, depart, 0, nombre)
            return nombre
        }

        override fun close() {
            connexions += "ferme $nom"
        }
    }

    override fun vraiLecteur(contexte: Context): Lecteur = LecteurMedia3(contexte, journal::noter).also { vrai = it }

    private fun video(chemin: String) {
        val octets = contexte.assets.open("essais/aac.ts").use { it.readBytes() }
        reponses[chemin] = {
            demandes += it
            ReponseEssai(corps = octets.inputStream(), longueur = octets.size.toLong())
        }
    }

    private fun commencer(acces: Acces) {
        runBlocking {
            assertTrue(importateur.ajouter("Ma liste", acces) is Bilan.Reussi)
            donnees.regler("droits_acceptes", "oui")
        }
        rouvrirEcrans()
        ouvrirChaines()
        regle.attendre("chaine-choisi").performClick()
    }

    private fun constat(): Constat {
        var lu = Constat()
        regle.runOnUiThread { lu = vrai.constat() }
        return lu
    }

    /** [depuis] : nombre de demandes déjà faites, à ignorer. */
    private fun attendreImage(
        chemin: String,
        depuis: Int = 0,
    ) = try {
        regle.waitUntil(20_000) { demandes.drop(depuis).any { chemin in it } && constat().imageAffichee }
    } catch (e: Throwable) {
        throw AssertionError("pas d'image pour $chemin : demandes $demandes, ${constat()}", e)
    }

    @Test
    fun dixZappingsAffichentLImageEnTroisSecondes() {
        val chaines = (1..3).joinToString("") { "#EXTINF:-1,C$it\nhttp://localhost:${http.port}/v$it.ts\n" }
        reponses["/liste"] = { texte("#EXTM3U\n$chaines") }
        (1..3).forEach { video("/v$it.ts") }
        commencer(Acces.M3u("http://localhost:${http.port}/liste"))
        attendreImage("/v1.ts")
        val durees =
            (1..10).map { i ->
                val attendue = "/v${i % 3 + 1}.ts"
                val avant = demandes.size
                val debut = System.nanoTime()
                appuyer(KeyEvent.KEYCODE_DPAD_UP)
                attendreImage(attendue, avant)
                (System.nanoTime() - debut) / 1_000_000
            }
        assertTrue("durées en ms : $durees", durees.count { it <= 3_000 } >= 9)
    }

    @Test
    fun laChaineRemplaceeEstCoupeeAvantLaSuivante() {
        val octets = contexte.assets.open("essais/aac.ts").use { it.readBytes() }
        val chaines = (1..3).joinToString("") { "#EXTINF:-1,C$it\nhttp://localhost:${http.port}/v$it.ts\n" }
        reponses["/liste"] = { texte("#EXTM3U\n$chaines") }
        (1..3).forEach { numero ->
            reponses["/v$numero.ts"] = {
                demandes += it
                connexions += "ouvre $numero"
                ReponseEssai(corps = SansFin(octets, "$numero"))
            }
        }
        commencer(Acces.M3u("http://localhost:${http.port}/liste"))
        attendreImage("/v1.ts")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreImage("/v2.ts")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreImage("/v3.ts")
        assertEquals(listOf("ouvre 1", "ferme 1", "ouvre 2", "ferme 2", "ouvre 3"), connexions.toList())
    }

    /** La vraie vidéo, sous la liste : ni coupée, ni rouverte, ni arrêtée. */
    @Test
    fun laListeSOuvreSansCouperLImage() {
        val octets = contexte.assets.open("essais/aac.ts").use { it.readBytes() }
        val chaines = (1..2).joinToString("") { "#EXTINF:-1,C$it\nhttp://localhost:${http.port}/v$it.ts\n" }
        reponses["/liste"] = { texte("#EXTM3U\n$chaines") }
        (1..2).forEach { numero ->
            reponses["/v$numero.ts"] = {
                demandes += it
                connexions += "ouvre $numero"
                ReponseEssai(corps = SansFin(octets, "$numero"))
            }
        }
        commencer(Acces.M3u("http://localhost:${http.port}/liste"))
        attendreImage("/v1.ts")
        val avant = constat().positionMs
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        regle.attendre("chaine-choisi")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        regle.waitUntil(20_000) { constat().positionMs > avant + 500 }
        assertTrue(constat().imageAffichee)
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("video")
        assertEquals(listOf("ouvre 1"), connexions.toList())
    }

    @Test
    fun uneChaineXtreamSeLitEtNeLaisseAucuneTrace() {
        val code = "FauxCode${System.nanoTime()}"
        reponses["/player_api.php"] = {
            when {
                "live_streams" in it -> texte("[{\"stream_id\":7,\"name\":\"Une\"}]")
                "categories" in it -> texte("[]")
                else -> texte("{\"user_info\":{\"auth\":1}}")
            }
        }
        video("/live/a%20b%26c/$code/7.ts")
        commencer(Acces.Xtream("localhost:${http.port}", "a b&c", code))
        attendreImage("/7.ts")
        verifierAucuneTrace(contexte, code)

        // Derrière une autre application, la connexion est rendue ; au retour, la chaîne revient.
        val scene = regle.activityRule.scenario
        scene.moveToState(Lifecycle.State.CREATED)
        assertEquals(0L, constat().positionMs)
        val avant = demandes.size
        scene.moveToState(Lifecycle.State.RESUMED)
        attendreImage("/7.ts", avant)
        regle.onNodeWithTag("message-lecture").assertDoesNotExist()
    }
}
