package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Genre
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val MINUTE = 60_000L

/** Du guide à la relecture, aux flèches puis à la souris. */
@RunWith(AndroidJUnit4::class)
class EcranRelectureTest : EssaiGuide() {
    /** Dans le guide, sur le programme terminé juste avant celui en cours. */
    private fun viserLePasse(titre: String) {
        ouvrirGuide()
        attendreTexte("grille", titre)
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
    }

    private fun taper(code: String) = code.forEach { appuyer(KeyEvent.KEYCODE_0 + it.digitToInt()) }

    /** Adresse demandée au fournisseur pour ce moment. */
    private fun attendreMoment(instant: Long) {
        val voulu = "?utc=${instant / 1_000}&"
        try {
            regle.waitUntil(20_000) { lecteur.ouvertes.lastOrNull()?.contains(voulu) == true }
        } catch (e: Throwable) {
            throw AssertionError("attendu $voulu, ouvertes ${lecteur.ouvertes}", e)
        }
        regle.waitUntil(20_000) { regle.onAllNodesPresent("revue-titre") }
    }

    @Test
    fun leProgrammePasseSeRevoitDepuisLeDebutPuisLeDirectRevient() {
        ajouter("Une", "A/Info/1/a/shift", "B/Info/2/b")
        guide("a", "b")
        commencer()
        regle.attendre("chaines")
        viserLePasse("Émission 2 de a")
        attendreTexte("fiche-titre", "Émission 1 de a")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("programme-revoir").assertIsFocused()
        assertEquals(emptyList<String>(), lecteur.ouvertes)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        val debut = depart - HEURE
        attendreMoment(debut)
        attendreTexte("revue-titre", "Émission 1 de a")

        // Bandeau fermé : OK met en pause puis reprend, sans changer de chaîne.
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.waitUntil(20_000) { lecteur.enPause }
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.waitUntil(20_000) { !lecteur.enPause }
        assertEquals(1, lecteur.ouvertes.size)

        // Le flux ne permet pas d'avancer : la suite est redemandée au fournisseur.
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreMoment(debut + MINUTE)
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        attendreMoment(debut)
        val ouvertes = lecteur.ouvertes.size

        // Celui-ci le permet : un clic au milieu de la barre y va sans rien redemander.
        lecteur.deplacable = true
        commander("barre")
        regle.waitUntil(20_000) { lecteur.constat().positionMs in 28 * MINUTE..32 * MINUTE }
        assertEquals(ouvertes, lecteur.ouvertes.size)
        assertFalse(lecteur.doublee)

        commander("revue-direct")
        attendreOuverte("http://x.invalid/A")
        regle.waitUntil(20_000) { !regle.onAllNodesPresent("bandeau-revue") }
    }

    @Test
    fun deuxAppuisRapidesNeChangentJamaisDeChaine() {
        ajouter("Une", "A/Info/1/a/shift", "B/Info/2/b")
        guide("a", "b")
        commencer()
        // Une chaîne déjà vue : la flèche droite y mènerait hors d'une relecture.
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("http://x.invalid/A")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:B")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("http://x.invalid/A")
        commander("guide")
        attendreTexte("grille", "Émission 2 de a")
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("programme-revoir").performClick()
        attendreMoment(depart - HEURE)

        // Le serveur tarde : la relecture se rouvre, sans image, quand le second appui arrive.
        lecteur.muette = true
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreMoment(depart - HEURE + MINUTE)
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreMoment(depart - HEURE + 2 * MINUTE)
        assertTrue("${lecteur.ouvertes}", lecteur.ouvertes.takeLast(2).none { it == "a:B" })
    }

    @Test
    fun ceQuiNeSeRevoitPasEstDit() {
        ajouter("Une", "A/Info/1/a")
        guide("a")
        commencer()
        regle.attendre("chaines")
        viserLePasse("Émission 2 de a")
        attendreTexte("fiche-titre", "Émission 1 de a")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("programme-message").assertTextContains(phrase(R.string.revoir_absent))
        regle.attendre("programme-regarder").assertIsFocused()
        assertEquals(emptyList<String>(), lecteur.ouvertes)
    }

    @Test
    fun uneChaineVerrouilleeSeRevoitSeulementAvecLeCode() {
        val liste = ajouter("Une", "A/Info/1/a/shift")
        guide("a")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquer(donnees.chaines(liste, 0, 1).single(), Genre.VERROU, true)
        }
        commencer()
        regle.attendre("chaines")
        viserLePasse(phrase(R.string.programme_masque))
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("programme-revoir").assertTextContains(phrase(R.string.revoir_moment)).performClick()
        attendreTexte("message-lecture", phrase(R.string.lecture_verrou))
        assertTrue("${lecteur.ouvertes}", lecteur.ouvertes.isEmpty())
        // Le bandeau dit qu'un moment est à revoir, jamais lequel.
        attendreTexte("revue-titre", phrase(R.string.revoir_marque))
        assertFalse(lue("revue-titre").contains("Émission"))

        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1").assertIsFocused()
        taper("0042")
        attendreMoment(depart - HEURE)
        attendreTexte("revue-titre", "Émission 1 de a")
    }
}
