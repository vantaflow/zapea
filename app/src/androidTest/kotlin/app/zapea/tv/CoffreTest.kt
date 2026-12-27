package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.CoffreIndisponible
import app.zapea.tv.donnees.Enveloppe
import app.zapea.tv.donnees.EnveloppeKeystore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CoffreTest : EssaiBase() {
    private suspend fun preparer(): Long {
        val liste = donnees.ajouterListe("Ma liste", Acces.M3u("adresse-1"))
        donnees.importer(liste, chaines(10))
        donnees.marquerFavori(donnees.chaines(liste, 3, 1).single().id, true)
        donnees.regler("langue", "fr")
        return liste
    }

    /** Favoris et réglages intacts, identifiants redemandés, puis tout repart avec une nouvelle saisie. */
    private suspend fun verifierReprise(liste: Long) {
        assertTrue(donnees.listes().single().aRessaisir)
        assertNull(donnees.acces(liste))
        assertNull(donnees.adresse(donnees.chaines(liste, 0, 1).single().id))
        assertEquals(listOf("Chaîne 4"), donnees.favoris(liste).map { it.nom })
        assertEquals("fr", donnees.reglage("langue"))

        donnees.remplacerAcces(liste, Acces.M3u("adresse-2"))
        assertFalse(donnees.listes().single().aRessaisir)
        donnees.importer(liste, chaines(10))
        assertNotNull(donnees.adresse(donnees.chaines(liste, 0, 1).single().id))
        assertEquals(listOf("Chaîne 4"), donnees.favoris(liste).map { it.nom })
        rouvrir()
        assertEquals("adresse-2", (donnees.acces(liste) as Acces.M3u).adresse)
    }

    @Test
    fun cleSupprimee() =
        runBlocking {
            val liste = preparer()
            oublierCle()
            rouvrir()
            verifierReprise(liste)
        }

    @Test
    fun cleRemplaceeParUneAutre() =
        runBlocking {
            val liste = preparer()
            oublierCle()
            EnveloppeKeystore(alias).proteger(ByteArray(32))
            rouvrir()
            verifierReprise(liste)
        }

    @Test
    fun uneSeuleOuvertureDuCoffrePourMilleLectures() =
        runBlocking {
            var ouvertures = 0
            val vraie = EnveloppeKeystore(alias)
            val comptee =
                object : Enveloppe by vraie {
                    override fun ouvrir(protegee: ByteArray) = vraie.ouvrir(protegee).also { ouvertures++ }
                }
            val liste = preparer()
            rouvrir(comptee)
            repeat(1_000) { assertNotNull(donnees.acces(liste)) }
            assertEquals(1, ouvertures)
        }

    @Test
    fun unePannePassagereNEffaceRien() =
        runBlocking {
            var panne = true
            val vraie = EnveloppeKeystore(alias)
            val fragile =
                object : Enveloppe by vraie {
                    override fun ouvrir(protegee: ByteArray) =
                        if (panne) throw CoffreIndisponible(IllegalStateException()) else vraie.ouvrir(protegee)
                }
            val liste = preparer()
            rouvrir(fragile)
            assertTrue(donnees.listes().single().aRessaisir)
            // Ni un ajout ni un import ne remplacent une clé qui pourrait revenir.
            assertThrows(CoffreIndisponible::class.java) {
                runBlocking { donnees.ajouterListe("Autre", Acces.M3u("adresse-3")) }
            }
            assertThrows(CoffreIndisponible::class.java) { runBlocking { donnees.importer(liste, chaines(5)) } }
            panne = false
            assertFalse(donnees.listes().single().aRessaisir)
            assertEquals("adresse-1", (donnees.acces(liste) as Acces.M3u).adresse)
        }

    @Test
    fun unePanneBrevePendantUnAjoutGardeLaMemeCle() =
        runBlocking {
            var pannes = 2
            val vraie = EnveloppeKeystore(alias)
            val fragile =
                object : Enveloppe by vraie {
                    override fun ouvrir(protegee: ByteArray): ByteArray? {
                        if (pannes-- > 0) throw CoffreIndisponible(IllegalStateException())
                        return vraie.ouvrir(protegee)
                    }
                }
            val liste = preparer()
            rouvrir(fragile)
            donnees.ajouterListe("Autre", Acces.M3u("adresse-3"))
            rouvrir()
            assertEquals("adresse-1", (donnees.acces(liste) as Acces.M3u).adresse)
            assertTrue(donnees.listes().none { it.aRessaisir })
        }

    @Test
    fun uneRessaisieAbandonneUneCleQuiNeSOuvrePlus() =
        runBlocking {
            val vraie = EnveloppeKeystore(alias)
            var ancienne: ByteArray? = null
            val bloquee =
                object : Enveloppe by vraie {
                    override fun ouvrir(protegee: ByteArray): ByteArray? {
                        val bloquee = ancienne ?: protegee.also { ancienne = it }
                        if (bloquee.contentEquals(protegee)) throw CoffreIndisponible(IllegalStateException())
                        return vraie.ouvrir(protegee)
                    }
                }
            val liste = preparer()
            rouvrir(bloquee)
            donnees.remplacerAcces(liste, Acces.M3u("adresse-2"))
            assertEquals("adresse-2", (donnees.acces(liste) as Acces.M3u).adresse)
        }

    @Test
    fun choisirUnFichierNeSacrifiePasLesAutresListes() =
        runBlocking {
            var panne = true
            val vraie = EnveloppeKeystore(alias)
            val fragile =
                object : Enveloppe by vraie {
                    override fun ouvrir(protegee: ByteArray) =
                        if (panne) throw CoffreIndisponible(IllegalStateException()) else vraie.ouvrir(protegee)
                }
            val liste = preparer()
            val fichier = donnees.ajouterListe("Fichier", Acces.Fichier)
            rouvrir(fragile)
            assertThrows(CoffreIndisponible::class.java) {
                runBlocking { donnees.remplacerAcces(fichier, Acces.Fichier) }
            }
            panne = false
            assertEquals("adresse-1", (donnees.acces(liste) as Acces.M3u).adresse)
        }

    @Test
    fun uneEnveloppeAbimeeEstRefuseeSansErreur() {
        val enveloppe = EnveloppeKeystore(alias)
        val protegee = enveloppe.proteger(ByteArray(32))
        assertNotNull(enveloppe.ouvrir(protegee))
        listOf(0, 1, 20, protegee.lastIndex).forEach { i ->
            assertNull(enveloppe.ouvrir(protegee.copyOf().also { it[i] = (it[i] + 1).toByte() }))
        }
        assertNull(enveloppe.ouvrir(ByteArray(0)))
    }
}
