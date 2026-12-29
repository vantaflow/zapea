package app.zapea.tv

import android.content.ActivityNotFoundException
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Genre
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Reponse
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.Future

private const val MOT = "FauxMotDePasse"

@RunWith(AndroidJUnit4::class)
class EcranSauvegardeTest : EssaiTele() {
    private val fichier = File(contexte.cacheDir, "essai.zapea")
    private val fil = Executors.newCachedThreadPool()

    @After
    fun nettoyer() {
        fichier.delete()
        fil.shutdownNow()
    }

    private fun lu(nom: String): String {
        val noeud = regle.attendre(nom).fetchSemanticsNode()
        val textes = noeud.config.getOrNull(SemanticsProperties.Text).orEmpty()
        return textes.joinToString("") { it.text }
    }

    private fun attendreLu(
        nom: String,
        texte: String,
    ) = regle.waitUntil(60_000) {
        runCatching { regle.onNodeWithTag(nom).assertTextContains(texte, substring = true) }.isSuccess
    }

    private fun taper(code: String) = code.forEach { appuyer(KeyEvent.KEYCODE_0 + it.digitToInt()) }

    private fun ouvrir() {
        regle.allerAuxReglages()
        regle.cliquer("sauvegarde")
        regle.attendre("sauvegarder").assertIsFocused()
    }

    private fun motDePasse(
        mot: String = MOT,
        encore: String? = mot,
    ) {
        saisir("mot", mot)
        if (encore != null) saisir("mot-confirmation", encore)
        regle.cliquer("continuer")
    }

    /** Sauvegarde faite par l'écran, dans un fichier. */
    private fun sauvegarder(message: String = phrase(R.string.sauvegarde_faite)) {
        selecteur = { Uri.fromFile(fichier.also { it.createNewFile() }) }
        regle.cliquer("sauvegarder")
        regle.cliquer("voie-fichier")
        motDePasse()
        attendreLu("message", message)
    }

    private fun restaurer() {
        selecteur = { Uri.fromFile(fichier) }
        regle.cliquer("restaurer")
        regle.cliquer("voie-fichier")
        motDePasse(encore = null)
    }

    /** Joue le téléphone ; rend le code HTTP et le contenu. */
    private fun telephone(
        chemin: String,
        corps: ByteArray = ByteArray(0),
    ): Future<Pair<Int, ByteArray>> {
        val base = lu("adresse-telephone").removeSuffix("/")
        val code = lu("code-telephone").filter { it.isDigit() }
        return fil.submit<Pair<Int, ByteArray>> {
            val envoi = URL("$base$chemin").openConnection() as HttpURLConnection
            envoi.doOutput = true
            envoi.setFixedLengthStreamingMode(corps.size)
            envoi.setRequestProperty("Content-Type", "application/octet-stream")
            envoi.setRequestProperty("X-Code", code)
            envoi.outputStream.use { it.write(corps) }
            val etat = envoi.responseCode
            etat to if (etat == 200) envoi.inputStream.use { it.readBytes() } else ByteArray(0)
        }
    }

    /** L'écran n'avance que si l'essai le laisse vivre : attendre sans rien bloquer. */
    private fun recu(reponse: Future<Pair<Int, ByteArray>>): Pair<Int, ByteArray> {
        regle.waitUntil(60_000) { reponse.isDone }
        return reponse.get()
    }

