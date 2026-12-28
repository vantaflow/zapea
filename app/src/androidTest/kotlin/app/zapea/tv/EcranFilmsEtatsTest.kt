package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.CauseEchec
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.SequenceInputStream

/** Un essai par état prévu dans `ux.md`. */
@RunWith(AndroidJUnit4::class)
class EcranFilmsEtatsTest : EssaiFilms() {
    private val drames = "get_vod_streams&category_id=5"

    @Test
    fun sansFilmNiSerieLEcranLeDit() {
        appels["get_vod_categories"] = { texte("[]") }
        appels["get_series_categories"] = { texte("[]") }
        compte()
        ouvrirFilms()
        attendreDit("films-vide", phrase(R.string.films_vide))
        regle.attendre("fermer").assertIsFocused()
    }

    @Test
    fun lesCategoriesEnRouteSAnnoncent() {
        appels["get_vod_categories"] = { ReponseEssai(corps = Lent()) }
        compte()
        ouvrirFilms()
        attendreDit("films-attente", phrase(R.string.chargement))
    }

    @Test
    fun lesPremiersTitresSeVoientPendantLeChargement() {
        val debut = films(1..250).dropLast(1).toByteArray()
        appels[drames] = { ReponseEssai(corps = SequenceInputStream(debut.inputStream(), Lent())) }
        compte()
        ouvrirFilms()
        attendreDit("films-lus", phrase(R.string.films_lus, 200))
        attendreGrille("Drames")
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf("Film 1") }
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 2")
    }

    @Test
    fun uneCategorieCoupeeSeDitIncompleteEtSeReprend() {
        appels[drames] = { texte(films(1..150).dropLast(5)) }
        compte()
        ouvrirFilms()
        attendreDit("films-incomplet", phrase(R.string.films_incomplet))
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf("Film 1") }
        appels[drames] = { texte(films(1..150)) }
        regle.cliquer("films-reessayer")
        attendreAbsent("films-incomplet")
        attendreGrille("Drames (150)")
        regle.attendre("grille-films").assertIsFocused()
    }

    @Test
    fun uneErreurDitSaCauseEtGardeLesTitres() {
        val liste = compte()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        val id = categorie(liste, "Drames").id
        runBlocking { donnees.films.noterCategorie(id, System.currentTimeMillis(), CauseEchec.REFUSE) }
        attendreDit("films-erreur", phrase(R.string.echec_refuse))
        assertEquals(listOf("Film 1"), textes("titre-choisi"))
        regle.cliquer("films-reessayer")
        attendreAbsent("films-erreur")
        attendreGrille("Drames (3)")
    }

    @Test
    fun desCategoriesRefuseesSeRedemandent() {
        val bonne = appels.getValue("get_vod_categories")
        appels["get_vod_categories"] = { ReponseEssai("403 Forbidden") }
        compte()
        ouvrirFilms()
        attendreDit("films-erreur", phrase(R.string.echec_refuse))
        appels["get_vod_categories"] = bonne
        regle.cliquer("films-reessayer")
        attendreGrille("Drames (3)")
    }

    @Test
    fun uneCategorieVideNEstPasUnePanne() {
        appels[drames] = { texte("[]") }
        compte()
        ouvrirFilms()
        attendreDit("categorie-vide", phrase(R.string.categorie_vide))
        regle.onNodeWithTag("films-reessayer").assertDoesNotExist()
    }

    @Test
    fun horsLigneLeDejaChargeResteVisible() {
        compte()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        http.close()
        reseau.value = false
        regle.attendre("hors-ligne")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 1")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-nom", "Film 1")
        attendreDit("fiche-erreur", phrase(R.string.echec_hors_ligne))
        appuyer(KeyEvent.KEYCODE_BACK)
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreDit("films-erreur", phrase(R.string.echec_hors_ligne))
    }

    @Test
    fun sansListeLEcranProposeDAjouter() {
        ouvrirFilms()
        attendreDit("aucune-liste", phrase(R.string.aucune_liste))
        regle.waitUntil(20_000) { runCatching { regle.onNodeWithTag("ajouter").assertIsFocused() }.isSuccess }
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("type-M3U")
    }

    @Test
    fun sansAfficheLeTitreResteLisible() {
        val affiche = ",\"stream_icon\":\"http://localhost:${http.port}/absente.jpg\""
        appels[drames] = { texte(films(1..3, affiche)) }
        compte()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        regle.waitUntil(20_000) { http.demandes >= 6 }
        regle.waitForIdle()
        regle.onNodeWithTag("affiche").assertDoesNotExist()
        regle.attendre("titre-choisi").assertTextContains("Film 1")
    }
}
