package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Sorte
import app.zapea.tv.donnees.Titre
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val CALME_MS = 1_000L

/** Favoris de films, de la fiche à l'accueil, et ce qu'il faut pour rouvrir un titre que le catalogue ne garde plus. */
@RunWith(AndroidJUnit4::class)
class EcranFavorisFilmsTest : EssaiLecture() {
    private val verrouille get() = phrase(R.string.titre_verrouille)
    private val rayon get() = phrase(R.string.groupe_favoris)

    /** « Film 1 », favori, avec son catalogue déjà lu. */
    private fun poserFavori(liste: Long): Titre =
        charger(liste).also { film -> runBlocking { assertTrue(donnees.favoris.poser(film)) } }

    /** Comme au-delà de 50 000 titres : la catégorie reste, mais vide. */
    private fun purger() = executer("DELETE FROM titre")

    private fun demandes(quoi: String) = vus.toList().filter { quoi in it }

    /** Sur la carte du seul titre de la rangée. */
    private fun allerAuFavori() {
        ouvrirAccueil()
        regle.attendre("carte-film-choisie")
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("accueil-films")
    }

    /** Verrouillé, et parti du catalogue : rien ne doit être demandé au fournisseur sans le code. */
    @Test
    fun leCodeEstDemandeAvantTouteDemandeAuFournisseur() {
        val liste = compte()
        poserFavori(liste)
        choisirLeCode()
        verrouiller(liste, "Drames")
        purger()
        allerAuFavori()
        attendreDit("accueil-films", verrouille)
        assertFalse(toutLu(), "Film 1" in toutLu())
        vus.clear()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1").assertIsFocused()
        Thread.sleep(CALME_MS)
        regle.waitForIdle()
        assertTrue("$vus", vus.isEmpty())
        taper("9999")
        attendreMessageCode(phrase(R.string.code_faux, 4))
        assertTrue("$vus", vus.isEmpty())

        taper("0042")
        attendreDit("film-nom", "Film 1")
        assertEquals(DRAMES, vus.first())
        // Le code vaut pour cette fiche seulement ; Retour ramène à la même carte.
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("accueil-films")
        attendreDit("accueil-films", verrouille)
    }

    @Test
    fun unFavoriPartiDuCatalogueSOuvreEncore() {
        poserFavori(compte())
        purger()
        allerAuFavori()
        attendreDit("titre-films", phrase(R.string.vos_films))
        attendreDit("accueil-films", "Film 1")
        vus.clear()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-nom", "Film 1")
        attendreDit("film-resume", "Histoire")
        assertEquals(listOf(DRAMES), demandes("get_vod_streams"))
        attendreChoisi("film-lire")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("film-lire")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("accueil-films")
    }

    /** Juste après une restauration : ni titre, ni catégorie. */
    @Test
    fun sansAucuneCategorieConnueLaListeEstLueDAbord() {
        val liste = compte()
        poserFavori(liste)
        listOf("titre", "repertoire", "categorie", "catalogue").forEach { executer("DELETE FROM $it") }
        allerAuFavori()
        vus.clear()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-nom", "Film 1")
        assertEquals("get_vod_categories", vus.first())
        assertEquals(listOf(DRAMES), demandes("get_vod_streams"))
    }

