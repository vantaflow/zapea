package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Toute l'application, une fois aux flèches seules, une fois à la souris seule. */
@RunWith(AndroidJUnit4::class)
class ParcoursTest : EssaiGuide() {
    private val pages =
        listOf("vos-listes", "guides", "lecture", "masquees", "parental", "sauvegarde", "langue", "a-propos")

    /** Autres icônes du menu, et l'écran que chacune ouvre. */
    private val icones =
        listOf("guide" to "ecran-guide", "chercher" to "ecran-recherche", "films" to "ecran-films")

    /** Android y interdit les captures : des identifiants s'y voient. */
    private val protegees = setOf("guides", "sauvegarde")

    private fun preparer() {
        ajouter("Une", "A/Info/1/a", "B/Info/2/b", "C/Sport/2")
        guide("a", "b")
        commencer()
        regle.attendre("chaines")
    }

    private fun aller(nom: String) = regle.versLa(nom) { appuyer(it) }

    private fun valider() = appuyer(KeyEvent.KEYCODE_DPAD_CENTER)

    private fun attendreVideo() {
        attendreOuverte("a:A")
        regle.attendre("video")
        regle.controlerLesNoms("video")
    }

    @Test
    fun toutSeFaitAuxFleches() {
        preparer()
        regle.controlerLesNoms("chaines")
        aller("ouvrir-reglages")
        valider()
        pages.forEach { page ->
            aller(page)
            valider()
            regle.waitUntil(20_000) { !regle.onAllNodesPresent("a-propos") }
            regle.controlerLesNoms(page)
            if (page !in protegees) regle.verifierCadre()
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.attendre(page).assertIsFocused()
        }
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("ouvrir-reglages").assertIsFocused()

        icones.forEach { (icone, ecran) ->
            aller(icone)
            valider()
            regle.attendre(ecran)
            regle.controlerLesNoms(ecran)
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.attendre("accueil")
            regle.attendre(icone).assertIsFocused()
        }
    }

    @Test
    fun toutSeFaitALaSouris() {
        preparer()
        regle.souris("ouvrir-reglages")
        pages.forEach { page ->
            regle.souris(page)
            regle.waitUntil(20_000) { !regle.onAllNodesPresent("a-propos") }
            regle.souris("retour")
            regle.attendre(page)
        }
        regle.souris("retour")
        regle.attendre("accueil")

        icones.forEach { (icone, ecran) ->
            regle.souris(icone)
            regle.attendre(ecran)
            regle.souris("fermer")
            regle.attendre("accueil")
        }

        regle.souris("ouvrir-chaines")
        regle.souris("chaine-choisi")
        attendreVideo()
        listOf(listOf("reglages") to "son-et-image", listOf("plus", "numero") to "chiffre-1").forEach { (noms, ecran) ->
            regle.souris("video")
            noms.forEach { regle.souris(it) }
            regle.attendre(ecran)
            regle.controlerLesNoms(ecran)
            regle.souris("fermer")
            regle.attendre("video")
        }
        // Deux chaînes portent le numéro 2 : le choix se quitte aussi sans choisir.
        regle.souris("video")
        regle.souris("plus")
        regle.souris("numero")
        regle.souris("chiffre-2")
        regle.souris("valider")
        regle.attendre("choix-0")
        regle.souris("fermer")
        regle.attendre("video")
    }

    @Test
    fun leGuideRevientApresVosGuides() {
        preparer()
        ouvrirGuide()
        attendreTexte("grille", "Émission 2 de a")
        regle.souris("vos-guides")
        regle.attendre("guide-adresse")
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("ecran-guide")
        attendreTexte("grille", "Émission 2 de a")
    }
}
