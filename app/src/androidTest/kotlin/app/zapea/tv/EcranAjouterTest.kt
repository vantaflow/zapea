package app.zapea.tv

import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.m3uFabriquee
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.ecrans.texteEchec
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Les effets passent ici par une file, comme dans l'application. Sans elle, l'outil d'essai plante environ une fois
 * sur sept sous Android 7.1 en fermant cet écran. Ailleurs, cette file ferait tourner sans fin les attentes répétées.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EcranAjouterTest : EssaiEcrans(StandardTestDispatcher()) {
    private val base get() = "localhost:${http.port}"

    private fun allerALaSaisie(type: TypeListe) {
        regle.cliquer("compris")
        regle.cliquer("type-$type")
    }

    private fun drapeaux(): Int {
        val fenetre = regle.activity.window
        return fenetre.attributes.flags
    }

    private fun nomsDesListes() = runBlocking { donnees.listes().map { it.nom } }

    @Test
    fun bienvenueNApparaitQuUneFoisEtResteLisible() {
        val droits = regle.activity.getString(R.string.droits)
        regle.attendre("compris").assertIsFocused()
        regle.onNodeWithText(droits).assertIsDisplayed()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("telephone").assertIsFocused()

        rouvrirEcrans()
        regle.attendre("ajouter")
        regle.onNodeWithTag("compris").assertDoesNotExist()
        regle.allerAuxReglages()
        regle.cliquer("a-propos")
        regle.cliquer("droits")
        regle.onNodeWithText(droits).assertExists()
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("droits").assertIsFocused()
    }

    @Test
    fun uneListeM3uSeTestePuisSEnregistreAuxFleches() {
        reponses["/liste.m3u"] = { ReponseEssai(corps = m3uFabriquee(300)) }
        allerALaSaisie(TypeListe.M3U)
        regle.attendre("adresse").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("adresse-saisie").performTextInput("$base/liste.m3u")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        regle.attendre("nom").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        regle.attendre("tester").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        val valide = regle.activity.getString(R.string.liste_valide, 300, 0)
        regle.attendre("message").assertTextContains(valide)
        assertTrue(nomsDesListes().isEmpty())

        regle.attendre("enregistrer").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("chaines")
        assertEquals(listOf(regle.activity.getString(R.string.nom_propose, 1)), nomsDesListes())
    }

    @Test
    fun unCompteXtreamSAjouteEtSonCodeNeSeVoitPas() {
        reponses["/player_api.php"] = {
            when {
                "live_streams" in it -> texte("[{\"stream_id\":1,\"name\":\"Une\"}]")
                "categories" in it -> texte("[]")
                else -> texte("{\"user_info\":{\"auth\":1}}")
            }
        }
        allerALaSaisie(TypeListe.XTREAM)
        saisir("serveur", base)
        saisir("utilisateur", "moi")
        saisir("code", "FauxCode-visible")
        regle.onNodeWithText("FauxCode-visible", substring = true).assertDoesNotExist()
        saisir("nom", " Salon")
        regle.cliquer("enregistrer")
        regle.attendre("chaines")
        assertEquals(1, nomsDesListes().size)
        assertTrue(nomsDesListes().single().contains("Salon"))
    }

    @Test
    fun unFichierSAjoute() {
        val fichier = File(contexte.cacheDir, "essai.m3u")
        fichier.writeText("#EXTM3U\n#EXTINF:-1,Une\nhttp://x.invalid/1\n")
        selecteur = { Uri.fromFile(fichier) }
        allerALaSaisie(TypeListe.FICHIER)
        regle.cliquer("fichier")
        regle.cliquer("enregistrer")
        regle.attendre("chaines")
        assertEquals(1, nomsDesListes().size)
        fichier.delete()
    }

    @Test
    fun sansSelecteurLAdresseEstProposee() {
        listOf({ throw ActivityNotFoundException() }, { null }).forEach { reponse ->
            selecteur = reponse
            rouvrirEcrans()
            // La base répond après l'ouverture : attendre l'un des deux écrans avant de choisir.
            regle.waitUntil(20_000) { listOf("compris", "ajouter").any(regle::onAllNodesPresent) }
            val premiere = regle.onAllNodesPresent("compris")
            regle.attendre(if (premiere) "compris" else "ajouter").performClick()
            regle.cliquer("type-FICHIER")
            regle.cliquer("fichier")
            verifierMessage(R.string.sans_fichier)
            regle.cliquer("vers-adresse")
            regle.attendre("adresse")
        }
    }

    @Test
    fun annulerNEnregistreRienEtGardeLaSaisie() {
        reponses["/lente"] = { ReponseEssai(corps = Lent()) }
        allerALaSaisie(TypeListe.M3U)
        saisir("adresse", "$base/lente")
        listOf("tester", "enregistrer").forEach { action ->
            regle.cliquer(action)
            regle.attendre("annuler").assertIsFocused()
            appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
            regle.attendre("tester").assertIsFocused()
            regle.attendre("adresse").assertTextContains("$base/lente", substring = true)
        }
        regle.waitUntil(20_000) { nomsDesListes().isEmpty() }
    }

    @Test
    fun chaqueEchecADitSaCauseEtGardeLaSaisie() {
        allerALaSaisie(TypeListe.M3U)
        regle.cliquer("tester")
        verifierMessage(R.string.champs_vides)
        saisir("adresse", "$base/liste.m3u")
        val cas =
            mapOf(
                { ReponseEssai("404 Not Found") } to R.string.echec_introuvable,
                { ReponseEssai("403 Forbidden") } to R.string.echec_refuse,
                { texte("<html>") } to R.string.echec_pas_une_liste,
            )
        cas.forEach { (reponse, attendu) ->
            reponses["/liste.m3u"] = { reponse() }
            regle.cliquer("tester")
            regle.attendre("enregistrer")
            verifierMessage(attendu)
        }
        http.close()
        enLigne = false
        regle.cliquer("tester")
        regle.attendre("enregistrer")
        verifierMessage(R.string.echec_hors_ligne)
        regle.attendre("adresse").assertTextContains("$base/liste.m3u", substring = true)
        CauseEchec.entries.forEach { assertFalse(regle.activity.getString(texteEchec(it)).isBlank()) }
    }

    @Test
    fun lesSecretsSaisisNeLaissentAucuneTrace() {
        val code = "FauxCode${System.nanoTime()}"
        reponses["/player_api.php"] = { texte("{\"user_info\":{\"auth\":0}}") }
        allerALaSaisie(TypeListe.XTREAM)
        val protection = WindowManager.LayoutParams.FLAG_SECURE
        assertEquals(protection, drapeaux() and protection)
        saisir("serveur", base)
        saisir("utilisateur", "quelquun-$code")
        saisir("code", code)
        regle.cliquer("enregistrer")
        regle.attendre("enregistrer")
        verifierMessage(R.string.echec_refuse)
        verifierAucuneTrace(contexte, code)

        val clavierDuCode = claviers.last()
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, clavierDuCode.inputType and InputType.TYPE_MASK_VARIATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val discret = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            assertTrue(claviers.size >= 3 && claviers.all { it.imeOptions and discret != 0 })
        }
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("type-XTREAM").assertIsFocused()
        assertEquals(0, drapeaux() and protection)
    }
}