    @Test
    fun unTitreQueLeFournisseurNAPlusLeDit() {
        poserFavori(compte())
        purger()
        appels[DRAMES] = { texte(films(2..3)) }
        allerAuFavori()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-absent", phrase(R.string.film_absent))
        // La grille prend la suite : une fiche ouverte de là y ramène, et non à l'accueil.
        attendreGrille(rayon)
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreGrille("Drames (2)")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 2")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-nom", "Film 2")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreGrille("Film 2")
        regle.onNodeWithTag("film-absent").assertDoesNotExist()
    }

    @Test
    fun laFichePoseEtRetireUnFavori() {
        charger(compte())
        ouvrirFiche()
        attendreDit("film-favori", phrase(R.string.favori_ajouter))
        regle.controlerLesNoms("fiche avec favori")
        regle.versLa("film-favori") { appuyer(it) }
        // Le nom du rond choisi paraît au-dessus de lui.
        attendreDit("rond-nom", phrase(R.string.favori_ajouter))
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-favori", phrase(R.string.favori_retirer))
        attendreChoisi("film-favori")
        appuyer(KeyEvent.KEYCODE_BACK)

        // Le rayon arrive en tête, sans déplacer ce que l'on regardait.
        attendreGrille("Film 1")
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        attendreGrille("Drames (3)")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreGrille("$rayon (1)")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 1")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-favori", phrase(R.string.favori_retirer))
        regle.versLa("film-favori") { appuyer(it) }
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-favori", phrase(R.string.favori_ajouter))
        appuyer(KeyEvent.KEYCODE_BACK)
        // Plus aucun favori : le rayon s'en va, et la sélection revient aux catégories.
        attendreGrille("Drames (3)")
        assertEquals(0, runBlocking { donnees.favoris.nombre() })
    }

    @Test
    fun leRayonFavorisNeDemandeRienEtNeSeVerrouillePas() {
        poserFavori(compte())
        ouvrirFilms()
        attendreGrille("$rayon (1)")
        vus.clear()
        appuyer(KeyEvent.KEYCODE_MENU)
        Thread.sleep(CALME_MS)
        regle.waitForIdle()
        regle.onNodeWithTag("actions").assertDoesNotExist()
        regle.onNodeWithTag("ligne-options").assertDoesNotExist()
        assertTrue("$vus", vus.isEmpty())
        // Les séries n'ont aucun favori : leur rayon n'existe pas.
        regle.cliquer("sorte-series")
        attendreGrille("Feuilletons")
        assertFalse(rayon in toutLu())
    }

    /** Ce rayon n'est pas une catégorie de la base : sa place se garde pourtant comme les autres. */
    @Test
    fun leRayonFavorisSeRetrouveApresUneFermetureParAndroid() {
        poserFavori(compte())
        ouvrirFilms()
        attendreGrille("$rayon (1)")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 1")
        revenirApresFermetureParAndroid()
        attendreGrille("$rayon (1)")
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf("Film 1") }
    }

    @Test
    fun unAppuiLongSurUneAfficheOuvreSesActions() {
        charger(compte())
        ouvrirFilms()
        attendreGrille("Drames (3)")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 1")
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("actions-titre", "Film 1")
        // La touche encore maintenue n'a rien choisi.
        attendreChoisi("action-favori")
        assertEquals(0, runBlocking { donnees.favoris.nombre() })
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreGrille("Film 1")
        assertEquals(1, runBlocking { donnees.favoris.nombre() })

        appuyer(KeyEvent.KEYCODE_MENU)
        attendreDit("action-favori", phrase(R.string.favori_retirer))
        attendreChoisi("action-favori")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("action-fiche")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-nom", "Film 1")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreGrille("Film 1")
    }

    /** Verrouillée, une affiche n'a pas d'actions : son panneau dirait le nom. */
    @Test
    fun unVerrouFermeLePanneauDUnTitreEtNEnOuvrePas() {
        val liste = compte()
        charger(liste)
        choisirLeCode()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 1")
        appuyer(KeyEvent.KEYCODE_MENU)
        attendreDit("actions-titre", "Film 1")
        verrouiller(liste, "Drames")
        attendreAbsent("actions-titre")
        attendreGrille(verrouille)
        appuyer(KeyEvent.KEYCODE_MENU)
        regle.waitForIdle()
        regle.onNodeWithTag("actions-titre").assertDoesNotExist()
        // Maintenue puis relâchée, la touche ouvre comme un appui court : le code.
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1")
        assertFalse("Film 1" in toutLu())
    }

    @Test
    fun unFavoriVerrouilleNeDitRien() {
        val liste = compte()
        poserFavori(liste)
        choisirLeCode()
        verrouiller(liste, "Drames")
        ouvrirAccueil()
        regle.waitUntil(20_000) { textes("carte-film-choisie") == listOf(verrouille) }
        assertFalse(toutLu(), "Film 1" in toutLu())
        ouvrirFilms()
        attendreGrille("$rayon (1)")
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf(verrouille) }
        assertFalse(toutLu(), "Film 1" in toutLu())
        // Une série favorite n'est pas touchée par le verrou d'une catégorie de films.
        val serie = charger(liste, "Feuilletons", Sorte.SERIE)
        runBlocking { donnees.favoris.poser(serie) }
        regle.cliquer("sorte-series")
        attendreGrille("$rayon (1)")
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf("Une série") }
    }

    /** Parti pendant la recherche de son titre : rien ne s'ouvre derrière une autre application, ni au retour. */
    @Test
    fun rienNeSOuvreDerriereUneAutreApplicationDepuisUnFavori() {
        poserFavori(compte())
        purger()
        appels[DRAMES] = { ReponseEssai(corps = Lent()) }
        allerAuFavori()
        vus.clear()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-recharge", phrase(R.string.film_recharge))
        val scenario = regle.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        val enCours = services.films.enCours
        repeat(100) { if (enCours.value.isNotEmpty()) Thread.sleep(50) }
        assertTrue(enCours.value.isEmpty())
        appels[DRAMES] = { texte(films(1..3)) }
        val avant = vus.size
        Thread.sleep(CALME_MS)
        assertEquals("$vus", avant, vus.size)
        scenario.moveToState(Lifecycle.State.RESUMED)
        attendreChoisi("accueil-films")
        assertEquals(emptyList<String>(), lecteur.ouvertes)
    }

    @Test
    fun laSourisSuffit() {
        appels["get_vod_categories"] = { texte(categories("5" to "Drames")) }
        charger(compte())
        ouvrirFilms()
        attendreGrille("Drames (3)")
        regle.souris("titre-choisi")
        attendreDit("film-nom", "Film 1")
        regle.souris("film-favori")
        attendreDit("film-favori", phrase(R.string.favori_retirer))
        regle.souris("fermer")
        attendreGrille("Film 1")
        regle.souris("categorie")
        attendreGrille("$rayon (1)")
        regle.souris("fermer")
        regle.attendre("accueil")
        regle.souris("carte-film-choisie")
        attendreDit("film-nom", "Film 1")
        regle.souris("fermer")
        regle.attendre("accueil")
    }
}
