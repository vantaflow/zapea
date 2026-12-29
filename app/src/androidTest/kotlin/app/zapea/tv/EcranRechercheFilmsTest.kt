package app.zapea.tv

import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.lecture.Usage
import app.zapea.coeur.listes.Sorte
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.listes.Marche
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.text.DateFormat
import java.util.Date

private const val COMEDIES = "get_vod_streams&category_id=6"

/** Films et séries dans la recherche : ce qu'elle trouve, ce qu'elle tait, et la préparation du catalogue entier. */
@RunWith(AndroidJUnit4::class)
class EcranRechercheFilmsTest : EssaiLecture() {
    private fun ouvrirRecherche() {
        commencer()
        regle.attendre("chercher").performClick()
        regle.attendre("ecran-recherche")
    }

    private fun ecrire(texte: String) {
        regle.attendre("recherche").performClick()
        regle.attendre("recherche-saisie").performTextInput(texte)
        regle.waitForIdle()
    }

    private fun attendreTitre(
        rang: Int,
        nom: String,
    ) = attendreDit("titre-$rang", nom)

    /** L'écran dit où en est la préparation, et son seul bouton ce que l'on peut faire. */
    private fun attendreBande(
        etat: String,
        bouton: Int,
        nom: String = "index-preparer",
    ) {
        attendreDit("index-etat", etat)
        attendreDit(nom, phrase(bouton))
    }

    private fun allume(): Boolean {
        val fenetre = regle.activity.window
        return fenetre.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
    }

    @Test
    fun sansPreparationLaLimiteEstDite() {
        charger(compte())
        ouvrirRecherche()
        attendreBande(phrase(R.string.index_limite, 1, 3), R.string.index_preparer)
        ecrire("film")
        attendreTitre(0, "Film 1")
        attendreDit("titre-0", phrase(R.string.avec_point, phrase(R.string.un_film), "Drames"))
        // « Comédies » n'a jamais été ouverte : ses films ne se trouvent pas, et rien ne l'a demandée.
        regle.onNodeWithTag("titre-3").assertDoesNotExist()
        assertFalse("$vus", COMEDIES in vus)
        regle.controlerLesNoms("recherche avec films")
    }

    @Test
    fun uneListeM3uNARienAPreparer() {
        ajouter("Une", "Filmothèque/Info/1")
        ouvrirRecherche()
        ecrire("film")
        regle.attendre("trouvee-0").assertTextContains("Filmothèque", substring = true)
        regle.onNodeWithTag("index-bande").assertDoesNotExist()
    }

    /** Une chaîne et des films à la fois : tout s'atteint aux flèches, sur une télé comme sur un petit écran. */
    @Test
    fun chainesFilmsEtSeriesSontCoteACote() {
        ajouter("Une", "Film Plus/Info/1", "Autre/Info/2")
        val liste = compte()
        charger(liste)
        appels["get_series&category_id=5"] = { texte("[{\"series_id\":7,\"name\":\"Film noir\"}]") }
        charger(liste, "Feuilletons", Sorte.SERIE)
        ouvrirRecherche()
        ecrire("film")
        attendreTitre(0, "Film 1")
        // La série vient tout de suite après le premier film, et non après tous les autres.
        attendreTitre(1, "Film noir")
        attendreDit("titre-1", phrase(R.string.avec_point, phrase(R.string.une_serie), "Feuilletons"))
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("trouvee-0")
        regle.versLa("titre-1") { appuyer(it) }
        regle.versLa("index-preparer") { appuyer(it) }
        regle.versLa("trouvee-0") { appuyer(it) }
        regle.verifierCadre()
    }

    @Test
    fun unResultatOuvreSaFicheEtLeRetourRetrouveLeTexte() {
        charger(compte())
        ouvrirRecherche()
        ecrire("film")
        attendreTitre(1, "Film 2")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("titre-0")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("titre-1")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-nom", "Film 2")
        attendreChoisi("film-lire")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreDit("film-nom", "Film 2")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreTitre(1, "Film 2")
        attendreChoisi("titre-1")
        attendreDit("recherche", "film")

        // Par le menu, la recherche recommence de rien.
        regle.attendre("ouvrir-chaines").performClick()
        regle.attendre("chaines")
        regle.attendre("chercher").performClick()
        attendreDit("recherche-etat", phrase(R.string.recherche_courte))
        attendreChoisi("recherche")
        regle.onNodeWithTag("titre-0").assertDoesNotExist()
    }

