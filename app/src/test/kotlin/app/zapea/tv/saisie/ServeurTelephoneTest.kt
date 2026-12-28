package app.zapea.tv.saisie

import app.zapea.coeur.saisie.Fermeture
import app.zapea.coeur.saisie.VALIDITE_MS
import app.zapea.coeur.secrets.Acces
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val CODE = "482193"
private const val VALEUR = "valeur-unique-jamais-vue"

class ServeurTelephoneTest {
    private var maintenant = 0L
    private val page = PageTelephone { File("src/main/assets/telephone/$it").inputStream() }
    private val limites = LimitesServeur(demandeMs = 1_500, silenceMs = 1_000, fichierMs = 20_000)
    private val serveur =
        ServeurTelephone(InetAddress.getByName("127.0.0.1"), CODE, { maintenant }, page, limites)
    private val hote = serveur.url.removePrefix("http://").removeSuffix("/")
    private val port = hote.substringAfter(':').toInt()

    @After
    fun fermer() = serveur.close()

    /** Envoie des octets tels quels et rend toute la réponse. */
    private fun brut(
        demande: String,
        corps: ByteArray = ByteArray(0),
    ): String =
        Socket("127.0.0.1", port).use {
            it.soTimeout = 15_000
            try {
                it.getOutputStream().write(demande.toByteArray(Charsets.ISO_8859_1) + corps)
            } catch (_: IOException) {
                // Refusé avant la fin de l'envoi : la réponse est peut-être déjà là.
            }
            try {
                it.getInputStream().readBytes().decodeToString()
            } catch (_: IOException) {
                ""
            }
        }

    private fun etat(reponse: String) = reponse.substringAfter(' ', "").take(3)

    private fun poster(
        chemin: String,
        corps: String = "",
        code: String? = CODE,
        type: String = "application/x-www-form-urlencoded",
        autres: String = "",
        longueur: String = corps.length.toString(),
    ): String {
        val avecCode = code?.let { "X-Code: $it\r\n" }.orEmpty()
        val enTetes = "Host: $hote\r\nContent-Type: $type\r\nContent-Length: $longueur\r\n$avecCode$autres"
        return brut("POST $chemin HTTP/1.1\r\n$enTetes\r\n", corps.toByteArray())
    }

    private fun lirePage(langue: String = "fr-FR,en") =
        brut("GET / HTTP/1.1\r\nHost: $hote\r\nAccept-Language: $langue\r\n\r\n")

    /** Le système libère le port un instant après la fermeture. */
    private fun ferme(): Boolean {
        repeat(20) {
            if (runCatching { Socket("127.0.0.1", port).close() }.isFailure) return true
            Thread.sleep(50)
        }
        return false
    }

    @Test
    fun `la page arrive dans la langue du telephone, avec ses protections`() {
        val francais = lirePage()
        assertEquals("200", etat(francais))
        assertTrue(francais.contains("<html lang=\"fr\">") && lirePage("de").contains("<html lang=\"en\">"))
        listOf("no-store", "nosniff", "X-Frame-Options: DENY", "default-src 'none'").forEach {
            assertTrue(it, francais.contains(it))
        }
        assertFalse(francais.contains(CODE))
        assertEquals("200", etat(brut("GET /page.js HTTP/1.1\r\nHost: $hote\r\n\r\n")))
    }

    @Test
    fun `une adresse envoyee est recue, puis tout se ferme`() {
        assertEquals("200", etat(poster("/code")))
        assertEquals("200", etat(poster("/liste", "type=M3U&adresse=x.invalid%2F$VALEUR")))
        val recu = attendreRecu()
        assertEquals("http://x.invalid/$VALEUR", (recu.acces as Acces.M3u).adresse)
        assertFalse(recu.toString().contains(VALEUR))
        assertTrue(ferme())
    }

