package app.zapea.tv

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.ecrans.CADENAS
import app.zapea.tv.ecrans.ModeFilms
import app.zapea.tv.ecrans.PorteFilms
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger

/** Le code parental dans l'écran des films : rien de ce qui est verrouillé ne se voit ni ne se demande sans lui. */
@RunWith(AndroidJUnit4::class)
class EcranFilmsVerrouTest : EssaiFilms() {
    private val drames = "get_vod_streams&category_id=5"
    private val verrouille get() = phrase(R.string.titre_verrouille)

    private fun choisirLeCode() = runBlocking { services.parental.choisir("0042", null)!! }

    private fun verrouiller(
        liste: Long,
        nom: String,
    ) = runBlocking { assertTrue(donnees.verrouillerCategorie(categorie(liste, nom).id)) }

    private fun visibles(texte: String): Int {
        val noeuds = regle.onAllNodesWithText(texte, substring = true, useUnmergedTree = true)
        return noeuds.fetchSemanticsNodes().size
    }

    @Test
    fun verrouillerUneCategorieMasqueSesTitres() {
        compte()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        // Sans code, il n'y a rien à dire : rien n'est encore protégé.
        regle.onNodeWithTag("protection").assertDoesNotExist()
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("action-verrou").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1").assertIsFocused()
        taper("0042")
        taper("0042")
        attendreGrille(phrase(R.string.groupe_verrouille, "Drames (3)"))
        assertEquals(listOf("$CADENAS Drames (3)"), textes("categorie-choisi"))
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf(verrouille) }
        assertEquals(0, visibles("Film 1") + visibles("Film 2"))