    /** Ouverte par-dessus une chaîne, elle laisse la connexion au film ; au retour, la chaîne ne repart pas. */
    @Test
    fun deLaVideoAUnFilmPuisALaRecherche() {
        charger(compte())
        ouvrirAccueil()
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        appuyer(KeyEvent.KEYCODE_SEARCH)
        ecrire("film 1")
        attendreTitre(0, "Film 1")
        regle.attendre("titre-0").performClick()
        attendreDit("film-nom", "Film 1")
        assertFalse(lecteur.ouvert)
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreTitre(0, "Film 1")
        Thread.sleep(1_000)
        attendreOuvertures(1)
        assertFalse(lecteur.ouvert)
    }

    @Test
    fun unTitreDontLaCategorieEstPartieSOuvre() {
        charger(compte())
        executer("DELETE FROM titre")
        ouvrirRecherche()
        ecrire("film 3")
        attendreTitre(0, "Film 3")
        vus.clear()
        regle.attendre("titre-0").performClick()
        attendreDit("film-nom", "Film 3")
        assertEquals(DRAMES, vus.first())
        assertEquals(1, vus.toList().count { it == DRAMES })
    }

    /** Parti pendant que sa catégorie se recharge : rien ne s'ouvre derrière, et la recherche est là au retour. */
    @Test
    fun rienNeSOuvreDerriereUneAutreApplicationDepuisLaRecherche() {
        charger(compte())
        executer("DELETE FROM titre")
        appels[DRAMES] = { ReponseEssai(corps = Lent()) }
        ouvrirRecherche()
        ecrire("film 1")
        attendreTitre(0, "Film 1")
        regle.attendre("titre-0").performClick()
        attendreDit("film-recharge", phrase(R.string.film_recharge))
        val scenario = regle.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        appels[DRAMES] = { texte(films(1..3)) }
        val avant = vus.size
        Thread.sleep(1_000)
        assertEquals("$vus", avant, vus.size)
        scenario.moveToState(Lifecycle.State.RESUMED)
        attendreTitre(0, "Film 1")
        regle.onNodeWithTag("ecran-fiche").assertDoesNotExist()
        assertEquals(emptyList<String>(), lecteur.ouvertes)
    }

    /** Tout ce que l'écran écrit ou dit, sauf ce qui a été tapé et l'heure. */
    private fun ditPour(cherche: String): List<String> {
        ouvrirRecherche()
        ecrire(cherche)
        attendreDit("recherche-etat", phrase(R.string.recherche_vide, cherche))
        val heure = Regex("\\d{1,2}:\\d{2}")
        val tape = Regex("\\b$cherche\\b")
        return toutLu().replace(tape, "…").lines().filterNot { heure.containsMatchIn(it) }
    }

    @Test
    fun unTitreVerrouilleNeLaisseAucuneTrace() {
        val liste = compte()
        val film = charger(liste)
        runBlocking { donnees.favoris.poser(film) }
        choisirLeCode()
        verrouiller(liste, "Drames")
        val absent = ditPour("introuvable")
        for (cherche in listOf("fi", "film", "film 1")) assertEquals(cherche, absent, ditPour(cherche))
        assertTrue("$absent", phrase(R.string.recherche_verrous) in absent.joinToString())
    }

    @Test
    fun unVerrouPosePendantLaRechercheRetireLeTitre() {
        val liste = compte()
        charger(liste)
        choisirLeCode()
        ouvrirRecherche()
        ecrire("film")
        attendreTitre(0, "Film 1")
        verrouiller(liste, "Drames")
        attendreDit("recherche-etat", phrase(R.string.recherche_vide, "film"))
        regle.onNodeWithTag("titre-0").assertDoesNotExist()
    }

    @Test
    fun androidNeGardePasLeTexteCherche() {
        compte()
        ouvrirRecherche()
        ecrire("motsecret")
        attendreDit("recherche-etat", phrase(R.string.recherche_vide, "motsecret"))
        revenirApresFermetureParAndroid()
        attendreDit("recherche-etat", phrase(R.string.recherche_courte))
        assertFalse("motsecret" in toutLu())
        verifierAucuneTrace(contexte, "motsecret")
        assertFalse("motsecret" in journal.lire())
    }

