package app.zapea.tv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Genre
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Pendant une chaîne : le bandeau d'une ligne, et « Plus » pour tout le reste. */
@RunWith(AndroidJUnit4::class)
class EcranBandeauTest : EssaiGuide() {
    private val boutons = listOf("liste", "guide", "depuis-debut", "reglages", "favori")
    private val rangees = listOf("suivante", "precedente", "derniere", "numero", "chercher", "options")

    /** A se revoit et a un programme ; B n'a ni l'un ni l'autre. */
    private fun regarder() {
        ajouter("Une", "A/Info/1/a/shift", "B/Info/2")
        guide("a")
        commencer()
        regle.attendre("chaines").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("http://x.invalid/A")
        regle.attendre("video").assertIsFocused()
    }

    private fun attendreSansBandeau() = regle.waitUntil(20_000) { !regle.onAllNodesPresent("bandeau") }

    /** Le bandeau et chacun de ses éléments sont dans le quart bas, et dans l'écran. */
    private fun verifierLeQuartBas(
        bandeau: String,
        elements: List<String>,
    ) {
        val ecran = regle.onRoot().fetchSemanticsNode()
        val quart = ecran.boundsInRoot.height * 0.75f
        (elements + bandeau).forEach { nom ->
            val place = regle.attendre(nom).fetchSemanticsNode().boundsInRoot
            assertTrue("$nom : $place, quart à $quart", place.top >= quart)
            assertTrue("$nom : $place", place.right <= ecran.boundsInRoot.right && place.left >= 0)
        }
    }