    /** Selon l'instant de la coupure, l'envoi n'est pas arrivé et le code sert encore, ou la liste est livrée. */
    @Test
    fun `un telephone parti avant la reponse ne laisse pas un code mort`() {
        val adresse = InetAddress.getByName("127.0.0.1")
        val corps = "type=M3U&adresse=x.invalid"
        repeat(40) { essai ->
            ServeurTelephone(adresse, CODE, { 0L }, page, limites).use { autre ->
                val lieu = autre.url.removePrefix("http://").removeSuffix("/")
                val enTetes = "HTTP/1.1\r\nHost: $lieu\r\nX-Code: $CODE\r\nContent-Length:"
                val type = "Content-Type: application/x-www-form-urlencoded\r\n"
                Socket(adresse, lieu.substringAfter(':').toInt()).use {
                    it.setSoLinger(true, 0)
                    it.getOutputStream().write("POST /liste $enTetes ${corps.length}\r\n$type\r\n$corps".toByteArray())
                    TimeUnit.MICROSECONDS.sleep(essai * 25L)
                }
                Thread.sleep(100)
                val reponse =
                    runCatching {
                        Socket(adresse, lieu.substringAfter(':').toInt()).use {
                            it.getOutputStream().write("POST /code $enTetes 0\r\n\r\n".toByteArray())
                            etat(it.getInputStream().readBytes().decodeToString())
                        }
                    }.getOrNull()
                assertTrue("essai $essai : $reponse", autre.etat.value is EtatServeur.Recu || reponse == "200")
            }
        }
    }

    @Test
    fun `un gros fichier passe au fil de l'eau et attend son traitement`() {
        val taille = 60_000_000
        val fil = Executors.newSingleThreadExecutor()
        val reponse =
            fil.submit<String> {
                Socket("127.0.0.1", port).use { client ->
                    val type = "Content-Type: application/octet-stream\r\nContent-Length: $taille\r\n"
                    val debut = "POST /fichier HTTP/1.1\r\nHost: $hote\r\nX-Code: $CODE\r\n$type\r\n"
                    client.getOutputStream().write(debut.toByteArray())
                    val morceau = ByteArray(1_000_000)
                    repeat(taille / morceau.size) { client.getOutputStream().write(morceau) }
                    client.getInputStream().readBytes().decodeToString()
                }
            }
        val envoi = attendreRecu()
        assertEquals(Acces.Fichier, envoi.acces)
        var total = 0L
        val tampon = ByteArray(64 * 1024)
        while (true) {
            val lus = envoi.flux!!.read(tampon)
            if (lus < 0) break
            total += lus
        }
        assertEquals(taille.toLong(), total)
        assertFalse(reponse.isDone)
        envoi.terminer(true)
        assertEquals("200", etat(reponse.get(10, TimeUnit.SECONDS)))
        fil.shutdownNow()
    }

    @Test
    fun `un fichier refuse ou coupe le dit`() {
        val fil = Executors.newSingleThreadExecutor()
        val reponse = fil.submit<String> { poster("/fichier", "abc", type = "application/octet-stream") }
        attendreRecu().terminer(false)
        assertEquals("422", etat(reponse.get(10, TimeUnit.SECONDS)))
        fil.shutdownNow()
    }

    @Test
    fun `cinq codes faux ferment pour tout le monde`() {
        repeat(5) { assertEquals("403", etat(poster(if (it % 2 == 0) "/code" else "/liste", code = "00000$it"))) }
        assertTrue(ferme())
        assertEquals(EtatServeur.Ferme(Fermeture.CODES_FAUX), serveur.etat.value)
    }

    @Test
    fun `apres dix minutes le bon code est refuse`() {
        maintenant = VALIDITE_MS
        assertEquals("410", etat(poster("/code")))
    }

    @Test
    fun `quitter l'ecran ferme le port`() {
        serveur.close()
        assertTrue(ferme())
    }

    @Test
    fun `toute requete anormale est refusee et le serveur continue`() {
        val bon = "Host: $hote\r\n"
        val cas =
            mapOf(
                "\r\n\r\n" to "400",
                "\u0001\u0002\u0003\r\n\r\n" to "400",
                "GET / HTTP/2.0\r\n$bon\r\n" to "400",
                "GET http://$hote/ HTTP/1.1\r\n$bon\r\n" to "400",
                "GET /../page.js HTTP/1.1\r\n$bon\r\n" to "400",
                "GET / HTTP/1.1\r\n\r\n" to "403",
                "GET / HTTP/1.1\r\nHost: ailleurs.invalid\r\n\r\n" to "403",
                "GET / HTTP/1.1\r\n${bon}Host: $hote\r\n\r\n" to "400",
                "GET /autre HTTP/1.1\r\n$bon\r\n" to "404",
                "PUT / HTTP/1.1\r\n$bon\r\n" to "405",
                "HEAD / HTTP/1.1\r\n$bon\r\n" to "405",
                "OPTIONS /liste HTTP/1.1\r\n$bon\r\n" to "405",
                "GET /liste HTTP/1.1\r\n$bon\r\n" to "405",
                "POST /liste HTTP/1.1\r\n${bon}Transfer-Encoding: chunked\r\n\r\n" to "400",
                "GET /" + "a".repeat(9_000) to "431",
                "GET / HTTP/1.1\r\n" + "A: b\r\n".repeat(70) to "431",
            )
        cas.forEach { (demande, attendu) ->
            assertEquals(demande.take(60), attendu, etat(brut(demande)))
            assertEquals("200", etat(lirePage()))
        }
    }

