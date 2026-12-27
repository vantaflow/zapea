package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EcranFavorisTest : EssaiTele() {
    private fun favoris() = runBlocking { donnees.pageFavoris(0, 99).map { it.nom } }

    @Test
    fun unAppuiLongAjouteUnFavoriEtUneSeuleActionPart() {
        ajouter("Une", "A/Info/1", "B/Info/2")
        ajouter("Deux", "C/Sport/3")
        commencer()
        regle.attendre("chaines").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreAnnonce(phrase(R.string.groupe_favoris))
        regle.attendre("colonne-vide").assertTextContains(phrase(R.string.favoris_vides))
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreAnnonce("A")
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        // La touche maintenue a ouvert les actions, sans en choisir une ni lancer la chaîne.
        regle.attendre("action-favori").assertIsFocused()
        assertEquals(emptyList<String>(), favoris())
        assertEquals(emptyList<String>(), lecteur.ouvertes)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("chaines").assertIsFocused()
        regle.waitUntil(20_000) { favoris() == listOf("A") }
        attendreAnnonce("★")
    }

    @Test
    fun leZappingResteDansLesFavorisDUneListeALAutre() {
        val une = ajouter("Une", "A/Info/1", "B/Info/2")
        val deux = ajouter("Deux", "C/Sport/3")
        runBlocking {
            donnees.marquerFavori(donnees.chaines(une, 0, 1).single().id, true)
            donnees.marquerFavori(donnees.chaines(deux, 0, 1).single().id, true)
        }
        commencer()
        attendreAnnonce(phrase(R.string.groupe_favoris))
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:C")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:A")
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        attendreAnnonce(phrase(R.string.groupe_favoris))
        attendreAnnonce("A")
    }

    @Test
    fun masquerPuisRetablirRemetChaqueChoseASaPlace() {
        ajouter("Une", "A/Info/1", "B/Info/2", "C/Sport/3", "D/Info/4")
        commencer()
        // Une chaîne, avec la souris.
        regle.attendre("chaine-choisi").performTouchInput { longClick() }
        regle.attendre("action-masquer").performClick()
        attendreAnnonce("B")
        // Un groupe, avec le bouton « Options ».
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN, fois = 2)
        attendreAnnonce("Sport (1)")
        regle.attendre("ligne-options").performClick()
        regle.attendre("action-masquer").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.waitUntil(20_000) { !annonce().contains("Sport") }

        regle.attendre("vos-listes").performClick()
        regle.cliquer("masquees")
        // Le groupe d'abord, puis la chaîne.
        regle.attendre("retablir-0").assertTextContains("Sport", substring = true)
        regle.attendre("retablir-1").assertTextContains("A", substring = true)
        repeat(2) {
            regle.cliquer("retablir-0")
            regle.waitForIdle()
        }
        regle.attendre("rien-de-masque")
        val noms = runBlocking { donnees.chaines(donnees.listes().single().id, 0, 9).map { it.nom } }
        assertEquals(listOf("A", "B", "C", "D"), noms)
    }

    @Test
    fun masquerLaChaineRegardeeLaFerme() {
        ajouter("Une", "A/Info/1", "B/Info/2")
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        regle.attendre("video").performClick()
        regle.cliquer("options")
        regle.attendre("action-masquer").performClick()
        regle.attendre("chaines")
        attendreAnnonce("B")
        assertFalse(lecteur.ouvert)
        regle.onNodeWithTag("video").assertDoesNotExist()
    }
}
