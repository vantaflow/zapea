package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.Parental
import app.zapea.tv.ecrans.EtatFilms
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EcranFilmsTest : EssaiFilms() {
    @Test
    fun lesFlechesVontDesCategoriesAuxAffichesPuisALaFiche() {
        compte()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        regle.attendre("grille-films").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 1")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 2")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-nom", "Film 2")
        attendreDit("film-resume", "Histoire")
        attendreDit("film-infos", phrase(R.string.duree_heures, 1, 30))
        regle.attendre("film-lire").assertIsFocused()
        regle.verifierCadre()
        regle.controlerLesNoms("fiche")

        // La sélection est retrouvée, puis les catégories.
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreGrille("Film 2")
        regle.attendre("grille-films").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT, fois = 2)
        attendreGrille("Drames (3)")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreGrille("Comédies (2)")
        appuyer(KeyEvent.KEYCODE_DPAD_UP, fois = 2)
        regle.waitUntil(20_000) { runCatching { regle.onNodeWithTag("grille-films").assertIsFocused() }.isFailure }
    }

    @Test
    fun laSourisSuffit() {
        compte()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        regle.souris("categorie")
        attendreGrille("Comédies (2)")
        regle.souris("titre-choisi")
        attendreDit("film-nom", "Film 11")
        regle.souris("fermer")
        attendreGrille("Film 11")
        regle.souris("categorie-choisi")
        regle.souris("ligne-options")
        regle.attendre("action-verrou")
        regle.souris("action-annuler")
        regle.souris("sorte-series")
        attendreGrille("Feuilletons (1)")
        regle.souris("titre-choisi")
        regle.souris("saison-choisi")
        regle.souris("fermer")
        attendreGrille("Une série")
        regle.souris("fermer")
        regle.attendre("accueil")
    }

    /** Une catégorie seulement traversée n'est pas demandée : le fournisseur ne voit que ce qui est ouvert. */
    @Test
    fun rienNEstDemandeSansEtreOuvert() {
        appels["get_vod_categories"] = { texte(categories(*Array(6) { "${it + 10}" to "Groupe $it" })) }
        appels["get_vod_streams&category_id=15"] = { texte(films(1..2)) }
        compte()
        ouvrirFilms()
        attendreGrille("Groupe 0")
        appuyer(KeyEvent.KEYCODE_PAGE_DOWN)
        attendreGrille("Groupe 5 (2)")
        val titres = vus.filter { "get_vod_streams" in it }
        assertTrue("$titres", "get_vod_streams&category_id=15" in titres && titres.size <= 2)
    }

    private fun verifierSaisons(noms: List<String>) {
        val (saison1, saison2) = listOf(1, 2).map { phrase(R.string.saison, it) }
        attendreDit("saisons", saison1)
        regle.waitUntil(20_000) { runCatching { regle.onNodeWithTag("saisons").assertIsFocused() }.isSuccess }
        assertEquals(listOf(saison2, phrase(R.string.saison_speciale)), textes("saison"))
        assertEquals(noms.take(1), textes("episode-choisi"))
        assertEquals(noms.drop(1).take(1), textes("episode"))
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreDit("saisons", noms[1])
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreDit("saisons", saison2)
        assertEquals(noms.drop(2), textes("episode-choisi"))
        regle.controlerLesNoms("saisons")
    }

    @Test
    fun saisonsEtEpisodesSontDansLOrdre() {
        compte()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        regle.cliquer("sorte-series")
        attendreGrille("Feuilletons (1)")
        regle.cliquer("titre-choisi")
        verifierSaisons(listOf("1. E11", "2. E12", "1. E21"))
    }

    @Test
    fun uneSerieDUneListeM3uSOuvrePareil() {
        val s = "http://x.invalid/series/moi/code"
        val episodes = listOf("S02E01 C", "S00E01 D", "S01E02 B", "S01E01 A")
        val entrees = episodes.mapIndexed { i, nom -> "#EXTINF:-1 group-title=\"Séries\",Ma série $nom\n$s/$i.mkv\n" }
        reponses["/liste"] = { texte("#EXTM3U\n#EXTINF:-1,Une\nhttp://x.invalid/1\n" + entrees.joinToString("")) }
        runBlocking { importateur.ajouter("Liste", Acces.M3u("http://localhost:${http.port}/liste")) }
        ouvrirFilms()
        attendreDit("sorte-vide", phrase(R.string.films_aucun))
        regle.cliquer("sorte-series")
        attendreGrille("Séries (1)")
        regle.cliquer("titre-choisi")
        attendreDit("film-nom", "Ma série")
        verifierSaisons(listOf("1. A", "2. B", "1. C"))
    }

    @Test
    fun laPlaceSeRetrouveApresUneFermetureParAndroid() {
        appels["get_vod_streams&category_id=6"] = { texte(films(1..300)) }
        compte()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreGrille("Comédies (300)")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        appuyer(KeyEvent.KEYCODE_PAGE_DOWN, fois = 5)
        regle.waitForIdle()
        val choisi = textes("titre-choisi").single()
        revenirApresFermetureParAndroid()
        attendreGrille("Comédies (300)")
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf(choisi) }
    }

    @Test
    fun quitterLEcranFermeLaConnexion() {
        appels["get_vod_streams&category_id=5"] = { ReponseEssai(corps = Lent()) }
        compte()
        ouvrirFilms()
        attendreDit("films-lus", "0")
        val enCours = services.films.enCours
        regle.waitUntil(20_000) { enCours.value.isNotEmpty() }
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("accueil")
        regle.waitUntil(5_000) { enCours.value.isEmpty() }
    }

    /** Même règle que pour le guide : deux lectures sur soixante, au plus, dépassent 0,2 seconde. */
    @Test
    fun lesDeplacementsTiennentEnDeuxDixiemes() =
        runBlocking {
            val liste = compte()
            donnees.films.ranger(liste, Sorte.FILM, mapOf("1" to "Grande", "2" to "Doubles"))
            val lignes = donnees.films.categories(liste, Sorte.FILM)
            lignes.forEach { ligne ->
                donnees.films.remplir(ligne.id, (1..20_000).asSequence().map { TitreImporte("f:$it", "Film $it") })
            }
            Parental(donnees).choisir("0042", null)
            donnees.verrouillerCategorie(lignes[1].id)
            val etat = EtatFilms(donnees.films)
            etat.rafraichir()
            etat.cadrer(6, 2)
            assertTrue(etat.entrer())
            val durees = mutableListOf<Long>()
            repeat(60) {
                val debut = System.nanoTime()
                assertTrue(etat.deplacer(0, if (it % 3 == 2) 50 else 2))
                etat.charger()
                durees += (System.nanoTime() - debut) / 1_000_000
                assertTrue(etat.planche.visibles.all { rang -> etat.titre(rang)?.verrouille == true })
            }
            etat.viserTitre(19_900)
            val debut = System.nanoTime()
            etat.charger()
            val loin = (System.nanoTime() - debut) / 1_000_000
            println("ZAPEA films, lectures ${durees.sortedDescending().take(5)} ms, rang 19 900 en $loin ms")
            assertEquals("f:19901", etat.choisi!!.cle)
            assertTrue("rang 19 900 : $loin ms", loin <= 200)
            assertTrue("lectures ${durees.sortedDescending().take(5)}", durees.count { it > 200 } <= 2)
        }

    @Test
    fun leChargementSArreteEnArrierePlanEtReprendAuRetour() {
        appels["get_vod_streams&category_id=5"] = { ReponseEssai(corps = Lent()) }
        compte()
        ouvrirFilms()
        val enCours = services.films.enCours
        regle.waitUntil(20_000) { enCours.value.isNotEmpty() }
        val scenario = regle.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        // Sans la règle d'écran : derrière une autre application, il ne se dessine plus.
        repeat(100) { if (enCours.value.isNotEmpty()) Thread.sleep(50) }
        assertTrue(enCours.value.isEmpty())
        appels["get_vod_streams&category_id=5"] = { texte(films(1..3)) }
        val avant = vus.size
        Thread.sleep(1_000)
        assertEquals(avant, vus.size)
        scenario.moveToState(Lifecycle.State.RESUMED)
        attendreGrille("Drames (3)")
    }
}
