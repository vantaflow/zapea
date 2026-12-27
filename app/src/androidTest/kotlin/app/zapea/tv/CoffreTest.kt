package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.Enveloppe
import app.zapea.tv.donnees.EnveloppeKeystore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
                    override fun ouvrir(protegee: ByteArray) = if (panne) null else vraie.ouvrir(protegee)
                }
            val liste = preparer()
            rouvrir(fragile)
            assertTrue(donnees.listes().single().aRessaisir)
            panne = false
            assertFalse(donnees.listes().single().aRessaisir)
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