    @Test
    fun uneBoxNeuveRetrouveToutDepuisLAccueil() {
        val liste = ajouter("Une", "A/Info/1", "B/Info/2")
        runBlocking {
            donnees.marquerFavori(donnees.chaines(liste, 1, 1).single().id, true)
            donnees.regler("langue", "fr")
        }
        commencer()
        ouvrir()
        regle.attendre("derniere").assertTextContains("Aucune sauvegarde")
        regle.attendre("avis")
        sauvegarder(message = "terminée et vérifiée")
        regle.attendre("derniere").assertTextContains("essai.zapea", substring = true)
        verifierAucuneTrace(contexte, MOT)

        // Comme sur une box neuve : plus rien, et l'écran de bienvenue.
        runBlocking {
            donnees.supprimer(liste)
            listOf("langue", "droits_acceptes", "derniere_sauvegarde").forEach { donnees.regler(it, null) }
        }
        rouvrirEcrans()
        regle.cliquer("compris-restaurer")
        restaurer()
        regle.attendre("accueil")
        val revenue = runBlocking { donnees.listes().single { it.prete } }
        assertEquals(2, revenue.chaines)
        assertEquals(listOf("B"), runBlocking { donnees.favoris(revenue.id) }.map { it.nom })
        // La langue de la sauvegarde s'applique sans redémarrer.
        attendreLu("ouvrir-reglages", "Réglages")
        verifierAucuneTrace(contexte, MOT)
    }

    @Test
    fun remplacerSAnnonceSeConfirmeEtDemandeLeCode() {
        ajouter("Avant", "A/Info/1")
        commencer()
        ouvrir()
        sauvegarder()
        val autre = ajouter("Après", "C/Info/3", "D/Info/4")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquer(donnees.chaines(autre, 0, 1).single(), Genre.VERROU, true)
        }
        // Avec un verrou, sauvegarder demande aussi le code.
        regle.cliquer("sauvegarder")
        regle.attendre("code-1").assertIsFocused()
        regle.cliquer("code-annuler")

        restaurer()
        attendreLu("remplace", phrase(R.string.sauvegarde_contenu, 2, 0, 0, 1, 0, 0, 0))
        regle.attendre("retour").assertIsFocused()
        regle.cliquer("retour")
        assertEquals(listOf("Avant", "Après"), noms())

