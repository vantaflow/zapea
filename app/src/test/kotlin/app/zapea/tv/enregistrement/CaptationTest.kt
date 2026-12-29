package app.zapea.tv.enregistrement

import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.enregistrement.PAQUET
import app.zapea.coeur.enregistrement.nomEnregistrement
import app.zapea.coeur.enregistrement.vecteurDe
import app.zapea.coeur.lecture.Rythme
import app.zapea.tv.donnees.Passage
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.essai.ServeurEssai
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FilterInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.InetAddress
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

private const val HLS = "#EXTM3U\n#EXT-X-TARGETDURATION:1\n"

class CaptationTest {
    /** Réponse de chaque adresse, d'après le nombre de fois où elle a déjà été demandée. */
    private val reponses = ConcurrentHashMap<String, (Int) -> ReponseEssai>()
    private val demandes = CopyOnWriteArrayList<String>()
    private val ouvertes = AtomicInteger()
    private val maximum = AtomicInteger()
    private val notes = CopyOnWriteArrayList<String>()
    private val fin = CountDownLatch(1)
    private val serveur = ServeurEssai({ null }, dynamique = ::repondre)
    private val enLigne = MutableStateFlow(true)
    private var dossier = FauxDossier()
    private var ecriture = nouvelle()

    /** « localhost » passe pour un serveur d'internet, « 127.0.0.1 » reste la maison. */
    private val internet get() = "http://localhost:${serveur.port}"
    private val maison get() = "http://127.0.0.1:${serveur.port}"

    @After
    fun fermer() {
        fin.countDown()
        serveur.close()
        // Vrai de chaque essai : ni l'adresse, ni ce que contient une liste ne sont notés.
        assertFalse("$notes", Regex("localhost|127\\.0\\.0\\.1|http|\\.ts|/").containsMatchIn(notes.toString()))
    }

    private fun repondre(adresse: String): ReponseEssai? {
        val rang = demandes.count { it == adresse }
        demandes += adresse
        val reponse = reponses[adresse]?.invoke(rang) ?: return null
        // Le client quitte une redirection sans attendre sa fin.
        if (reponse.vers != null) return reponse
        maximum.accumulateAndGet(ouvertes.incrementAndGet()) { a, b -> maxOf(a, b) }
        return ReponseEssai(reponse.etat, Suivi(reponse.corps), reponse.longueur)
    }

    private inner class Suivi(
        flux: InputStream,
    ) : FilterInputStream(flux) {
        override fun close() {
            ouvertes.decrementAndGet()
            super.close()
        }
    }

