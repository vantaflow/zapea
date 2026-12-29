package app.zapea.tv

import android.os.Environment
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.enregistrement.nomEnregistrement
import app.zapea.coeur.enregistrement.nomPartie
import app.zapea.tv.enregistrement.DossierApp
import app.zapea.tv.enregistrement.Partie
import app.zapea.tv.enregistrement.dossiersApp
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.Date
import kotlin.math.abs

/** Le vrai fichier d'Android, dans la mémoire de l'appareil. */
@RunWith(AndroidJUnit4::class)
class DossierAppTest {
    private val contexte = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dossier: DossierApp
    private val nom = nomPartie(nomEnregistrement(880_001, Date()), 1)
    private val octets = ByteArray(300_000) { (it % 251).toByte() }

    @Before
    fun preparer() {
        dossier = dossiersApp(contexte).first()
    }

    @After
    fun nettoyer() = dossier.effacer(nom)

    private fun Partie.tout(): ByteArray {
        val lus = ByteArray(taille.toInt())
        var place = 0
        while (place < lus.size) {
            // Par morceaux inégaux, et au milieu du tampon.
            val nombre = lire(place.toLong(), lus, place, minOf(70_001, lus.size - place))
            assertTrue("rien à $place", nombre > 0)
            place += nombre
        }
        return lus
    }

    @Test
    fun ceQuiSEcritSeRelitAussitotPuisApresFermeture() {
        val partie = dossier.creer(nom)
        assertEquals(0L, partie.taille)
        assertEquals(0, partie.lire(0, ByteArray(10), 0, 10))
        partie.ecrire(octets, 0, 100_000)
        assertArrayEquals(octets.copyOf(100_000), partie.tout())
        // Relire ne déplace pas l'écriture : la suite se met bien à la fin.
        partie.ecrire(octets, 100_000, 200_000)
        partie.garantir()
        assertEquals(300_000L, partie.taille)
        assertArrayEquals(octets, partie.tout())
        assertTrue("${partie.placeLibre()}", partie.placeLibre() > 0)
        partie.close()
        partie.close()
        assertThrows(IOException::class.java) { partie.ecrire(octets, 0, 1) }
        assertThrows(IOException::class.java) { partie.lire(0, ByteArray(1), 0, 1) }

        dossier.rouvrir(nom)!!.use {
            assertEquals(300_000L, it.taille)
            assertArrayEquals(octets, it.tout())
            assertThrows(IOException::class.java) { it.ecrire(octets, 0, 1) }
        }
        assertEquals(300_000L, File(dossier.repere, nom).length())
        // Jamais par-dessus un enregistrement qui existe.
        assertThrows(IOException::class.java) { dossier.creer(nom) }
        dossier.effacer(nom)
        assertNull(dossier.rouvrir(nom))
    }

    @Test
    fun leDossierEstPresentCacheEtDitSaPlace() {
        assertTrue(dossier.present())
        assertTrue("${dossier.placeLibre()}", dossier.placeLibre() > 0)
        dossier.creer(nom).use {
            // Deux façons de la lire, sur le même support : elles ne peuvent pas être loin l'une de l'autre.
            val ecart = abs(it.placeLibre() - dossier.placeLibre())
            assertTrue("$ecart", ecart < 200_000_000)
        }
        assertTrue(File(dossier.repere, ".nomedia").exists())
        // Un support qui n'est plus là : ni présent, ni place, ni fichier.
        val parti = DossierApp(File("/storage/0000-0000/Android/data/${contexte.packageName}/files/enregistrements"))
        assertFalse(parti.present())
        assertEquals(0L, parti.placeLibre())
        assertThrows(IOException::class.java) { parti.creer(nom) }
        assertNull(parti.rouvrir(nom))
    }

    /** Sans cela, un explorateur de fichiers lirait sans code l'enregistrement d'une chaîne verrouillée. */
    @Test
    fun surLaBoxAucuneAutreApplicationNeLitUnEnregistrement() {
        assertEquals(File(contexte.filesDir, "enregistrements").path, dossier.repere)
        dossier.creer(nom).use { it.ecrire(octets, 0, 100) }
        // Ni le fichier, ni son dossier ne s'ouvrent à un autre programme.
        listOf(File(dossier.repere, nom).path, dossier.repere).forEach {
            assertEquals(it, 0, Os.stat(it).st_mode and (OsConstants.S_IRWXG or OsConstants.S_IRWXO))
        }

        // Le reste de la liste ne contient que de vraies clés, jamais la mémoire partagée.
        val partagee = contexte.getExternalFilesDir(null)!!
        dossiersApp(contexte).drop(1).forEach {
            val lieu = File(it.repere)
            assertTrue(it.repere, Environment.isExternalStorageRemovable(lieu))
            assertFalse(it.repere, Environment.isExternalStorageEmulated(lieu))
        }
        if (Environment.isExternalStorageEmulated(partagee)) {
            assertTrue(dossiersApp(contexte).none { it.repere.startsWith(partagee.path) })
        }
    }

    /** Une clé peut porter un lien préparé ailleurs : le suivre toucherait un autre fichier de l'application. */
    @Test
    fun unLienNEstNiEcritNiSuivi() {
        val cible = File(contexte.filesDir, "cible.ts").apply { writeText("à garder") }
        try {
            File(dossier.repere).mkdirs()
            Os.symlink(cible.path, File(dossier.repere, nom).path)
            assertThrows(IOException::class.java) { dossier.creer(nom) }
            assertThrows(IOException::class.java) { dossier.rouvrir(nom) }
            // L'effacer n'efface que le lien.
            dossier.effacer(nom)
            assertEquals("à garder", cible.readText())
            dossier.creer(nom).use { it.ecrire(octets, 0, 10) }
            assertEquals("à garder", cible.readText())
        } finally {
            cible.delete()
        }
    }

    @Test
    fun unNomEtrangerNEstNiCreeNiOuvertNiEfface() {
        val voisin = File(contexte.filesDir, "voisin.ts").apply { writeText("à garder") }
        try {
            listOf("../voisin.ts", "voisin.ts", voisin.path, "", "../$nom").forEach {
                assertThrows(it, IOException::class.java) { dossier.creer(it) }
                assertThrows(it, IOException::class.java) { dossier.rouvrir(it) }
                assertThrows(it, IOException::class.java) { dossier.effacer(it) }
            }
            assertEquals("à garder", voisin.readText())
        } finally {
            voisin.delete()
        }
    }
}