        // Libérer demande le code.
        appuyer(KeyEvent.KEYCODE_MENU)
        regle.cliquer("action-verrou")
        regle.attendre("code-1").assertIsFocused()
        taper("0042")
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf("Film 1") }
    }

    @Test
    fun leCodeVautPourUnSeulTitreEtSOublieEnArrierePlan() {
        val liste = compte()
        choisirLeCode()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        verrouiller(liste, "Drames")
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf(verrouille) }
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille(verrouille)
        vus.clear()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1").assertIsFocused()
        taper("9999")
        attendreMessageCode(phrase(R.string.code_faux, 4))
        assertTrue("$vus", vus.isEmpty())
        taper("0042")
        attendreDit("film-nom", "Film 1")
        attendreDit("film-resume", "Histoire")

        val scenario = regle.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        attendreGrille(verrouille)
        assertEquals(0, visibles("Film 1"))
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreGrille(verrouille)
    }

    @Test
    fun uneSerieVerrouilleeDemandeAussiLeCode() {
        val liste = compte()
        choisirLeCode()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        regle.cliquer("sorte-series")
        attendreGrille("Feuilletons (1)")
        runBlocking { donnees.verrouillerCategorie(categorie(liste, "Feuilletons", Sorte.SERIE).id) }
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf(verrouille) }
        regle.cliquer("titre-choisi")
        regle.attendre("code-1")
        assertFalse("$vus", vus.any { "get_series_info" in it })
        taper("0042")
        attendreDit("film-nom", "Une série")
        regle.attendre("saisons")
    }

    @Test
    fun uneAfficheVerrouilleeNEstPasDemandee() {
        val sortie = ByteArrayOutputStream()
        val image = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888)
        image.compress(Bitmap.CompressFormat.PNG, 100, sortie)
        val demandes = AtomicInteger()
        reponses["/affiche.png"] = {
            demandes.incrementAndGet()
            ReponseEssai(corps = sortie.toByteArray().inputStream())
        }
        appels[drames] = { texte(films(1..1, ",\"stream_icon\":\"http://localhost:${http.port}/affiche.png\"")) }
        val liste = compte()
        choisirLeCode()
        runBlocking { services.films.rafraichir() }
        verrouiller(liste, "Drames")
        ouvrirFilms()
        attendreGrille("Drames (1)")
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf(verrouille) }
        Thread.sleep(1_000)
        regle.waitForIdle()
        assertEquals(0, demandes.get())
        regle.onNodeWithTag("affiche").assertDoesNotExist()

        regle.cliquer("titre-choisi")
        regle.attendre("code-1")
        taper("0042")
        regle.attendre("affiche")
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("grille-films")
        Thread.sleep(1_000)
        regle.waitForIdle()
        regle.onNodeWithTag("affiche").assertDoesNotExist()
        assertEquals(1, demandes.get())
    }

    @Test
    fun lEcranDitCeQueLeCodeSeulNeProtegePas() {
        compte()
        choisirLeCode()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        // Aucun film marqué chez ce fournisseur.
        attendreDit("protection", phrase(R.string.protection_films))
        regle.cliquer("sorte-series")
        attendreDit("protection", phrase(R.string.protection_series))
        attendreGrille("Feuilletons (1)")
        appuyer(KeyEvent.KEYCODE_MENU)
        regle.attendre("actions")
        attendreDit("protection", phrase(R.string.protection_series))
    }

    /** Un seul film marqué ne dit rien des autres. */
    @Test
    fun avecDesFilmsSignalesLEcranDitQueSeulsCeuxLaSontProteges() {
        val signale = "{\"stream_id\":1,\"name\":\"Un\",\"is_adult\":1}"
        appels[drames] = { texte("[$signale,{\"stream_id\":2,\"name\":\"Deux\"}]") }
        compte()
        choisirLeCode()
        ouvrirFilms()
        attendreGrille("Drames (2)")
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf(verrouille) }
        assertEquals(listOf("Deux"), textes("titre"))
        attendreDit("protection", phrase(R.string.protection_films_signales))
    }

    /** Le code tapé pour une catégorie ne doit jamais servir à celle qui prend sa place. */
    @Test
    fun lePanneauSeFermeSiSaCategorieDisparait() {
        val liste = compte()
        choisirLeCode()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        runBlocking {
            donnees.verrouillerCategorie(categorie(liste, "Comédies").id)
            donnees.verrouillerCategorie(categorie(liste, "Drames").id)
        }
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreGrille("Comédies")
        appuyer(KeyEvent.KEYCODE_MENU)
        regle.cliquer("action-verrou")
        regle.attendre("code-1")
        attendreDit("actions-categorie", "Comédies")
        regle.onNodeWithTag("et-chaines").assertDoesNotExist()
        runBlocking { donnees.films.ranger(liste, Sorte.FILM, mapOf("5" to "Drames")) }
        attendreAbsent("saisie-code")
        attendreGrille("Drames")
        assertEquals(2, runBlocking { donnees.nombreVerrous() })
    }

    @Test
    fun lePanneauDitQuUnGroupeEmporteSesChaines() {
        val film = "#EXTINF:-1 group-title=\"G\",F\nhttp://x.invalid/movie/a/b/1.mkv\n"
        reponses["/liste"] = { texte("#EXTM3U\n#EXTINF:-1,Une\nhttp://x.invalid/1\n$film") }
        runBlocking { importateur.ajouter("Liste", Acces.M3u("http://localhost:${http.port}/liste")) }
        ouvrirFilms()
        attendreGrille("G (1)")
        appuyer(KeyEvent.KEYCODE_MENU)
        attendreDit("et-chaines", phrase(R.string.verrou_et_chaines))
    }

    /** « Accueil » ou « Retour » pendant que la base répond : rien ne s'ouvre derrière la personne qui part. */
    @Test
    fun unCodeDonneTropTardNOuvreRien() =
        runBlocking {
            val liste = compte()
            services.films.rafraichir()
            val drames = categorie(liste, "Drames")
            services.films.ouvrir(drames.id).join()
            val accord = choisirLeCode()
            donnees.verrouillerCategorie(drames.id)
            val (un, deux) = donnees.films.page(drames.id, 0, 2)
            val porte = PorteFilms(donnees.films)

            porte.ouvrir(un)
            assertEquals(ModeFilms.CODE, porte.mode)
            // S'arrête à la première lecture de la base, et ne finit qu'après le départ.
            val partie = launch(start = CoroutineStart.UNDISPATCHED) { porte.autoriser(porte.titre!!, accord) }
            porte.revenir()
            partie.join()
            assertEquals(listOf(ModeFilms.GRILLE, null, null), listOf(porte.mode, porte.titre, porte.accord))

            // Un autre titre entre-temps : l'accord n'est pas pour lui.
            porte.ouvrir(un)
            val ancienne = launch(start = CoroutineStart.UNDISPATCHED) { porte.autoriser(porte.titre!!, accord) }
            porte.revenir()
            porte.ouvrir(deux)
            ancienne.join()
            assertEquals(listOf(ModeFilms.CODE, null), listOf(porte.mode, porte.accord))

            // Titre disparu pendant la saisie : retour à la grille, sans accord qui traîne.
            donnees.activer(liste, false)
            porte.autoriser(porte.titre!!, accord)
            assertEquals(listOf(ModeFilms.GRILLE, null), listOf(porte.mode, porte.accord))
        }

    @Test
    fun laRechercheNeMontreAucunTitreDuCatalogue() {
        val liste = compte()
        choisirLeCode()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        verrouiller(liste, "Drames")
        regle.cliquer("fermer")
        regle.cliquer("chercher")
        saisir("recherche", "Film")
        attendreDit("recherche-etat", phrase(R.string.recherche_vide, "Film"))
        assertEquals(0, visibles("Film 1"))
    }

    @Test
    fun unCompteChangeFaitRevoirLesVerrous() {
        val liste = compte()
        val accord = choisirLeCode()
        runBlocking { services.films.rafraichir() }
        verrouiller(liste, "Drames")
        val autre = Acces.Xtream("localhost:${http.port}", "autre", "code")
        assertTrue(runBlocking { misesAJour.ressaisir(liste, autre, accord = accord) })
        ouvrirFilms()
        attendreDit("verrous-a-revoir", phrase(R.string.verrous_a_revoir))
        attendreGrille(phrase(R.string.groupe_verrouille, "Drames (3)"))
        regle.cliquer("fermer")

        // Il ne se tait qu'avec le code.
        regle.allerAuxReglages()
        regle.cliquer("parental")
        regle.attendre("code-1")
        taper("0042")
        regle.attendre("verrous-a-revoir").assertTextContains(phrase(R.string.verrous_a_revoir))
        regle.cliquer("verrous-revus")
        attendreAbsent("verrous-a-revoir")
        assertFalse(runBlocking { donnees.verrousARevoir() })
    }
}
