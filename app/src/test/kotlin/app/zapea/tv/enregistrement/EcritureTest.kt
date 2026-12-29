package app.zapea.tv.enregistrement

import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.enregistrement.PAQUET
import app.zapea.coeur.enregistrement.estNomDePartie
import app.zapea.coeur.enregistrement.nomEnregistrement
import app.zapea.tv.lecture.VideoEcrite
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Date
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private const val PARTIE = 10L * PAQUET

class EcritureTest {
    @get:Rule
    val temporaire = TemporaryFolder()

    private val dossier = FauxDossier()
    private val nom = nomEnregistrement(7, Date(0))
    private var heure = 0L

    private fun ecriture(
        partieMax: Long = PARTIE,
        placeGardee: Long = 0,
    ) = Ecriture(dossier, nom, partieMax, placeGardee) { heure }

    private fun Ecriture.ecrire(octets: ByteArray) = ecrire(octets, 0, octets.size)

    /** Lit comme le lecteur vidéo, depuis [depart] jusqu'à la fin ou à la couture. */
    private fun VideoEcrite.toutDepuis(depart: Long): ByteArray {
        val lus = ByteArrayOutputStream()
        val tampon = ByteArray(1_000)
        while (true) {
            val nombre = lire(depart, depart + lus.size(), tampon, 0, tampon.size)
            if (nombre < 0) return lus.toByteArray()
            lus.write(tampon, 0, nombre)
        }
    }

    private fun raison(action: () -> Unit): CauseFin = assertThrows(ArretEcriture::class.java) { action() }.raison

    @Test
    fun lesPartiesSeSuiventSansPerdreUnOctet() {
        val flux = fluxTs(95)
        val ecriture = ecriture()
        var ecrits = 0
        // Des envois plus petits, puis plus grands qu'une partie.
        for (paquets in listOf(1, 3, 9, 30, 52)) {
            ecriture.ecrire(flux, ecrits, paquets * PAQUET)
            ecrits += paquets * PAQUET
        }
        ecriture.finir()
        assertEquals(List(9) { PARTIE.toInt() } + 5 * PAQUET, dossier.tailles)
        assertArrayEquals(flux, dossier.contenu())
        assertArrayEquals(flux, ecriture.toutDepuis(0))
        assertEquals(EtatEcriture(10, flux.size.toLong()), ecriture.etat())
        ecriture.close()
        assertEquals(10, dossier.fermees.get())
        Relue(dossier, nom, 10, emptyList()).use {
            assertEquals(flux.size.toLong(), it.octets)
            assertArrayEquals(flux, it.toutDepuis(0))
            assertArrayEquals(flux.copyOfRange(4_000, flux.size), it.toutDepuis(4_000))
        }
    }

    @Test
    fun leLecteurAttendPuisRecoit() {
        val ecriture = ecriture()
        val fil = Executors.newSingleThreadExecutor()
        val lecture = fil.submit<ByteArray> { ecriture.toutDepuis(0) }
        assertThrows(TimeoutException::class.java) { lecture.get(200, TimeUnit.MILLISECONDS) }
        val flux = fluxTs(25)
        ecriture.ecrire(flux, 0, 12 * PAQUET)
        assertThrows(TimeoutException::class.java) { lecture.get(200, TimeUnit.MILLISECONDS) }
        ecriture.ecrire(flux, 12 * PAQUET, 13 * PAQUET)
        ecriture.finir()
        assertArrayEquals(flux, lecture.get(5, TimeUnit.SECONDS))
        fil.shutdownNow()
    }

    @Test
    fun arreterLeLecteurNeGeneNiLEcritureNiLeSuivant() {
        val ecriture = ecriture()
        val flux = fluxTs(4)
        ecriture.ecrire(flux, 0, 2 * PAQUET)
        val fil = Executors.newSingleThreadExecutor()
        val lecture = fil.submit<Int> { ecriture.lire(0, 2L * PAQUET, ByteArray(10), 0, 10) }
        assertThrows(TimeoutException::class.java) { lecture.get(200, TimeUnit.MILLISECONDS) }
        fil.shutdownNow()
        val erreur = assertThrows(ExecutionException::class.java) { lecture.get(5, TimeUnit.SECONDS) }
        assertTrue("${erreur.cause}", erreur.cause is InterruptedIOException)
        ecriture.ecrire(flux, 2 * PAQUET, 2 * PAQUET)
        ecriture.finir()
        assertArrayEquals(flux, ecriture.toutDepuis(0))
    }