    @Test
    fun `tout envoi anormal est refuse sans user le code`() {
        val bon = "type=M3U&adresse=x"
        val octets = "application/octet-stream"
        val cas =
            listOf(
                "403" to { poster("/liste", bon, code = null) },
                "403" to { poster("/liste", bon, autres = "Origin: http://ailleurs.invalid\r\n") },
                "403" to { poster("/liste", bon, autres = "Origin: null\r\n") },
                "403" to { poster("/liste", bon, autres = "Origin: http://127.0.0.1:1\r\n") },
                "415" to { poster("/liste", bon, type = "text/plain") },
                "415" to { poster("/fichier", bon, type = "multipart/form-data; boundary=a") },
                "400" to { poster("/liste", bon, longueur = "-1") },
                "400" to { poster("/liste", bon, longueur = "abc") },
                "400" to { poster("/liste", bon, autres = "Content-Length: 1\r\n") },
                "413" to { poster("/liste", bon, longueur = "20000") },
                "413" to { poster("/fichier", bon, type = octets, longueur = "999999999999") },
                "422" to { poster("/fichier", "", type = octets) },
                "422" to { poster("/liste", "type=M3U&adresse=%zz") },
                "422" to { poster("/liste", "type=M3U&adresse=a%00b") },
                "422" to { poster("/liste", "$bon&adresse=y") },
                "422" to { poster("/liste", "$bon&inconnu=y") },
            )
        cas.forEachIndexed { i, (attendu, envoyer) ->
            assertEquals("cas $i", attendu, etat(envoyer()))
            assertEquals("cas $i", "200", etat(poster("/code")))
        }
        assertEquals(EtatServeur.Attente, serveur.etat.value)
    }

    @Test
    fun `aucune reponse ne reprend ce qui a ete envoye`() {
        val reponses =
            listOf(
                brut("GET /$VALEUR HTTP/1.1\r\nHost: $hote\r\n\r\n"),
                brut("GET / HTTP/1.1\r\nHost: $hote\r\nAccept-Language: $VALEUR\r\n\r\n"),
                poster("/liste", "type=$VALEUR&adresse=$VALEUR", autres = "X-Autre: $VALEUR\r\n"),
                poster("/liste", "type=M3U&adresse=$VALEUR"),
            )
        assertTrue(reponses.all { it.isNotEmpty() })
        assertFalse(reponses.any { it.contains(VALEUR) })
    }

    @Test
    fun `un client goutte a goutte ou muet est coupe`() {
        Socket("127.0.0.1", port).use { client ->
            client.soTimeout = 10_000
            val debut = System.nanoTime()
            try {
                while (System.nanoTime() - debut < 8_000_000_000) {
                    client.getOutputStream().write('A'.code)
                    Thread.sleep(200)
                }
            } catch (_: IOException) {
                // Coupé, comme voulu.
            }
            assertTrue((System.nanoTime() - debut) / 1_000_000 < 6_000)
        }
        val muets = List(20) { runCatching { Socket("127.0.0.1", port) }.getOrNull() }
        serveur.close()
        assertTrue(ferme())
        muets.forEach { it?.close() }
    }

