package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.listes.Genre
import app.zapea.tv.donnees.OUI
import app.zapea.tv.donnees.REPRISE
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EcranChainesTest : EssaiTele() {
    @Test
    fun lesFlechesVontDuGroupeALaChainePuisEnPleinEcran() {
        ajouter("Ma liste", "A/Info/1", "X/Sport/2", "B/Info/3")
        commencer()
        regle.attendre("chaines").assertIsFocused()
        // La première chaîne est déjà choisie ; droite passe au groupe suivant.
        attendreAnnonce("A, ")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreAnnonce("Info (2)")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreAnnonce("B")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:B")
        regle.attendre("bandeau").assertIsDisplayed()
        // Le groupe affiché guide le zapping, en boucle.
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:A")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreOuverte("a:B")
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        regle.attendre("chaines").assertIsFocused()
        attendreAnnonce("B")
        assertFalse(lecteur.doublee)
    }

    @Test
    fun laSourisSuffit() {
        ajouter("Ma liste", "A/Info/1", "B/Info/2")
        commencer()
        regle.attendre("chaine-choisi")
        regle.onAllNodesWithTag("chaine").onFirst().performClick()
        attendreOuverte("a:B")
        commander("suivante")
        attendreOuverte("a:A")
        commander("liste")
        regle.attendre("chaines").assertIsFocused()
    }

    @Test
    fun dixMilleChainesNAffichentQueSeptLignes() {
        ajouter("Grande", *Array(10_000) { "C$it/G/$it" })
        commencer()
        regle.attendre("chaines")
        appuyer(KeyEvent.KEYCODE_PAGE_DOWN, fois = 30)
        attendreAnnonce("C210")
        assertEquals(6, regle.onAllNodesWithTag("chaine").fetchSemanticsNodes().size)
        regle.onNodeWithTag("chaine-choisi").assertIsDisplayed()

        // La place est retrouvée au retour d'un autre écran.
        regle.attendre("ouvrir-reglages").performClick()
        regle.attendre("a-propos")
        appuyer(KeyEvent.KEYCODE_BACK)
        ouvrirChaines()
        regle.attendre("chaines")
        attendreAnnonce("C210")
    }

    @Test
    fun sansChaineLEcranProposeDAjouter() {
        commencer()
        regle.attendre("aucune-chaine")
        regle.attendre("ajouter").assertIsFocused()
        val liste = ajouter("Ma liste", "A/Info/1")
        regle.attendre("chaines")
        runBlocking { donnees.activer(liste, false) }
        regle.attendre("aucune-chaine")
        reseau.value = false
        regle.attendre("hors-ligne")
    }

    @Test
    fun unNumeroMeneASaChaineOuDemandeLaquelle() {
        ajouter("Ma liste", "A/Info/1", "B/Info/12", "C/Sport/12")
        commencer()
        regle.attendre("chaines")
        appuyer(KeyEvent.KEYCODE_1)
        regle.attendre("numero-tape").assertTextContains("1")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:A")

        appuyer(KeyEvent.KEYCODE_1)
        appuyer(KeyEvent.KEYCODE_2)
        regle.attendre("choix-0").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:C")

        val ouvertes = lecteur.ouvertes.size
        appuyer(KeyEvent.KEYCODE_9)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("avis").assertTextContains(regle.activity.getString(R.string.numero_absent, 9))
        assertEquals(ouvertes, lecteur.ouvertes.size)
    }

    @Test
    fun lePaveSertAuxTelecommandesSansChiffres() {
        ajouter("Ma liste", "A/Info/1", "B/Info/20")
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        commander("numero")
        listOf("chiffre-2", "chiffre-0", "valider").forEach { regle.attendre(it).performClick() }
        attendreOuverte("a:B")
    }

    @Test
    fun laDerniereChaineRevientALOuverture() {
        ajouter("Ma liste", "A/Info/1", "B/Info/2")
        runBlocking { donnees.regler(REPRISE, OUI) }
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:B")
        regle.waitUntil(20_000) { runBlocking { donnees.reglage("vues") }?.contains("m:|B") == true }
        val avant = lecteur.ouvertes.size
        rouvrirEcrans()
        regle.attendre("video")
        regle.waitUntil(20_000) { lecteur.ouvertes.size == avant + 1 }
        assertEquals("a:B", lecteur.ouvertes.last())
    }

    @Test
    fun uneChaineEnPanneLeDitEtLeZappingContinue() {
        lecteur.panne = { if (it == "a:A") Panne.RESEAU else null }
        ajouter("Ma liste", "A/Info/1", "B/Info/2")
        commencer()
        regle.attendre("chaine-choisi").performClick()
        regle.attendre("reessayer").assertIsFocused()
        regle.attendre("message-lecture").assertTextContains(regle.activity.getString(R.string.lecture_muette))
        assertEquals(4, lecteur.ouvertes.size)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.waitUntil(20_000) { lecteur.ouvertes.size == 8 }
        regle.attendre("reessayer").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:B")
        regle.waitForIdle()
        regle.onNodeWithTag("message-lecture").assertDoesNotExist()

        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        regle.attendre("reessayer")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        regle.attendre("autre-chaine").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("chaines").assertIsFocused()
        attendreAnnonce("A")
    }

    @Test
    fun unEnregistrementEnCoursLeDitPuisReessayerOuvre() {
        val liste = ajouter("Ma liste", "A/Info/1", "B/Info/2")
        commencer()
        val film = FauxEnregistrement(services.gardien, liste)
        runBlocking { assertTrue(film.accorde()) }
        regle.attendre("chaine-choisi").performClick()
        regle.attendre("reessayer").assertIsFocused()
        regle.attendre("message-lecture").assertTextContains(regle.activity.getString(R.string.arret_enregistrement))
        assertTrue("${lecteur.ouvertes}", lecteur.ouvertes.isEmpty())
        runBlocking { film.finir() }
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:A")
    }

    @Test
    fun sansReseauLEcranLeDitPuisLImageRevient() {
        ajouter("Ma liste", "A/Info/1")
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        reseau.value = false
        regle.runOnUiThread { lecteur.emettre(Constat(panne = Panne.RESEAU)) }
        val texte = regle.activity.getString(R.string.lecture_hors_ligne)
        regle.attendre("message-lecture").assertTextContains(texte)
        reseau.value = true
        regle.waitUntil(20_000) { lecteur.ouvertes.size == 2 }
        regle.waitForIdle()
        regle.onNodeWithTag("message-lecture").assertDoesNotExist()
    }

    @Test
    fun uneMemoirePleineSeDitSansFermerLApplication() {
        ajouter("Ma liste", "A/Info/1", "B/Info/2")
        commencer()
        regle.attendre("chaines")
        refuserLesEcritures("reglage")
        refuserLesFavoris()
        // La chaîne se regarde, même si elle ne peut pas être retenue comme dernière vue.
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:B")
        commander("options")
        regle.attendre("action-favori").performClick()
        regle.attendre("ecriture-refusee")
        // Le menu reste ouvert, rien n'ayant été fait ; tout continue de répondre.
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("video")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:A")
    }

    private fun refuserLesFavoris() =
        executer("CREATE TRIGGER favoris BEFORE INSERT ON marque BEGIN SELECT RAISE(ABORT, 'plein'); END")

    @Test
    fun laVideoReprendSiAndroidAFermeLApplication() {
        ajouter("Ma liste", "A/Info/1", "B/Info/2")
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:B")
        regle.waitUntil(20_000) { runBlocking { donnees.reglage("vues") }?.contains("m:|B") == true }
        regle.runOnUiThread { lecteur.ouvertes.clear() }
        revenirApresFermetureParAndroid()
        attendreOuverte("a:B")
        regle.attendre("video")
    }

    /** Android garde la place en clair, hors de l'application : le nom d'un groupe verrouillé n'en fait pas partie. */
    @Test
    fun seulUnGroupeLibreSeRetrouveApresUneFermetureParAndroid() {
        val liste = ajouter("Ma liste", "A/Info/1", "B/Nuit/2")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquerGroupe(liste, "Nuit", Genre.VERROU, true)
        }
        commencer()
        attendreAnnonce(phrase(R.string.groupe_toutes))
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreAnnonce("Info (1)")
        revenirApresFermetureParAndroid()
        attendreAnnonce("Info (1)")

        regle.waitUntil(20_000) { runCatching { regle.onNodeWithTag("chaines").assertIsFocused() }.isSuccess }
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreAnnonce("Nuit (1)")
        revenirApresFermetureParAndroid()
        attendreAnnonce(phrase(R.string.groupe_toutes))
    }

    @Test
    fun uneRadioCacheLImageDeLaChainePrecedente() {
        ajouter("Ma liste", "Télé/Info/1", "Radio/Info/2")
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:Télé")
        regle.waitUntil(20_000) { !regle.onAllNodesPresent("voile") }
        lecteur.ratio = 0f
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:Radio")
        regle.attendre("voile")
        // Plus aucun « chargement » : la radio joue.
        regle.waitUntil(20_000) { !regle.onAllNodesPresent("message-lecture") }
        regle.attendre("voile")
    }
}
