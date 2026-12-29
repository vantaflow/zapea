package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Genre
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EcranRechercheTest : EssaiTele() {
    private fun chercher(texte: String) {
        regle.attendre("recherche").performClick()
        regle.attendre("recherche-saisie").performTextInput(texte)
        regle.waitForIdle()
    }

    private fun attendreEtat(texte: String) =
        regle.waitUntil(20_000) {
            runCatching { regle.onNodeWithTag("recherche-etat").assertTextContains(texte) }.isSuccess
        }

    @Test
    fun chaqueEtatEstDitEtUneChaineSOuvre() {
        ajouter("Une", "Alpha/Info/1", "Bêta 12/Sport/12")
        commencer()
        regle.attendre("chercher").performClick()
        attendreEtat(phrase(R.string.recherche_courte))
        chercher("b")
        attendreEtat(phrase(R.string.recherche_courte))
        regle.attendre("recherche-saisie").performTextInput("zz")
        attendreEtat(phrase(R.string.recherche_vide, "bzz"))
        appuyer(KeyEvent.KEYCODE_BACK)
        appuyer(KeyEvent.KEYCODE_BACK)

        reseau.value = false
        regle.attendre("chercher").performClick()
        // Des chiffres tapés ici ne sont pas un numéro de chaîne.
        chercher("beta 12")
        regle.attendre("hors-ligne")
        regle.attendre("trouvee-0").assertTextContains("Bêta 12", substring = true)
        regle.onNodeWithTag("numero-tape").assertDoesNotExist()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        regle.attendre("trouvee-0").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("accueil")

        reseau.value = true
        regle.attendre("chercher").performClick()
        chercher("alph")
        regle.attendre("trouvee-0").performClick()
        attendreOuverte("a:Alpha")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        // Le zapping reste dans le groupe de la chaîne trouvée.
        regle.waitUntil(20_000) { lecteur.ouvertes.size == 2 }
        assertEquals("a:Alpha", lecteur.ouvertes.last())
    }

    @Test
    fun uneRechercheEnCoursPuisEnErreurSeDit() {
        ajouter("Une", "Alpha/Info/1")
        commencer()
        regle.attendre("chercher").performClick()
        chercher("al")
        // Chaque lettre relance la recherche : l'état passe vite, il est donc guetté plusieurs fois.
        val enCours = phrase(R.string.recherche_en_cours)
        val vu =
            (1..20).any {
                regle.attendre("recherche-saisie").performTextInput("z")
                runCatching { regle.onNodeWithTag("recherche-etat").assertTextContains(enCours) }.isSuccess
            }
        assertTrue(vu)

        executer("DROP TABLE programme_index")
        regle.attendre("recherche-saisie").performTextInput("z")
        attendreEtat(phrase(R.string.recherche_erreur))
        regle.attendre("recherche-reessayer")
    }

    @Test
    fun unVerrouPosePendantLaRechercheCacheLeNom() {
        val liste = ajouter("Une", "Alpha/Info/1", "Bêta/Info/2")
        runBlocking { services.parental.choisir("0042", null) }
        commencer()
        regle.attendre("chercher").performClick()
        chercher("alpha")
        regle.attendre("trouvee-0").assertTextContains("Alpha", substring = true)
        runBlocking { donnees.marquer(donnees.chaines(liste, 0, 1).single(), Genre.VERROU, true) }
        val cachee = phrase(R.string.chaine_verrouillee)
        regle.waitUntil(20_000) {
            runCatching { regle.onNodeWithTag("trouvee-0").assertTextContains(cachee) }.isSuccess
        }
        regle.attendre("trouvee-0").performClick()
        val demande = phrase(R.string.lecture_verrou)
        regle.waitUntil(20_000) {
            runCatching { regle.onNodeWithTag("message-lecture").assertTextContains(demande) }.isSuccess
        }
        assertTrue(lecteur.ouvertes.isEmpty())
    }
}
