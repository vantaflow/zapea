package app.zapea.tv

import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class EcranReglagesTest : EssaiTele() {
    private fun lue(
        nom: String,
        texte: String,
    ) = regle.waitUntil(20_000) {
        runCatching { regle.onNodeWithTag(nom).assertTextContains(texte, substring = true) }.isSuccess
    }

    private fun lireEtat(liste: Long): String {
        val noeud = regle.onNodeWithTag("etat-liste-$liste").fetchSemanticsNode()
        return noeud.config[SemanticsProperties.Text].joinToString { it.text }
    }

    @Test
    fun toutEstAtteintAuxFlechesEtLaSelectionEstRetrouvee() {
        ajouter("Une", "A/Info/1")
        commencer()
        regle.allerAuxReglages()
        val entrees =
            listOf("vos-listes", "guides", "lecture", "masquees", "parental", "sauvegarde", "langue", "a-propos")
        entrees.forEach { nom ->
            regle.attendre(nom).assertIsFocused()
            appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
            regle.waitUntil(20_000) { !regle.onAllNodesPresent("a-propos") }
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.attendre(nom).assertIsFocused()
            if (nom != entrees.last()) appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        }
    }

    @Test
    fun laLangueChangePartoutEtReste() {
        ajouter("Une", "A/Info/1")
        commencer()
        regle.allerAuxReglages()
        regle.cliquer("langue")
        regle.cliquer("langue-francais")
        regle.onNodeWithText("Langue").assertIsDisplayed()
        appuyer(KeyEvent.KEYCODE_BACK)
        lue("parental", "Contrôle parental")

        // L'émulateur est en anglais : le français ne peut revenir que s'il a été gardé.
        rouvrirEcrans()
        lue("ouvrir-reglages", "Réglages")
        regle.allerAuxReglages()
        regle.cliquer("langue")
        regle.cliquer("langue-anglais")
        appuyer(KeyEvent.KEYCODE_BACK)
        lue("parental", "Parental control")

        rouvrirEcrans()
        lue("ouvrir-reglages", "Settings")
        // Les protections de l'écran passent par l'activité : elles doivent survivre au changement de langue.
        regle.allerAuxListes()
        regle.cliquer("ajouter")
        regle.cliquer("type-M3U")
        regle.attendre("adresse")
        val drapeaux = regle.activity.window.attributes.flags
        assertTrue(drapeaux and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    @Test
    fun versionLicencesEtDroitsSeLisentJusquAuBout() {
        ajouter("Une", "A/Info/1")
        commencer()
        regle.allerAuxReglages()
        regle.cliquer("a-propos")
        lue("version", BuildConfig.VERSION_NAME)
        regle.cliquer("licences")
        regle.attendre("long-texte").assertIsFocused()
        lue("long-texte", "END OF TERMS AND CONDITIONS")
        lue("long-texte", "androidx.media3")
        // Les flèches défilent jusqu'au bout, puis mènent au bouton.
        repeat(200) {
            if (runCatching { regle.onNodeWithTag("retour").assertIsFocused() }.isFailure) {
                appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
            }
        }
        regle.onNodeWithTag("retour").assertIsFocused()
    }

    /** En un seul bloc, un journal plein arrêtait Android 7.1. */
    @Test
    fun unJournalPleinSOuvre() {
        val ligne = "2026-01-01 00:00:00 Lecture : " + "panne inventée, assez longue pour deux lignes, ".repeat(3)
        val fichier = File(contexte.cacheDir, "essai-journal.txt")
        // Sous la taille où le journal se raccourcit, avec une ligne démesurée à la fin.
        val lignes = (1..230).map { "$ligne n° $it" } + "a".repeat(9_000)
        fichier.writeText(lignes.joinToString("\n", postfix = "\n"))
        ajouter("Une", "A/Info/1")
        commencer()
        regle.allerAuxReglages()
        regle.cliquer("a-propos")
        regle.cliquer("journal")
        lue("long-texte", "n° 230")
        lue("long-texte", "n° 32")
    }

    @Test
    fun leJournalMontreLesPannesSansAdresseNiIdentifiant() {
        val code = "FauxCode${System.nanoTime()}"
        val base = "http://localhost:${http.port}"
        runBlocking {
            listOf("401 Refus", "503 Panne").forEach { etat ->
                reponses["/$code"] = { ReponseEssai(etat) }
                importateur.tester(Acces.M3u("$base/$code?user=quelquun"))
            }
        }
        // Ligne laissée par une version qui ne filtrait pas.
        File(contexte.cacheDir, "essai-journal.txt").appendText("2026-01-01 Échec http://ancien.invalid/$code/1.ts\n")
        ajouter("Une", "A/Info/1")
        commencer()
        regle.allerAuxReglages()
        regle.cliquer("a-propos")
        regle.cliquer("journal")
        lue("long-texte", "échec")
        val noeud = regle.onNodeWithTag("long-texte").fetchSemanticsNode()
        val texte = noeud.config.toString()
        listOf(code, "quelquun", "localhost", "ancien.invalid").forEach { assertFalse(it, texte.contains(it)) }
    }

    @Test
    fun unVerrouResteSansChaineEstSignale() {
        val liste = ajouter("Une", "A/Info/1", "B/Info/2")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquer(donnees.chaines(liste, 0, 1).single(), Genre.VERROU, true)
        }
        commencer()
        regle.allerAuxReglages()
        lue("parental", phrase(R.string.controle_parental))
        remplir(liste, "B/Info/2")
        lue("parental", phrase(R.string.controle_a_revoir, 1))
    }

    @Test
    fun uneMiseAJourEnCoursSeDitDansLesReglages() {
        reponses["/lent"] = { ReponseEssai(corps = Lent()) }
        val liste = runBlocking { donnees.ajouterListe("Lente", Acces.M3u("http://localhost:${http.port}/lent")) }
        remplir(liste, "A/Info/1")
        commencer()
        regle.allerAuxReglages()
        val enCours = phrase(R.string.etat_en_cours_gardee, 0, "").substringBefore(';').trim()
        misesAJour.lancer(liste)
        lue("etat-liste-$liste", enCours)
        runBlocking { misesAJour.annuler(liste) }
        // Annulée, elle ne se dit plus.
        regle.waitUntil(20_000) { !runCatching { lireEtat(liste) }.getOrDefault(enCours).contains(enCours) }
    }

    @Test
    fun chaqueListeDitSonEtatEtSaCause() {
        commencer()
        regle.allerAuxReglages()
        regle.attendre("aucune-liste")
        val une = ajouter("Une", "A/Info/1")
        val deux = ajouter("Deux", "B/Info/2")
        runBlocking { donnees.noterEchec(deux, CauseEchec.REFUSE) }
        lue("etat-liste-$une", "Une")
        lue("etat-liste-$deux", phrase(R.string.echec_refuse))
        reseau.value = false
        regle.attendre("hors-ligne")

        // Hors ligne, la mise à jour le dit et ne part pas.
        var demandes = 0
        reponses["/l"] = { texte("#EXTM3U\n").also { demandes++ } }
        val trois = runBlocking { donnees.ajouterListe("Trois", Acces.M3u("http://localhost:${http.port}/l")) }
        remplir(trois, "C/Info/3")
        regle.cliquer("vos-listes")
        regle.cliquer("liste-$trois")
        lue("mettre-a-jour", phrase(R.string.mise_a_jour_hors_ligne))
        regle.cliquer("mettre-a-jour")
        assertEquals(0, demandes)
    }
}
