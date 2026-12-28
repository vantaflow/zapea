package app.zapea.tv

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.listes.Logos
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class LogosTest : EssaiListes() {
    private fun png(
        largeur: Int,
        hauteur: Int,
    ): ByteArray {
        val sortie = ByteArrayOutputStream()
        val image = Bitmap.createBitmap(largeur, hauteur, Bitmap.Config.ARGB_8888)
        image.compress(Bitmap.CompressFormat.PNG, 100, sortie)
        return sortie.toByteArray()
    }

    private suspend fun chaine(
        acces: Acces,
        logo: String?,
    ): Chaine {
        val liste = donnees.ajouterListe("Liste", acces)
        val importee = ChaineImportee("Une", "", "m:|Une", "r", "a", logo = logo)
        donnees.importer(liste, sequenceOf(importee)) { InfosListe() }
        return donnees.chaines(liste, 0, 1).single()
    }

    private val logo get() = "http://localhost:${http.port}/logo.png"
    private val locale get() = Acces.M3u("http://localhost:${http.port}/liste")

    @Test
    fun unLogoEstReduitPuisGardeEnMemoire() =
        runBlocking {
            var demandes = 0
            val octets = png(1_000, 500)
            reponses["/logo.png"] = { ReponseEssai(corps = octets.inputStream()).also { demandes++ } }
            val chaine = chaine(locale, logo)
            val logos = Logos(donnees)
            val image = logos.charger(chaine)!!
            assertEquals(96 to 48, image.width to image.height)
            assertNotNull(logos.charger(chaine))
            assertEquals(1, demandes)
        }

    @Test
    fun uneImageDemesureeOuFausseEstRefuseeEtPasRedemandee() =
        runBlocking {
            listOf(png(5_000, 10), "pas une image".toByteArray(), ByteArray(3_000_000)).forEach { octets ->
                var demandes = 0
                reponses["/logo.png"] = { ReponseEssai(corps = octets.inputStream()).also { demandes++ } }
                val chaine = chaine(locale, logo)
                val logos = Logos(donnees)
                assertNull(logos.charger(chaine))
                assertNull(logos.charger(chaine))
                assertEquals(1, demandes)
            }
            assertNull(Logos(donnees).charger(chaine(locale, null)))
        }

    /** Une adresse d'internet écrite en chiffres : aucun nom à résoudre, donc aucun réseau nécessaire. */
    @Test
    fun uneListeDInternetNeFaitPasAppelerLaMaison() =
        runBlocking {
            // Un fichier peut venir de n'importe qui : même règle.
            listOf(Acces.M3u("http://203.0.113.5/liste"), Acces.Fichier).forEach { acces ->
                assertNull(Logos(donnees).charger(chaine(acces, logo)))
            }
            assertEquals(0, http.demandes)
        }
}