    /** Du premier clic à la recherche complète : le coût, la place, l'avancement, le réseau, une vidéo, un arrêt. */
    @Test
    fun chaqueEtatDeLaPreparationSeDit() {
        val liste = compte()
        charger(liste)
        ouvrirRecherche()
        attendreBande(phrase(R.string.index_limite, 1, 3), R.string.index_preparer)
        regle.versLa("index-preparer") { appuyer(it) }
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("index-avant", phrase(R.string.index_avant))
        attendreChoisi("index-commencer")
        regle.cliquer("index-annuler")
        attendreChoisi("index-preparer")
        assertFalse("$vus", COMEDIES in vus)

        placeLibre = 299_000_000
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreChoisi("index-commencer")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreBande(phrase(R.string.index_place), R.string.reessayer)
        attendreChoisi("index-preparer")

        placeLibre = 1_000_000_000
        val normale = appels.getValue(COMEDIES)
        appels[COMEDIES] = { ReponseEssai(corps = Lent()) }
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreBande(phrase(R.string.index_avance, 2, 3), R.string.suite_arreter, "index-arreter")
        attendreChoisi("index-arreter")
        regle.waitUntil(20_000) { allume() }

        reseau.value = false
        attendreDit("index-etat", phrase(R.string.index_attente, 2, 3))
        reseau.value = true
        attendreDit("index-etat", phrase(R.string.index_avance, 2, 3))
        val finie = CompletableDeferred<Unit>()
        val gardien = services.gardien
        CoroutineScope(Dispatchers.Default).launch { gardien.tenir(liste, Usage.LECTURE, { }, { }) { finie.await() } }
        attendreDit("index-etat", phrase(R.string.index_pause, 2, 3))
        finie.complete(Unit)
        attendreDit("index-etat", phrase(R.string.index_avance, 2, 3))

        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreBande(phrase(R.string.index_avance, 2, 3), R.string.index_reprendre)
        attendreChoisi("index-preparer")
        regle.waitUntil(20_000) { !allume() }
        appels[COMEDIES] = normale
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        val langue = regle.activity.resources.configuration.locales[0]
        val jour = DateFormat.getDateInstance(DateFormat.SHORT, langue).format(Date())
        attendreBande(phrase(R.string.index_complete, jour, "6"), R.string.mettre_a_jour)

        // Un refus arrête la mise à jour ; tout reste cherchable, et la raison est dite.
        appels[DRAMES] = { ReponseEssai("403 Forbidden") }
        regle.cliquer("index-preparer")
        attendreDit("index-etat", phrase(R.string.echec_refuse))
        attendreDit("index-preparer", phrase(R.string.mettre_a_jour))
    }

    /** Derrière une autre application, plus aucune demande ne part ; de retour, elle reprend seule. */
    @Test
    fun laPreparationSArreteDerriereUneAutreApplication() {
        charger(compte())
        val normale = appels.getValue(COMEDIES)
        appels[COMEDIES] = { ReponseEssai(corps = Lent()) }
        ouvrirRecherche()
        regle.cliquer("index-preparer")
        regle.cliquer("index-commencer")
        attendreDit("index-etat", phrase(R.string.index_avance, 2, 3))
        regle.waitUntil(20_000) { COMEDIES in vus }

        val scenario = regle.activityRule.scenario
        val etat = services.indexeur.etat
        scenario.moveToState(Lifecycle.State.CREATED)
        repeat(100) { if (etat.value.marche != Marche.EN_PAUSE) Thread.sleep(50) }
        assertEquals(Marche.EN_PAUSE, etat.value.marche)
        appels[COMEDIES] = normale
        val avant = vus.size
        Thread.sleep(2_000)
        assertEquals("$vus", avant, vus.size)
        scenario.moveToState(Lifecycle.State.RESUMED)
        attendreDit("index-preparer", phrase(R.string.mettre_a_jour))
    }

    @Test
    fun uneCategorieIllisibleSeDit() {
        appels[COMEDIES] = { ReponseEssai("500 Panne") }
        compte()
        runBlocking { services.films.rafraichir() }
        ouvrirRecherche()
        regle.cliquer("index-preparer")
        regle.cliquer("index-commencer")
        attendreBande(phrase(R.string.index_sauf, 1), R.string.reessayer)
        // Ce qui a été lu se cherche déjà, sans avoir jamais été ouvert.
        ecrire("serie")
        attendreTitre(0, "Une série")
    }

    @Test
    fun laSourisSuffit() {
        charger(compte())
        ouvrirRecherche()
        regle.souris("index-preparer")
        regle.souris("index-annuler")
        ecrire("film")
        attendreTitre(0, "Film 1")
        regle.souris("titre-0")
        attendreDit("film-nom", "Film 1")
        regle.souris("fermer")
        attendreTitre(0, "Film 1")
        regle.souris("fermer")
        regle.attendre("accueil")
    }
}
