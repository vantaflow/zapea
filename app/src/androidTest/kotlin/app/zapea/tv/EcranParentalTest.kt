package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.OUI
import app.zapea.tv.donnees.REPRISE
import app.zapea.tv.donnees.Reponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EcranParentalTest : EssaiTele() {
    private fun taper(code: String) = code.forEach { appuyer(KeyEvent.KEYCODE_0 + it.digitToInt()) }

    /** A libre, B verrouillée, C libre ; code 0042. */
    private fun protegee(): Long {
        val liste = ajouter("Une", "A/Info/1", "B/Info/2", "C/Info/3")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquer(donnees.chaines(liste, 1, 1).single().id, Genre.VERROU, true)
        }
        commencer()
        return liste
    }

    /** La vérification du code prend un instant : l'ancien message peut encore être là. */
    private fun attendreMessageCode(texte: String) =
        regle.waitUntil(20_000) {
            runCatching { regle.onNodeWithTag("code-message").assertTextContains(texte) }.isSuccess
        }

    private fun attendreVerrou() {
        val verrou = phrase(R.string.lecture_verrou)
        regle.waitUntil(20_000) {
            regle.onAllNodesPresent("message-lecture") &&
                runCatching { regle.onNodeWithTag("message-lecture").assertTextContains(verrou) }.isSuccess
        }
        assertFalse("${lecteur.ouvertes}", "a:B" in lecteur.ouvertes)
    }

    @Test
    fun lePremierVerrouFaitChoisirUnCodeSaisiDeuxFois() {
        val liste = ajouter("Une", "A/Info/1", "B/Info/2")
        commencer()
        regle.attendre("chaines").assertIsFocused()
        attendreAnnonce("A")
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("action-verrou").performClick()
        regle.attendre("code-1").assertIsFocused()
        taper("0042")
        taper("0043")
        attendreMessageCode(phrase(R.string.codes_differents))
        assertEquals(0, runBlocking { donnees.nombreVerrous() })
        taper("0042")
        taper("0042")
        regle.waitUntil(20_000) { runBlocking { donnees.nombreVerrous() } == 1 }
        attendreAnnonce(phrase(R.string.chaine_verrouillee))

        // Le second verrou ne demande rien.
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("action-verrou").performClick()
        regle.waitUntil(20_000) { runBlocking { donnees.nombreVerrous() } == 2 }

        // Déverrouiller, si.
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("action-verrou").performClick()
        regle.attendre("code-1").assertIsFocused()
        listOf("code-0", "code-0", "code-4", "code-2").forEach { regle.attendre(it).performClick() }
        regle.waitUntil(20_000) { runBlocking { donnees.nombreVerrous() } == 1 }
        attendreAnnonce("B")
        assertEquals(listOf("", "B"), runBlocking { donnees.chaines(liste, 0, 9).map { it.nom } })
    }

    @Test
    fun uneChaineVerrouilleeSePasseOuSOuvreAvecLeCode() {
        runBlocking { donnees.regler(REPRISE, OUI) }
        protegee()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreVerrou()
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:C")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreVerrou()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1").assertIsFocused()
        taper("1111")
        attendreMessageCode(phrase(R.string.code_faux, 4))
        taper("0042")
        attendreOuverte("a:B")

        // Reprise au démarrage : le code est redemandé.
        regle.waitUntil(20_000) { runBlocking { donnees.reglage("vues") }?.lines()?.getOrNull(2) == "m:|B" }
        regle.runOnUiThread { lecteur.ouvertes.clear() }
        rouvrirEcrans()
        attendreVerrou()
    }

    @Test
    fun apresCinqErreursLAttenteSAfficheMemeApresUneReouverture() {
        protegee()
        regle.allerAuxReglages()
        regle.cliquer("parental")
        regle.attendre("code-1").assertIsFocused()
        repeat(5) { taper("9999") }
        val attente = phrase(R.string.code_attente, 60)
        attendreMessageCode(attente)
        regle.onNodeWithTag("code-1").assertDoesNotExist()
        regle.cliquer("code-oublie")
        regle.attendre("code-aide")
        regle.cliquer("aide-fermer")

        rouvrirEcrans()
        regle.allerAuxReglages()
        regle.cliquer("parental")
        attendreMessageCode(attente)
        depuisDemarrage += 60_000
        regle.attendre("code-1")
        taper("0042")
        regle.attendre("changer-code")
        regle.attendre("verrou-0").assertTextContains("B", substring = true)

        // Nouveau code, puis libération.
        regle.cliquer("changer-code")
        taper("5678")
        taper("5678")
        regle.attendre("verrou-0")
        regle.cliquer("verrou-0")
        regle.attendre("aucun-verrou")
        assertTrue(runBlocking { services.parental.essayer("5678") } is Reponse.Bon)
    }

    @Test
    fun supprimerUneListeDemandeLeCodeSIlResteUnVerrou() {
        protegee()
        val autre = ajouter("Autre", "Z/Info/1")
        regle.allerAuxListes()
        regle.cliquer("liste-$autre")
        regle.cliquer("supprimer")
        regle.cliquer("confirmer")
        regle.attendre("saisie-code")
        assertEquals(2, runBlocking { donnees.listes().size })
        taper("0042")
        regle.waitUntil(20_000) { runBlocking { donnees.listes().size } == 1 }
    }

    @Test
    fun unVerrouPosePendantLaLectureTientMemeSiLaListeAChange() {
        val chaines = arrayOf("A/Info/1", "B/Info/2")
        val liste = ajouter("Une", *chaines)
        runBlocking { services.parental.choisir("0042", null) }
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        remplir(liste, *chaines)
        commander("options")
        regle.attendre("action-verrou").performClick()
        regle.waitUntil(20_000) { runBlocking { donnees.nombreVerrous() } == 1 }
        val verrou = phrase(R.string.lecture_verrou)
        regle.waitUntil(20_000) {
            runCatching { regle.onNodeWithTag("message-lecture").assertTextContains(verrou) }.isSuccess
        }
        assertFalse(lecteur.ouvert)
    }

    /** Le fournisseur range la chaîne dans un groupe verrouillé pendant qu'elle se regarde. */
    @Test
    fun uneMiseAJourQuiVerrouilleLaChaineDemandeLeCode() {
        val liste = ajouter("Une", "A/Info/1", "B/Nuit/2")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquerGroupe(liste, "Nuit", Genre.VERROU, true)
        }
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        // Une mise à jour qui ne change rien pour elle ne la coupe pas.
        remplir(liste, "A/Info/1", "B/Nuit/2", "C/Info/3")
        Thread.sleep(500)
        regle.waitForIdle()
        assertTrue(lecteur.ouvert)
        remplir(liste, "A/Nuit/1", "B/Nuit/2")
        attendreVerrou()
        assertFalse(lecteur.ouvert)
        assertEquals(listOf("a:A"), lecteur.ouvertes)
    }

    @Test
    fun verrouillerUneAutreChaineNeTouchePasACelleQuiJoue() {
        val liste = ajouter("Une", "A/Info/1", "B/Info/2")
        runBlocking { services.parental.choisir("0042", null) }
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        regle.attendre("chaines")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("action-verrou").performClick()
        regle.waitUntil(20_000) { runBlocking { donnees.nombreVerrous() } == 1 }
        regle.attendre("chaines")
        assertTrue(runBlocking { donnees.chaines(liste, 1, 1).single().verrouillee })
        assertEquals(listOf("a:A"), lecteur.ouvertes)
        assertTrue(lecteur.ouvert)
    }

    @Test
    fun ajouterUneListeDemandeLeCodeTantQuUnVerrouExiste() {
        protegee()
        regle.allerAuxListes()
        regle.cliquer("ajouter")
        regle.attendre("code-1").assertIsFocused()
        regle.onNodeWithTag("type-M3U").assertDoesNotExist()
        taper("0042")
        regle.attendre("type-FICHIER")
        // Le même code vaut pour la suite de cet ajout, puis plus.
        regle.cliquer("type-FICHIER")
        regle.attendre("fichier")
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("type-FICHIER")
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.cliquer("ajouter")
        regle.attendre("code-1")
    }

    @Test
    fun changerLeContenuDUneAutreListeDemandeAussiLeCode() {
        protegee()
        val autre = ajouter("Autre", "Z/Info/1")
        assertFalse(runBlocking { misesAJour.ressaisir(autre, Acces.Fichier, { "#EXTM3U".byteInputStream() }) })
        regle.allerAuxListes()
        regle.cliquer("liste-$autre")
        regle.cliquer("mettre-a-jour")
        regle.attendre("code-1").assertIsFocused()
        regle.onNodeWithTag("fichier").assertDoesNotExist()
        taper("0042")
        regle.attendre("fichier")
    }

    @Test
    fun leCodeDUnAjoutNeVautPlusApresUnPassageEnArrierePlan() {
        protegee()
        regle.allerAuxListes()
        regle.cliquer("ajouter")
        regle.attendre("code-1")
        taper("0042")
        regle.attendre("type-M3U")
        val scenario = regle.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        regle.attendre("code-1")
        regle.onNodeWithTag("type-M3U").assertDoesNotExist()
    }

    /** Les films marqués adultes n'ont que le code pour les protéger : aucun verrou n'est posé. */
    @Test
    fun leCodeSeulProtegeDejaLesListes() {
        val liste = ajouter("Une", "A/Info/1")
        val autre = ajouter("Autre", "Z/Info/1")
        assertFalse(runBlocking { donnees.accordRequis() })
        assertTrue(runBlocking { misesAJour.supprimer(autre) })
        val accord = runBlocking { services.parental.choisir("0042", null)!! }
        assertEquals(0, runBlocking { donnees.nombreVerrous() })
        assertTrue(runBlocking { donnees.accordRequis() })
        assertFalse(runBlocking { misesAJour.supprimer(liste) })
        assertFalse(runBlocking { misesAJour.ressaisir(liste, Acces.Fichier, { "#EXTM3U".byteInputStream() }) })

        commencer()
        regle.allerAuxListes()
        regle.cliquer("ajouter")
        regle.attendre("code-1").assertIsFocused()
        regle.onNodeWithTag("type-M3U").assertDoesNotExist()
        taper("0042")
        regle.attendre("type-M3U")
        assertTrue(runBlocking { misesAJour.supprimer(liste, accord) })
    }
}