    @Test
    fun ilSArreteALaCoutureEtRepartApres() {
        val ecriture = ecriture()
        val flux = fluxTs(30)
        // Avant le premier octet, puis deux fois de suite : une seule couture, et seulement s'il y a une suite.
        ecriture.coudre()
        ecriture.ecrire(flux, 0, 12 * PAQUET)
        ecriture.coudre()
        ecriture.coudre()
        ecriture.ecrire(flux, 12 * PAQUET, 18 * PAQUET)
        ecriture.coudre()
        ecriture.finir()
        val couture = 12L * PAQUET
        assertEquals(listOf(couture), ecriture.etat().coutures)
        Relue(dossier, nom, 3, listOf(couture, 0, 1_000_000, -5)).use { relue ->
            listOf(ecriture, relue).forEach {
                assertArrayEquals(flux.copyOf(couture.toInt()), it.toutDepuis(0))
                assertEquals(couture, it.suiteDe(0))
                assertArrayEquals(flux.copyOfRange(couture.toInt(), flux.size), it.toutDepuis(couture))
                assertNull(it.suiteDe(couture))
            }
        }
    }

    @Test
    fun leDirectSuitQuatreSecondesDerriereSansPasserLaCouture() {
        val ecriture = ecriture()
        val paquet = fluxTs(1)
        assertEquals(0L, ecriture.direct())
        // Un paquet par seconde.
        repeat(11) {
            heure = it * 1_000L
            ecriture.ecrire(paquet)
        }
        assertEquals(6L * PAQUET, ecriture.direct())
        // Rien n'arrive plus : il reste de quoi voir quelque chose.
        heure = 60_000
        assertEquals(6L * PAQUET, ecriture.direct())
        ecriture.coudre()
        ecriture.ecrire(paquet)
        assertEquals(11L * PAQUET, ecriture.direct())
    }

    @Test
    fun sousLaReserveToutSArreteEtSeRelit() {
        val flux = fluxTs(50_000)
        dossier.capacite = 12_000_000
        val ecriture = ecriture(partieMax = 100_000L * PAQUET, placeGardee = 5_000_000)
        var ecrits = 0
        val raison =
            raison {
                repeat(500) {
                    ecriture.ecrire(flux, ecrits, 100 * PAQUET)
                    ecrits += 100 * PAQUET
                }
            }
        assertEquals(CauseFin.PLACE, raison)
        ecriture.finir()
        // La réserve est contrôlée tous les 8 Mo, et le dernier envoi est compté.
        assertTrue("$ecrits", ecrits in 7_900_000..8_000_000)
        val attendu = flux.copyOf(ecriture.etat().octets.toInt())
        assertArrayEquals(attendu, dossier.contenu())
        assertArrayEquals(attendu, ecriture.toutDepuis(0))
        // Déjà sous la réserve : rien ne commence.
        dossier.capacite = 12_900_000
        val autre = Ecriture(dossier, nomEnregistrement(8, Date(0)), PARTIE, 5_000_000) { heure }
        assertEquals(CauseFin.PLACE, raison { autre.ecrire(flux, 0, PAQUET) })
        assertEquals(0L, autre.etat().octets)
    }

    @Test
    fun unSupportPleinSeDitMemeEntreDeuxControles() {
        dossier.capacite = 25L * PAQUET
        val ecriture = ecriture(placeGardee = PAQUET.toLong())
        assertEquals(CauseFin.PLACE, raison { repeat(30) { ecriture.ecrire(fluxTs(1)) } })
    }

    @Test
    fun leSupportDisparuDitSaRaison() {
        val ecriture = ecriture()
        val flux = fluxTs(3)
        ecriture.ecrire(flux)
        dossier.abime = true
        assertEquals(CauseFin.ECRITURE, raison { ecriture.ecrire(flux) })
        dossier.retire = true
        assertEquals(CauseFin.SUPPORT, raison { ecriture.ecrire(flux) })
        // Même la fin échoue, mais elle est dite à qui lisait.
        assertEquals(CauseFin.SUPPORT, raison { ecriture.finir() })
        assertEquals(-1, ecriture.lire(0, flux.size.toLong(), ByteArray(1), 0, 1))
        ecriture.close()
        // La clé revient : ce qui était écrit se relit.
        dossier.retire = false
        dossier.abime = false
        Relue(dossier, nom, 1, emptyList()).use { assertArrayEquals(flux, it.toutDepuis(0)) }
    }