    @Test
    fun ilTientDansLeQuartBas() {
        regarder()
        // En arrivant, il informe sans boutons, et ne prend pas les flèches.
        attendreTexte("fiche-titre", "Émission 2 de a")
        regle.onNodeWithTag("liste").assertDoesNotExist()
        verifierLeQuartBas("bandeau", listOf("fiche-titre", "fiche-suivant"))

        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreTexte("bandeau-dessus", "A")
        verifierLeQuartBas("bandeau", boutons + listOf("fiche-titre", "fiche-suivant", "bandeau-nom"))
        appuyer(KeyEvent.KEYCODE_BACK)

        // Pendant une relecture, le même dessin.
        commander("depuis-debut")
        attendreTexte("revue-titre", "Émission 2 de a")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        val revus = listOf("revue-reculer", "revue-pause", "revue-avancer", "revue-direct", "reglages", "barre")
        verifierLeQuartBas("bandeau-revue", revus)
        regle.attendre("revue-pause").assertIsFocused()

        // Revenu au direct, le bandeau et sa sélection sont de nouveau les siens.
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT, fois = 2)
        regle.attendre("revue-direct").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("liste").assertIsFocused()
    }

    /** Verrouillée, une chaîne n'a rien à y dire ; le code donné, son programme s'y lit. */
    @Test
    fun ilAttendLeCodeDUneChaineVerrouillee() {
        val liste = ajouter("Une", "A/Info/1/a")
        guide("a")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquer(donnees.chaines(liste, 0, 1).single(), Genre.VERROU, true)
        }
        commencer()
        regle.attendre("chaines").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreTexte("message-lecture", phrase(R.string.lecture_verrou))
        assertFalse(regle.onAllNodesPresent("bandeau"))
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1").assertIsFocused()
        listOf(KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_2).forEach { appuyer(it) }
        attendreOuverte("a:A")
        attendreTexte("fiche-titre", "Émission 2 de a")
    }

    @Test
    fun cinqBoutonsNommes() {
        regarder()
        attendreTexte("fiche-titre", "Émission 2 de a")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        val noms =
            listOf(
                R.string.chaines_titre,
                R.string.guide_titre,
                R.string.depuis_le_debut,
                R.string.son_et_image,
                R.string.favori_ajouter,
            ).map { phrase(it) }
        boutons.zip(noms).forEach { (bouton, nom) ->
            regle.attendre(bouton).assertIsFocused()
            assertEquals(nom, lue(bouton))
            // Écrit au-dessus, avec la façon d'ouvrir le reste.
            assertEquals(phrase(R.string.et_plus, nom), lue("bandeau-nom"))
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        // À la télécommande, pas de sixième bouton ; la souris, elle, n'a pas d'appui long sur OK.
        regle.onNodeWithTag("plus").assertDoesNotExist()
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.souris("video")
        assertEquals(phrase(R.string.plus), lue("plus"))
        verifierLeQuartBas("bandeau", boutons + "plus")
        appuyer(KeyEvent.KEYCODE_BACK)

        // Rien à revoir : le bouton n'existe pas, et le nom prend la place du programme.
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:B")
        attendreTexte("bandeau-chaine", "B")
        attendreTexte("bandeau-dessus", phrase(R.string.guide_non_communique))
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("favori")
        regle.onNodeWithTag("depuis-debut").assertDoesNotExist()
    }

    @Test
    fun ilDisparaitApresCinqSecondes() {
        regarder()
        regle.attendre("bandeau")
        attendreSansBandeau()
        val debut = SystemClock.elapsedRealtime()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("liste").assertIsFocused()
        attendreSansBandeau()
        val duree = SystemClock.elapsedRealtime() - debut
        assertTrue("$duree ms", duree in 4_500..8_000)
        // Il ne revient pas sans boutons derrière lui, et la télécommande zappe de nouveau.
        Thread.sleep(500)
        assertFalse(regle.onAllNodesPresent("bandeau"))
        regle.attendre("video").assertIsFocused()

        // Chaque touche le garde ouvert.
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        repeat(3) {
            Thread.sleep(2_500)
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        assertTrue(regle.onAllNodesPresent("bandeau"))
        assertEquals(1, lecteur.ouvertes.size)
    }

    @Test
    fun lAppuiLongOuvrePlusSansChoisir() {
        regarder()
        // Depuis la vidéo, puis depuis un bouton du bandeau : la touche relâchée ne choisit rien.
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("panneau-plus")
        regle.attendre("suivante").assertIsFocused()
        rangees.forEach { regle.attendre(it) }
        regle.controlerLesNoms("plus")
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("video").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        regle.attendre("guide").assertIsFocused()
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("suivante").assertIsFocused()
        assertFalse(regle.onAllNodesPresent("ecran-guide"))
        assertEquals(1, lecteur.ouvertes.size)
        appuyer(KeyEvent.KEYCODE_BACK)

        // La touche Menu aussi. Changer de chaîne referme le panneau.
        regle.attendre("video").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_MENU)
        regle.attendre("suivante").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:B")
        regle.waitUntil(20_000) { !regle.onAllNodesPresent("panneau-plus") }

        // Les actions rendent la vidéo, jamais « Plus ».
        commander("options")
        regle.attendre("action-annuler")
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("video")
        assertFalse(regle.onAllNodesPresent("panneau-plus"))
    }

    @Test
    fun plusRendLaListeEtLeGuidePendantUneRelecture() {
        regarder()
        commander("depuis-debut")
        attendreTexte("revue-titre", "Émission 2 de a")
        // Gauche y recule : la liste et le guide sont donc dans « Plus ».
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("suivante").assertIsFocused()
        assertFalse(lecteur.enPause)
        regle.attendre("guide")
        regle.cliquer("liste")
        regle.attendre("chaines")
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("video")
        assertEquals(2, lecteur.ouvertes.size)
    }

    @Test
    fun leFavoriChangeSansCouper() {
        regarder()
        attendreTexte("fiche-titre", "Émission 2 de a")
        repeat(2) { fois ->
            commander("favori")
            regle.waitUntil(20_000) { runBlocking { donnees.nombreFavoris() } == 1 - fois }
            // Relus, le programme et ses boutons ne clignotent pas.
            val fin = SystemClock.elapsedRealtime() + 500
            while (SystemClock.elapsedRealtime() < fin) {
                assertEquals("Émission 2 de a", lue("fiche-titre"))
                assertTrue(regle.onAllNodesPresent("depuis-debut"))
            }
            val suite = if (fois == 0) R.string.favori_retirer else R.string.favori_ajouter
            // Le bandeau reste, et le bouton dit maintenant le contraire.
            attendreTexte("favori", phrase(suite))
            appuyer(KeyEvent.KEYCODE_BACK)
        }
        assertEquals(1, lecteur.ouvertes.size)
        assertEquals(0, lecteur.fermetures)
        assertTrue(lecteur.ouvert)
    }
}