    /** Un octet de temps en temps, sans fin. */
    private inner class Goutte : InputStream() {
        override fun read(): Int = if (fin.await(50, TimeUnit.MILLISECONDS)) -1 else 0

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            val lu = read()
            if (lu >= 0) b[off] = lu.toByte()
            return if (lu < 0) -1 else 1
        }
    }

    /** Des zéros, sans fin et sans attendre. */
    private class Vide : InputStream() {
        override fun read(): Int = 0

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = len.also { b.fill(0, off, off + len) }
    }

    private fun nouvelle(): Ecriture {
        dossier = FauxDossier()
        val horloge = { System.nanoTime() / 1_000_000 }
        return Ecriture(dossier, nomEnregistrement(1, Date(0)), 10L * PAQUET, PAQUET.toLong(), horloge)
    }

    private fun octets(
        contenu: ByteArray,
        longueur: Long? = null,
    ) = ReponseEssai(corps = contenu.inputStream(), longueur = longueur)

    private fun donner(
        chemin: String,
        contenu: ByteArray,
    ) {
        reponses[chemin] = { octets(contenu) }
    }

    private fun donner(
        chemin: String,
        contenu: String,
    ) = donner(chemin, contenu.toByteArray())

    private fun captation(
        adresse: suspend () -> Passage,
        patienceMs: Long = 400,
        silenceMs: Long = 2_000,
        morceauMax: Long = 200_000_000,
    ) = Captation(
        adresse = adresse,
        ecriture = ecriture,
        enLigne = enLigne,
        rythme = Rythme(listOf(10, 10, 10), refusMs = 10, stableMs = 60_000, silenceMs = silenceMs),
        patienceMs = patienceMs,
        noter = { quoi, _ -> notes += quoi },
        relanceMs = 50,
        morceauMax = morceauMax,
        resoudre = { listOf(InetAddress.getByName(if (it == "localhost") "203.0.113.5" else it)) },
    )

    private fun capter(captation: Captation): CauseFin = runBlocking { withTimeout(30_000) { captation.capter() } }

    private fun capter(adresse: String): CauseFin = capter(captation({ Passage.Libre(adresse) }))

    private fun ecrit(): ByteArray = dossier.contenu()

    private fun chiffrer(
        clair: ByteArray,
        cle: ByteArray,
        vecteur: ByteArray,
    ): ByteArray {
        val moteur = Cipher.getInstance("AES/CBC/PKCS5Padding")
        moteur.init(Cipher.ENCRYPT_MODE, SecretKeySpec(cle, "AES"), IvParameterSpec(vecteur))
        return moteur.doFinal(clair)
    }

    @Test
    fun uneSeuleConnexionALaFois() {
        val morceaux = List(5) { fluxTs(20, graine = it) }
        morceaux.forEachIndexed { rang, contenu -> donner("/v/$rang.ts", contenu) }
        donner("/chaine", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=9\nv/grande\n#EXT-X-STREAM-INF:BANDWIDTH=1\nv/petite\n")
        reponses["/v/grande"] = { rang ->
            // La liste avance d'un morceau, puis dit sa fin.
            val debut = "$HLS#EXT-X-MEDIA-SEQUENCE:$rang\n"
            val suite = (rang..rang + 3).joinToString("\n") { "$it.ts" }
            octets((debut + suite + if (rang == 1) "\n#EXT-X-ENDLIST" else "").toByteArray())
        }
        assertEquals(CauseFin.TERMINEE, capter("$internet/chaine"))
        val attendues = listOf("/chaine", "/v/grande", "/v/1.ts", "/v/2.ts", "/v/3.ts", "/v/grande", "/v/4.ts")
        assertEquals(attendues, demandes.toList())
        assertEquals(1, maximum.get())
        assertArrayEquals(morceaux.drop(1).reduce { tout, suite -> tout + suite }, ecrit())
        assertEquals(emptyList<Long>(), ecriture.etat().coutures)
    }

    @Test
    fun uneCoupureFaitUneCouture() {
        val flux = fluxTs(200)
        reponses["/a"] = { rang ->
            // Coupée en plein paquet, puis reprise un peu plus loin, elle aussi au milieu d'un paquet.
            octets(if (rang == 0) flux.copyOf(100 * PAQUET + 50) else flux.copyOfRange(120 * PAQUET - 70, flux.size))
        }
        val coupees = CopyOnWriteArrayList<Boolean>()
        lateinit var suivie: Captation
        suivie =
            captation(
                adresse = {
                    coupees += suivie.coupee.value
                    if (coupees.size < 3) Passage.Libre("$internet/a|User-Agent=x") else Passage.Illisible
                },
            )
        assertEquals(CauseFin.ABSENTE, capter(suivie))
        assertArrayEquals(flux.copyOf(100 * PAQUET) + flux.copyOfRange(120 * PAQUET, flux.size), ecrit())
        assertEquals(listOf(100L * PAQUET), ecriture.etat().coutures)
        assertEquals(1, maximum.get())
        assertEquals(listOf(false, true, true), coupees.toList())
        assertTrue(suivie.commencee.value)
    }

    @Test
    fun unMorceauCoupeNEstPasEcritDeuxFois() {
        val morceaux = List(3) { fluxTs(400, graine = it) }
        donner("/liste", "${HLS}0.ts\n1.ts\n2.ts\n#EXT-X-ENDLIST")
        morceaux.forEachIndexed { rang, contenu ->
            reponses["/$rang.ts"] = { essai ->
                // Celui du milieu est coupé deux fois, un peu plus loin la seconde.
                val recu = if (rang == 1 && essai < 2) contenu.copyOf(20_001 * (essai + 1)) else contenu
                octets(recu, contenu.size.toLong())
            }
        }
        assertEquals(CauseFin.TERMINEE, capter("$internet/liste"))
        assertEquals(3, demandes.count { it == "/1.ts" })
        assertEquals(1, demandes.count { it == "/0.ts" })
        assertArrayEquals(morceaux[0] + morceaux[1] + morceaux[2], ecrit())
        assertEquals(emptyList<Long>(), ecriture.etat().coutures)
    }

    @Test
    fun leMorceauChiffreSortEnClair() {
        val morceaux = List(3) { fluxTs(300, graine = it) }
        val cles = List(2) { Random(it).nextBytes(16) }
        val vecteur = ByteArray(15) + 0x2A
        donner(
            "/liste",
            "$HLS#EXT-X-MEDIA-SEQUENCE:7\n#EXT-X-KEY:METHOD=AES-128,URI=\"cle0\"\na.ts\nb.ts\n" +
                "#EXT-X-KEY:METHOD=AES-128,URI=\"cle1\",IV=0x2a\nc.ts\n#EXT-X-ENDLIST",
        )
        cles.forEachIndexed { rang, cle -> donner("/cle$rang", cle) }
        donner("/a.ts", chiffrer(morceaux[0], cles[0], vecteurDe(7)))
        val deuxieme = chiffrer(morceaux[1], cles[0], vecteurDe(8))
        // Coupé au milieu d'un bloc, sans que le serveur ait dit sa taille.
        reponses["/b.ts"] = { essai -> octets(if (essai == 0) deuxieme.copyOf(30_001) else deuxieme) }
        donner("/c.ts", chiffrer(morceaux[2], cles[1], vecteur))
        assertEquals(CauseFin.TERMINEE, capter("$internet/liste"))
        assertArrayEquals(morceaux[0] + morceaux[1] + morceaux[2], ecrit())
        assertEquals(emptyList<Long>(), ecriture.etat().coutures)
        // Gardée d'un morceau à l'autre, relue seulement après la coupure.
        assertEquals(listOf(2, 1), listOf("/cle0", "/cle1").map { cle -> demandes.count { it == cle } })
    }

    @Test
    fun ceQuiNeSuitPasFaitUneCouture() {
        val morceaux = List(4) { fluxTs(20, graine = it) }
        morceaux.forEachIndexed { rang, contenu -> donner("/$rang.ts", contenu) }
        // Le deuxième n'est plus là, et le dernier est annoncé comme une rupture.
        reponses["/1.ts"] = { ReponseEssai("404 Not Found") }
        donner("/liste", "${HLS}0.ts\n1.ts\n2.ts\n#EXT-X-DISCONTINUITY\n3.ts\n#EXT-X-ENDLIST")
        assertEquals(CauseFin.TERMINEE, capter("$internet/liste"))
        assertArrayEquals(morceaux[0] + morceaux[2] + morceaux[3], ecrit())
        assertEquals(listOf(20L * PAQUET, 40L * PAQUET), ecriture.etat().coutures)
    }

    /** Un fournisseur en panne, ou hostile : cinq cents demandes d'affilée feraient bloquer le compte. */
    @Test
    fun uneListeFinieDontToutManqueNeFaitNiRafaleNiAttenteSansFin() {
        val premier = fluxTs(20)
        donner("/0.ts", premier)
        donner("/liste", HLS + (0..500).joinToString("\n") { "$it.ts" } + "\n#EXT-X-ENDLIST")
        val debut = System.nanoTime()
        assertEquals(CauseFin.CONNEXION, capter(captation({ Passage.Libre("$internet/liste") }, silenceMs = 500)))
        val duree = (System.nanoTime() - debut) / 1_000_000
        // Trois secondes sans rien recevoir, une seconde au moins entre deux demandes.
        assertTrue("$duree", duree in 3_000..15_000)
        val absents = demandes.count { it.endsWith(".ts") } - 1
        assertTrue("$demandes", absents in 2..(duree / 1_000 + 1).toInt())
        assertArrayEquals(premier, ecrit())
    }

    @Test
    fun unMorceauAnnonceTropTotEstRedemandeUneFois() {
        val morceaux = List(4) { fluxTs(20, graine = it) }
        morceaux.forEachIndexed { rang, contenu -> donner("/$rang.ts", contenu) }
        val absent = ReponseEssai("404 Not Found")
        // L'un arrive à la seconde demande, l'autre jamais.
        reponses["/1.ts"] = { rang -> if (rang == 0) absent else octets(morceaux[1]) }
        reponses["/2.ts"] = { absent }
        reponses["/liste"] = { rang ->
            val liste = if (rang == 0) "0.ts\n1.ts" else "0.ts\n1.ts\n2.ts\n3.ts"
            octets((HLS + liste + if (rang < 3) "" else "\n#EXT-X-ENDLIST").toByteArray())
        }
        assertEquals(CauseFin.TERMINEE, capter("$internet/liste"))
        assertArrayEquals(morceaux[0] + morceaux[1] + morceaux[3], ecrit())
        assertEquals(listOf(40L * PAQUET), ecriture.etat().coutures)
        assertEquals(listOf(2, 2, 1), listOf("/1.ts", "/2.ts", "/3.ts").map { nom -> demandes.count { it == nom } })
    }

    @Test
    fun chaqueContenuRefuseASaRaison() {
        val page = "<html><body>Abonnement</body></html>"
        val cle = "$HLS#EXT-X-KEY:METHOD=AES-128,URI=\"cle\"\nbon.ts"
        val bon = fluxTs(20)
        val fmp4 = byteArrayOf(0, 0, 0, 24) + "stypmsdh".toByteArray() + ByteArray(1_000)
        val son = "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"s\",URI=\"son\"\n#EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO=\"s\"\nv"
        val liste = "${HLS}suite"
        val essais: List<Triple<CauseFin, String, ByteArray?>> =
            listOf(
                Triple(CauseFin.PROTEGE, "", fluxTs(2_100, brouille = true)),
                Triple(CauseFin.PROTEGE, "$HLS#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"cle\"\nbon.ts", null),
                Triple(CauseFin.PROTEGE, liste, fluxTs(2_100, brouille = true)),
                // Clé de mauvaise taille : trop courte, trop longue, ou une page.
                Triple(CauseFin.PROTEGE, cle, ByteArray(15)),
                Triple(CauseFin.PROTEGE, cle, ByteArray(17)),
                Triple(CauseFin.PROTEGE, cle, page.toByteArray()),
                Triple(CauseFin.FMP4, "$HLS#EXT-X-MAP:URI=\"debut\"\nbon.ts", null),
                Triple(CauseFin.FMP4, liste, fmp4),
                Triple(CauseFin.SON_SEPARE, "#EXTM3U\n$son", null),
                Triple(CauseFin.FORMAT, "$HLS#EXT-X-BYTERANGE:1880@0\nbon.ts", null),
                Triple(CauseFin.FORMAT, page, null),
                Triple(CauseFin.FORMAT, liste, page.toByteArray()),
                // Une clé de la bonne taille, mais fausse.
                Triple(CauseFin.FORMAT, cle, ByteArray(16)),
                // Une liste qui mène à une autre liste, encore et encore.
                Triple(CauseFin.FORMAT, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nchaine", null),
                Triple(CauseFin.FORMAT, HLS + "# rien\n".repeat(200_000), null),
                Triple(CauseFin.FORMAT, HLS + "bon.ts\n".repeat(5_001), null),
            )
        donner("/bon.ts", bon)
        essais.forEachIndexed { rang, (raison, chaine, suite) ->
            ecriture = nouvelle()
            demandes.clear()
            if (chaine.isEmpty()) donner("/chaine", suite!!) else donner("/chaine", chaine)
            listOf("/suite", "/cle").forEach { if (suite != null) donner(it, suite) }
            assertEquals("essai $rang", raison, capter("$internet/chaine"))
            // Refusé tout de suite : rien n'est redemandé, sauf la liste qui mène à elle-même.
            assertTrue("essai $rang : $demandes", demandes.count { it == "/chaine" } <= if (rang == 13) 2 else 1)
        }
        listOf("rtsp://a.invalid/x", "udp://@239.0.0.1:1234", "file:///etc/hosts", "").forEach {
            assertEquals(it, CauseFin.FORMAT, capter(it))
        }
    }

    @Test
    fun unMorceauDemesureEstRefuse() {
        donner("/liste", "${HLS}gros.ts")
        // Annoncé trop gros, puis trop gros sans le dire.
        val flux = fluxTs(1_000)
        reponses["/gros.ts"] = { octets(flux, longueur = 200_000_001) }
        assertEquals(CauseFin.FORMAT, capter("$internet/liste"))
        assertEquals(0, ecrit().size)
        donner("/gros.ts", flux)
        assertEquals(CauseFin.FORMAT, capter(captation({ Passage.Libre("$internet/liste") }, morceauMax = 100_000)))
        assertTrue("${ecrit().size}", ecrit().size <= 100_000)
        assertArrayEquals(flux.copyOf(ecrit().size), ecrit())
    }

    @Test
    fun unFluxSansVideoFinitParEtreRefuse() {
        // Quelques paquets, puis autre chose sans fin : seule la limite de 1 Mo fait quitter cette réponse.
        val flux = fluxTs(20)
        reponses["/a"] = { rang ->
            if (rang == 0) {
                ReponseEssai(corps = SequenceInputStream(flux.inputStream(), Vide()))
            } else {
                ReponseEssai("500 Panne")
            }
        }
        val adresse = Passage.Libre("$internet/a")
        assertEquals(CauseFin.CONNEXION, capter(captation({ adresse }, patienceMs = 5_000, silenceMs = 20_000)))
        assertTrue("$demandes", demandes.size > 1)
        assertArrayEquals(flux, ecrit())
    }

    @Test
    fun uneChaineDInternetNeViseJamaisLaMaison() {
        val prive = fluxTs(20)
        donner("/prive", prive)
        reponses["/redirigee"] = { ReponseEssai("302 Found", vers = "$maison/prive") }
        donner("/morceau", "$HLS$maison/prive\n#EXT-X-ENDLIST")
        donner("/morceau2", "${HLS}redirigee\n#EXT-X-ENDLIST")
        donner("/variante", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n$maison/prive")
        donner("/cle", "$HLS#EXT-X-KEY:METHOD=AES-128,URI=\"$maison/prive\"\nbon.ts\n#EXT-X-ENDLIST")
        donner("/cle2", "$HLS#EXT-X-KEY:METHOD=AES-128,URI=\"redirigee\"\nbon.ts\n#EXT-X-ENDLIST")
        donner("/fichier", "${HLS}file:///etc/hosts\n#EXT-X-ENDLIST")
        listOf("/redirigee", "/morceau", "/morceau2", "/variante", "/cle", "/cle2", "/fichier").forEach {
            assertEquals(it, CauseFin.CONNEXION, capter("$internet$it"))
        }
        assertEquals(0, demandes.count { it == "/prive" })
        assertEquals(0, ecrit().size)
        // Une chaîne de la maison peut y rester : c'est bien le départ qui compte.
        assertEquals(CauseFin.TERMINEE, capter("$maison/morceau"))
        assertArrayEquals(prive, ecrit())
    }

    @Test
    fun uneRedirectionEstSuivieEtLaListeSeRelitASonAdresseFinale() {
        val morceaux = List(4) { fluxTs(20, graine = it) }
        reponses["/chaine"] = { ReponseEssai("302 Found", vers = "/ailleurs/liste") }
        morceaux.forEachIndexed { rang, contenu -> donner("/ailleurs/$rang.ts", contenu) }
        reponses["/ailleurs/liste"] = { rang ->
            octets("${HLS}0.ts\n1.ts\n2.ts${if (rang > 0) "\n3.ts\n#EXT-X-ENDLIST" else ""}".toByteArray())
        }
        assertEquals(CauseFin.TERMINEE, capter("$internet/chaine"))
        assertEquals(1, demandes.count { it == "/chaine" })
        assertArrayEquals(morceaux.reduce { tout, suite -> tout + suite }, ecrit())
    }

    @Test
    fun unRefusNAQuUnSeulEssai() {
        mapOf("403 Forbidden" to 2, "429 Trop" to 2, "500 Panne" to 4).forEach { (etat, essais) ->
            demandes.clear()
            reponses["/a"] = { ReponseEssai(etat) }
            val raison = if (essais == 2) CauseFin.REFUS else CauseFin.CONNEXION
            assertEquals(etat, raison, capter("$internet/a"))
            assertEquals(etat, essais, demandes.size)
        }
    }

    @Test
    fun apresAvoirRecuElleInsistePuisRenonce() {
        val flux = fluxTs(30)
        // Un refus, une page, une panne : tout peut s'arranger une fois l'enregistrement commencé.
        reponses["/a"] = { rang ->
            when (rang) {
                0 -> octets(flux)
                1, 2 -> ReponseEssai("403 Forbidden")
                3 -> octets("<html></html>".toByteArray())
                4 -> octets(flux)
                else -> ReponseEssai("500 Panne")
            }
        }
        val debut = System.nanoTime()
        assertEquals(CauseFin.CONNEXION, capter("$internet/a"))
        val duree = (System.nanoTime() - debut) / 1_000_000
        assertTrue("$duree", duree in 400..20_000)
        assertTrue("$demandes", demandes.size in 6..16)
        assertArrayEquals(flux + flux, ecrit())
        ecriture.finir()
        Relue(dossier, nomEnregistrement(1, Date(0)), 6, ecriture.etat().coutures).use {
            assertEquals(2L * flux.size, it.octets)
            assertEquals(flux.size.toLong(), it.suiteDe(0))
        }
    }

    @Test
    fun sansReseauElleAttendPuisRenonce() {
        donner("/a", fluxTs(20))
        enLigne.value = false
        assertEquals(CauseFin.CONNEXION, capter("$internet/a"))
        assertTrue(demandes.isEmpty())
        // Il revient à temps : l'enregistrement commence.
        runBlocking {
            val captation = captation({ Passage.Libre("$internet/a") }, patienceMs = 5_000)
            val fin = async { captation.capter() }
            delay(200)
            assertTrue(captation.coupee.value)
            enLigne.value = true
            withTimeout(5_000) { captation.commencee.first { it } }
            captation.couper()
            assertEquals(CauseFin.ARRETE, fin.await())
        }
    }

    @Test
    fun couperArreteToutDeSuiteEtPourDeBon() =
        runBlocking {
            val flux = fluxTs(20)
            reponses["/a"] = { ReponseEssai(corps = SequenceInputStream(flux.inputStream(), Goutte())) }
            val captation = captation({ Passage.Libre("$internet/a") }, silenceMs = 20_000)
            val fin = async { captation.capter() }
            withTimeout(5_000) { captation.commencee.first { it } }
            withTimeout(1_500) { captation.couper() }
            // Couper attend la fin : plus rien ne s'écrit ni ne se demande ensuite.
            val taille = ecrit().size
            assertEquals(CauseFin.ARRETE, fin.await())
            delay(200)
            assertEquals(taille, ecrit().size)
            assertEquals(listOf("/a"), demandes.toList())
            // Avant même de commencer.
            val autre = captation({ Passage.Libre("$internet/a") })
            withTimeout(1_000) { autre.couper() }
            assertEquals(CauseFin.ARRETE, autre.capter())
            assertEquals(1, demandes.size)
        }

    @Test
    fun uneAnnulationLibereVite() =
        runBlocking {
            reponses["/a"] = { ReponseEssai(corps = Goutte()) }
            val captation = captation({ Passage.Libre("$internet/a") }, silenceMs = 20_000)
            val travail = launch(Dispatchers.Default) { captation.capter() }
            withTimeout(5_000) { while (demandes.isEmpty()) delay(10) }
            withTimeout(1_500) { travail.cancelAndJoin() }
            withTimeout(1_000) { captation.couper() }
        }

    @Test
    fun uneReponseQuiNAvancePlusEstCoupee() {
        val flux = fluxTs(20)
        reponses["/a"] = { ReponseEssai(corps = SequenceInputStream(flux.inputStream(), Goutte())) }
        val captation = captation({ Passage.Libre("$internet/a") }, patienceMs = 2_000, silenceMs = 300)
        runBlocking {
            val fin = async { captation.capter() }
            // Une nouvelle demande : la première réponse, qui ne finissait pas, a donc été quittée.
            withTimeout(10_000) { while (demandes.size < 2) delay(20) }
            reponses["/a"] = { ReponseEssai("500 Panne") }
            assertEquals(CauseFin.CONNEXION, withTimeout(10_000) { fin.await() })
        }
        assertArrayEquals(flux, ecrit().copyOf(flux.size))
    }

    @Test
    fun uneListeQuiNAvancePlusFinitParUneCoupure() {
        donner("/liste", "${HLS}0.ts\n1.ts")
        listOf("/0.ts", "/1.ts").forEach { donner(it, fluxTs(20)) }
        assertEquals(CauseFin.CONNEXION, capter(captation({ Passage.Libre("$internet/liste") }, silenceMs = 500)))
        // Jamais plus d'une fois le même morceau, et une seconde au moins entre deux listes.
        assertEquals(2, demandes.count { it.endsWith(".ts") })
        assertEquals(40 * PAQUET, ecrit().size)
    }

    @Test
    fun leVerrouEtLAbsenceArretentSansRienDemander() {
        assertEquals(CauseFin.VERROUILLEE, capter(captation({ Passage.Verrouille })))
        assertEquals(CauseFin.ABSENTE, capter(captation({ Passage.Illisible })))
        assertTrue(demandes.isEmpty())
        // Un verrou posé en route s'applique à la prochaine connexion.
        donner("/a", fluxTs(20))
        val libre = Passage.Libre("$internet/a")
        assertEquals(CauseFin.VERROUILLEE, capter(captation({ if (demandes.size < 2) libre else Passage.Verrouille })))
        assertEquals(2, demandes.size)
    }

    @Test
    fun leSupportPleinOuRetireArreteToutEtResteLisible() {
        val flux = fluxTs(60)
        donner("/a", flux)
        dossier.capacite = 30L * PAQUET
        assertEquals(CauseFin.PLACE, capter("$internet/a"))
        assertArrayEquals(flux.copyOf(30 * PAQUET), ecrit())
        ecriture = nouvelle()
        dossier.retire = true
        assertEquals(CauseFin.SUPPORT, capter("$internet/a"))
        assertEquals(2, demandes.size)
    }
}