    @Test
    fun fermerLibereUnLecteurQuiAttend() {
        val ecriture = ecriture()
        val fil = Executors.newSingleThreadExecutor()
        val lecture = fil.submit<Int> { ecriture.lire(0, 0, ByteArray(1), 0, 1) }
        assertThrows(TimeoutException::class.java) { lecture.get(200, TimeUnit.MILLISECONDS) }
        ecriture.close()
        assertEquals(-1, lecture.get(5, TimeUnit.SECONDS))
        fil.shutdownNow()
        // Et plus rien ne s'écrit ensuite, pas même un fichier vide.
        assertEquals(CauseFin.ECRITURE, raison { ecriture.ecrire(fluxTs(1)) })
        assertTrue(dossier.noms.isEmpty())
    }

    @Test
    fun arreteNetIlSeRelitSansSonDernierPaquetIncomplet() {
        val flux = fluxTs(25)
        val ecriture = ecriture()
        ecriture.ecrire(flux)
        ecriture.close()
        dossier.tronquer(100)
        Relue(dossier, nom, 3, emptyList()).use {
            assertArrayEquals(flux.copyOf(24 * PAQUET), it.toutDepuis(0))
        }
        // Une partie du milieu manque : ce qui la précède se lit.
        dossier.effacer(dossier.noms[1])
        Relue(dossier, nom, 3, emptyList()).use { assertArrayEquals(flux.copyOf(10 * PAQUET), it.toutDepuis(0)) }
        Relue(dossier, nomEnregistrement(9, Date(0)), 3, emptyList()).use { assertEquals(0L, it.octets) }
    }

    @Test
    fun toutEstGarantiAuPlusTardToutesLesDixSecondes() {
        val ecriture = ecriture(partieMax = 1_000L * PAQUET)
        repeat(31) {
            heure = it * 1_000L
            ecriture.ecrire(fluxTs(1))
        }
        assertEquals(3, dossier.garanties.get())
        ecriture.finir()
        assertEquals(4, dossier.garanties.get())
    }

    @Test
    fun unFluxFaitDeRupturesSArrete() {
        val ecriture = ecriture(partieMax = 100_000L * PAQUET)
        val paquet = fluxTs(1)
        val raison =
            raison {
                repeat(21_000) {
                    ecriture.coudre()
                    ecriture.ecrire(paquet)
                }
            }
        assertEquals(CauseFin.FORMAT, raison)
        assertEquals(20_000, ecriture.etat().coutures.size)
    }

    @Test
    fun laPlaceSeLitSansRienCreer() {
        val racine = File(temporaire.root, "enregistrements")
        val reel = DossierApp(racine)
        assertTrue("${reel.placeLibre()}", reel.placeLibre() > 0)
        assertEquals(0, temporaire.root.list()!!.size)
        racine.mkdirs()
        assertTrue(reel.placeLibre() > 0)
        // Clé retirée : surtout pas la place d'un dossier plus haut, qui serait celle de la mémoire de la télé.
        assertEquals(0L, DossierApp(File(temporaire.root, "cle/files/enregistrements")).placeLibre())
    }

    @Test
    fun aucunNomNeVientDeLaListe() {
        ecriture().ecrire(fluxTs(15))
        assertEquals(listOf("$nom-01.ts", "$nom-02.ts"), dossier.noms)
        assertTrue(dossier.noms.all(::estNomDePartie))
        // Un nom gardé en base, puis abîmé, ne mène jamais hors du dossier.
        val voisin = temporaire.newFile("voisin.ts")
        val reel = DossierApp(File(temporaire.root, "enregistrements"))
        listOf("../voisin.ts", voisin.path, "voisin.ts", "").forEach {
            assertThrows(it, IOException::class.java) { reel.creer(it) }
            assertThrows(it, IOException::class.java) { reel.rouvrir(it) }
            assertThrows(it, IOException::class.java) { reel.effacer(it) }
        }
        assertTrue(voisin.exists())
        assertFalse(File(temporaire.root, "enregistrements").exists())
        assertNull(reel.rouvrir("$nom-01.ts"))
    }
}