    private fun avec(
        usage: Usage,
        action: (ServeurTelephone, (String, ByteArray) -> String) -> Unit,
    ) = ServeurTelephone(InetAddress.getByName("127.0.0.1"), CODE, { maintenant }, page, limites, usage).use { autre ->
        val lieu = autre.url.removePrefix("http://").removeSuffix("/")

        fun envoyer(
            chemin: String,
            corps: ByteArray,
        ): String =
            Socket("127.0.0.1", lieu.substringAfter(':').toInt()).use {
                it.soTimeout = 15_000
                val type = "Content-Type: application/octet-stream\r\nContent-Length: ${corps.size}\r\n"
                val debut = "POST $chemin HTTP/1.1\r\nHost: $lieu\r\nX-Code: $CODE\r\n$type\r\n"
                it.getOutputStream().write(debut.toByteArray() + corps)
                it.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
            }
        action(autre, ::envoyer)
    }

    private fun attendreRemise(autre: ServeurTelephone): Remise {
        repeat(100) {
            (autre.etat.value as? EtatServeur.Remet)?.let { return it.remise }
            Thread.sleep(50)
        }
        throw AssertionError("rien demandé : ${autre.etat.value}")
    }

    /** Assemble une réponse par morceaux ; nul si le dernier manque. */
    private fun assembler(reponse: String): String? {
        var reste = reponse.substringAfter("\r\n\r\n")
        val tout = StringBuilder()
        while (reste.isNotEmpty()) {
            val taille = reste.substringBefore("\r\n").toInt(16)
            reste = reste.substringAfter("\r\n")
            if (taille == 0) return tout.toString()
            tout.append(reste.take(taille))
            reste = reste.drop(taille + 2)
        }
        return null
    }

    @Test
    fun `chaque usage n'ouvre que ses voies`() {
        val voies = Usage.entries.flatMap { it.voies }.toSet()
        Usage.entries.forEach { usage ->
            avec(usage) { autre, envoyer ->
                (voies - usage.voies).forEach { assertEquals("$usage $it", "404", etat(envoyer(it, ByteArray(0)))) }
                assertEquals("200", etat(envoyer("/code", ByteArray(0))))
                assertEquals(EtatServeur.Attente, autre.etat.value)
            }
        }
        assertTrue(lirePage().contains("data-usage=\"LISTE\""))
    }

    @Test
    fun `la sauvegarde part par morceaux, une seule fois`() =
        avec(Usage.SAUVEGARDER) { autre, envoyer ->
            val fil = Executors.newSingleThreadExecutor()
            val reponse = fil.submit<String> { envoyer("/sauvegarde", ByteArray(0)) }
            val remise = attendreRemise(autre)
            val contenu = "0123456789".repeat(10_000)
            remise.sortie.write(contenu.toByteArray())
            assertFalse(reponse.isDone)
            remise.terminer(true)
            val recu = reponse.get(10, TimeUnit.SECONDS)
            assertEquals("200", etat(recu))
            assertEquals(contenu, assembler(recu))
            assertTrue(runCatching { etat(envoyer("/sauvegarde", ByteArray(0))) }.getOrDefault("") != "200")
            fil.shutdownNow()
        }

    @Test
    fun `une sauvegarde ratee ne passe jamais pour bonne`() {
        listOf(0, 100_000).forEach { ecrits ->
            avec(Usage.SAUVEGARDER) { autre, envoyer ->
                val fil = Executors.newSingleThreadExecutor()
                val reponse = fil.submit<String> { envoyer("/sauvegarde", ByteArray(0)) }
                val remise = attendreRemise(autre)
                remise.sortie.write(ByteArray(ecrits))
                remise.terminer(false)
                val recu = reponse.get(10, TimeUnit.SECONDS)
                if (ecrits == 0) assertEquals("422", etat(recu)) else assertEquals(null, assembler(recu))
                fil.shutdownNow()
            }
        }
    }

    @Test
    fun `un fichier a restaurer est recu`() =
        avec(Usage.RESTAURER) { autre, envoyer ->
            val fil = Executors.newSingleThreadExecutor()
            val reponse = fil.submit<String> { envoyer("/restaurer", ByteArray(5) { 7 }) }
            val envoi = attendreRecu(autre)
            assertEquals(5, envoi.flux!!.readBytes().size)
            envoi.terminer(true)
            assertEquals("200", etat(reponse.get(10, TimeUnit.SECONDS)))
            fil.shutdownNow()
        }

    private fun attendreRecu(autre: ServeurTelephone = serveur): Envoi {
        repeat(100) {
            (autre.etat.value as? EtatServeur.Recu)?.let { return it.envoi }
            Thread.sleep(50)
        }
        throw AssertionError("rien reçu : ${autre.etat.value}")
    }
}