        restaurer()
        regle.waitUntil(60_000) { regle.onAllNodesPresent("remplacer") }
        regle.cliquer("remplacer")
        regle.attendre("code-1").assertIsFocused()
        taper("1111")
        attendreLu("code-message", phrase(R.string.code_faux, 4))
        assertEquals(listOf("Avant", "Après"), noms())
        taper("0042")
        regle.attendre("accueil")
        assertEquals(listOf("Avant"), noms())
    }

    private fun noms() = runBlocking { donnees.listes().filter { it.prete }.map { it.nom } }

    @Test
    fun unCodeOublieSeRemplaceSurUneBoxNeuve() {
        val liste = ajouter("Une", "A/Info/1")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquer(donnees.chaines(liste, 0, 1).single(), Genre.VERROU, true)
        }
        commencer()
        ouvrir()
        regle.cliquer("sauvegarder")
        regle.attendre("code-1")
        taper("0042")
        selecteur = { Uri.fromFile(fichier.also { it.createNewFile() }) }
        regle.cliquer("voie-fichier")
        motDePasse()
        attendreLu("message", phrase(R.string.sauvegarde_faite))

        runBlocking {
            donnees.supprimer(liste)
            donnees.regler("parental_code", null)
        }
        restaurer()
        regle.waitUntil(60_000) { regle.onAllNodesPresent("garder-code") }
        regle.cliquer("choisir-code")
        regle.attendre("code-1").assertIsFocused()
        taper("1234")
        taper("1234")
        regle.attendre("accueil")
        runBlocking {
            assertEquals(1, donnees.nombreVerrous())
            assertTrue(Parental(donnees).essayer("0042") is Reponse.Faux)
            assertTrue(Parental(donnees).essayer("1234") is Reponse.Bon)
        }
    }

    @Test
    fun sansSelecteurToutPasseParLeTelephone() {
        ajouter("Une", "A/Info/1", "B/Info/2")
        commencer()
        ouvrir()
        selecteur = { throw ActivityNotFoundException() }
        regle.cliquer("restaurer")
        regle.cliquer("voie-fichier")
        attendreLu("message", phrase(R.string.sauvegarde_sans_fichier))
        regle.attendre("voie-telephone").assertIsFocused()
        regle.cliquer("retour")

        regle.cliquer("sauvegarder")
        regle.cliquer("voie-telephone")
        motDePasse()
        regle.attendre("qr")
        val (etat, sauvegarde) = recu(telephone("/sauvegarde"))
        assertEquals(200, etat)
        assertTrue(sauvegarde.decodeToString(0, 8) == "ZAPEASAV")
        attendreLu("message", phrase(R.string.sauvegarde_faite_telephone))

        regle.cliquer("restaurer")
        regle.cliquer("voie-telephone")
        motDePasse(encore = null)
        regle.attendre("qr")
        val envoi = telephone("/restaurer", sauvegarde)
        regle.waitUntil(60_000) { regle.onAllNodesPresent("remplacer") }
        assertEquals(200, recu(envoi).first)
        regle.cliquer("remplacer")
        regle.attendre("accueil")
        assertEquals(listOf("Une"), noms())
        verifierAucuneTrace(contexte, MOT)
    }

    @Test
    fun uneListeIllisibleSeDitAussiParLeTelephone() {
        val liste = ajouter("Une", "A/Info/1")
        executer("UPDATE liste SET acces = x'00' WHERE id = $liste")
        commencer()
        ouvrir()
        regle.cliquer("sauvegarder")
        regle.cliquer("voie-telephone")
        motDePasse()
        regle.attendre("qr")
        assertEquals(200, recu(telephone("/sauvegarde")).first)
        attendreLu("message", phrase(R.string.sauvegarde_incomplete_telephone))
    }

    @Test
    fun uneOperationEnCoursSeDit() {
        commencer()
        ouvrir()
        // Un tube : la lecture attend tant que rien n'y est écrit.
        fichier.delete()
        Os.mkfifo(fichier.path, OsConstants.S_IRUSR or OsConstants.S_IWUSR)
        restaurer()
        attendreLu("avancement", phrase(R.string.sauvegarde_preparation))
        regle.attendre("annuler")
        fil.submit { fichier.outputStream().use { it.write("#EXTM3U\n".repeat(20).toByteArray()) } }
        attendreLu("message", phrase(R.string.sauvegarde_etranger))
    }

    @Test
    fun chaqueRefusSeDitEtNeChangeRien() {
        ajouter("Une", "A/Info/1")
        commencer()
        ouvrir()
        reseau.value = false
        regle.attendre("hors-ligne")
        regle.cliquer("sauvegarder")
        regle.cliquer("voie-fichier")
        motDePasse("7lettre")
        attendreLu("message", phrase(R.string.sauvegarde_mot_court))
        saisir("mot", "8lettres")
        regle.cliquer("continuer")
        attendreLu("message", phrase(R.string.sauvegarde_mots_differents))
        assertFalse(lu("mot").contains("lettre"))

        // Dossier absent : l'appareil refuse l'emplacement.
        selecteur = { Uri.fromFile(File(contexte.cacheDir, "absent/essai.zapea")) }
        saisir("mot-confirmation", "8lettres")
        regle.cliquer("continuer")
        attendreLu("message", phrase(R.string.sauvegarde_emplacement))

        fichier.writeText("#EXTM3U\n".repeat(20))
        restaurer()
        attendreLu("message", phrase(R.string.sauvegarde_etranger))
        assertEquals(listOf("Une"), noms())
    }

    @Test
    fun unFichierDejaRempliNEstRemplaceQuApresAvertissement() {
        ajouter("Une", "A/Info/1")
        commencer()
        ouvrir()
        fichier.writeText("à garder")
        selecteur = { Uri.fromFile(fichier) }
        regle.cliquer("sauvegarder")
        regle.cliquer("voie-fichier")
        motDePasse()
        regle.attendre("existe")
        regle.attendre("autre-fichier").assertIsFocused()
        assertEquals("à garder", fichier.readText())
        regle.cliquer("ecraser")
        attendreLu("message", phrase(R.string.sauvegarde_faite))
        assertEquals("ZAPEASAV", fichier.readBytes().decodeToString(0, 8))
    }
}
