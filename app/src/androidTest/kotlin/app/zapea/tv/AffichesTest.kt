package app.zapea.tv

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Titre
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.listes.Affiches
import app.zapea.tv.listes.HAUTEUR_AFFICHE
import app.zapea.tv.listes.reduire
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class AffichesTest : EssaiListes() {
    private val affiche get() = "http://localhost:${http.port}/affiche.jpg"
    private val locale get() = Acces.M3u("http://localhost:${http.port}/liste")

    private fun jpg(): ByteArray {
        val sortie = ByteArrayOutputStream()
        val image = Bitmap.createBitmap(1_000, 1_500, Bitmap.Config.ARGB_8888)
        image.compress(Bitmap.CompressFormat.JPEG, 80, sortie)
        return sortie.toByteArray()
    }

    private fun servir() {
        val octets = jpg()
        reponses["/affiche.jpg"] = { ReponseEssai(corps = octets.inputStream()) }
    }

    private suspend fun titre(
        acces: Acces,
        adresse: String? = affiche,
    ): Titre {
        val liste = donnees.ajouterListe("Liste", acces)
        donnees.importer(liste, chaines(1))
        donnees.films.remplacerM3u(liste, listOf(TitreImporte("m:|Un", "Un", affiche = adresse, groupe = "G")), 0)
        val groupe = donnees.films.categories(liste, Sorte.FILM).single()
        return donnees.films.page(groupe.id, 0, 1).single()
    }

    @Test
    fun uneAfficheEstReduiteEtGardeeEnMemoire() =
        runBlocking {
            servir()
            val titre = titre(locale)
            val affiches = Affiches(donnees)
            val image = affiches.charger(titre)!!
            assertEquals(240 to 360, image.width to image.height)
            assertEquals(Bitmap.Config.RGB_565, image.config)
            assertNotNull(affiches.charger(titre))
            assertEquals(1, http.demandes)
            assertNull(affiches.charger(titre(locale, adresse = null)))
        }

    @Test
    fun unTitreVerrouilleNeDemandePasSonAffiche() =
        runBlocking {
            servir()
            val titre = titre(locale)
            val accord = Parental(donnees).choisir("1234", null)!!
            val groupe = donnees.films.categories(titre.liste, Sorte.FILM).single()
            donnees.verrouillerCategorie(groupe.id)
            val affiches = Affiches(donnees)
            assertNull(affiches.charger(titre))
            assertEquals(0, http.demandes)
            assertNotNull(affiches.charger(titre, accord))
            // Gardée en mémoire, elle ne ressort pas une fois l'accord oublié.
            assertNull(affiches.charger(titre))
        }

    /** Celle d'une fiche se voit sur les deux tiers de l'écran : elle est relue, plus nette, et suit la même règle. */
    @Test
    fun laGrandeAfficheDUneFicheEstPlusNette() =
        runBlocking {
            servir()
            val titre = titre(locale)
            val affiches = Affiches(donnees)
            assertNull("rien n'est encore en mémoire", affiches.gardee(titre))
            assertEquals(0, http.demandes)
            assertEquals(360, affiches.charger(titre)!!.height)
            assertEquals(360, affiches.gardee(titre)!!.height)
            assertEquals(480 to 720, affiches.charger(titre, grande = true)!!.let { it.width to it.height })
            assertEquals(720, affiches.gardee(titre)!!.height)
            assertEquals(2, http.demandes)

            Parental(donnees).choisir("1234", null)
            val groupe = donnees.films.categories(titre.liste, Sorte.FILM).single()
            donnees.verrouillerCategorie(groupe.id)
            assertNull(affiches.gardee(titre))
            assertNull(affiches.charger(titre, grande = true))
        }

    /** Ouvrir une image piégée peut coûter des dizaines de mégaoctets : jamais deux ensemble. */
    @Test
    fun lesGrandesImagesSOuvrentUneParUne() {
        val sortie = ByteArrayOutputStream()
        val grande = Bitmap.createBitmap(1_500, 2_000, Bitmap.Config.RGB_565)
        grande.compress(Bitmap.CompressFormat.PNG, 100, sortie)
        val octets = sortie.toByteArray()
        val ouvertes = AtomicInteger()
        val plusHaut = AtomicInteger()
        val fils =
            List(3) {
                thread {
                    reduire(octets, HAUTEUR_AFFICHE, Bitmap.Config.RGB_565) {
                        val nombre = ouvertes.incrementAndGet()
                        plusHaut.updateAndGet { avant -> maxOf(avant, nombre) }
                        Thread.sleep(100)
                        ouvertes.decrementAndGet()
                        null
                    }
                }
            }
        fils.forEach { it.join() }
        assertEquals(1, plusHaut.get())
    }

    /** Une adresse d'internet écrite en chiffres : aucun nom à résoudre, donc aucun réseau nécessaire. */
    @Test
    fun uneListeDInternetNeFaitPasAppelerLaMaison() =
        runBlocking {
            servir()
            listOf(Acces.M3u("http://203.0.113.5/liste"), Acces.Fichier).forEach { acces ->
                assertNull(Affiches(donnees).charger(titre(acces)))
            }
            assertEquals(0, http.demandes)
        }
}
