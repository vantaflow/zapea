package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.listes.Genre
import app.zapea.tv.ecrans.GRAND
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** La liste des chaînes, par-dessus l'image ou sans vidéo. */
@RunWith(AndroidJUnit4::class)
class EcranListeTest : EssaiGuide() {
    private val surTele get() = contexte.resources.configuration.screenWidthDp >= 720

    private fun textes(nom: String): List<String> =
        regle.onAllNodesWithTag(nom).fetchSemanticsNodes().map { noeud ->
            val lus = noeud.config.getOrNull(SemanticsProperties.Text)
            lus.orEmpty().joinToString { it.text }
        }

    /** Tout ce qui est écrit ou dit à l'écran, même caché au lecteur d'écran. */
    private fun toutLu(): String {
        val tous = regle.onAllNodes(SemanticsMatcher("tout") { true }, useUnmergedTree = true)
        return tous.fetchSemanticsNodes().joinToString("\n") { noeud ->
            val textes = noeud.config.getOrNull(SemanticsProperties.Text)
            val dits = noeud.config.getOrNull(SemanticsProperties.ContentDescription)
            (textes.orEmpty().map { it.text } + dits.orEmpty()).joinToString()
        }
    }

    private fun marques(): Int {
        val vues = regle.onAllNodesWithTag("chaine-en-cours", useUnmergedTree = true)
        return vues.fetchSemanticsNodes().size
    }

    /** Une chaîne en lecture, puis la liste par-dessus. */
    private fun ouvrirSurLImage(adresse: String = "a:A") {
        regle.attendre("chaines").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte(adresse)
        regle.attendre("video")
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        regle.attendre("chaines").assertIsFocused()
    }

    private fun attendreVideo() {
        regle.attendre("video")
        regle.waitUntil(20_000) { !regle.onAllNodesPresent("chaines") }
    }

    @Test
    fun lImageContinueEtRienNeSOuvre() {
        ajouter("Une", "A/Info/1", "B/Info/2", "C/Sport/3")
        commencer()
        ouvrirSurLImage()
        attendreTexte("vous-regardez", "A")
        regle.onNodeWithTag("voile").assertDoesNotExist()
        regle.controlerLesNoms("liste")
        if (surTele) {
            // La moitié gauche au plus, et sept lignes.
            val liste = regle.onNodeWithTag("chaines").fetchSemanticsNode()
            val ecran = regle.onRoot().fetchSemanticsNode()
            assertTrue("${liste.boundsInRoot}", liste.boundsInRoot.right <= ecran.boundsInRoot.width / 2)
        }
        // Parcourir chaînes et groupes ne touche pas à la vidéo.
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreAnnonce("B")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT, fois = 2)
        attendreAnnonce("Sport (1)")
        assertEquals(listOf("a:A"), lecteur.ouvertes)
        assertEquals(0, lecteur.fermetures)
        assertTrue(lecteur.ouvert)
    }

    @Test
    fun laChaineEnCoursEstMarquee() {
        ajouter("Une", "A/Info/1", "B/Info/2")
        commencer()
        regle.attendre("chaine-choisi")
        assertEquals("rien ne joue encore", 0, marques())
        ouvrirSurLImage()
        assertEquals(1, marques())
        // Choisie ou non, elle garde sa marque, et elle seule.
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreAnnonce("B")
        assertEquals(1, marques())
        val enCours = phrase(R.string.chaine_en_cours)
        assertEquals(listOf("A, $enCours"), textes("chaine"))
    }

    @Test
    fun choisirOuvreEtFerme() {
        ajouter("Une", "A/Info/1", "B/Info/2", "C/Info/3")
        commencer()
        ouvrirSurLImage()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:B")
        attendreVideo()

        // À la souris : par le bandeau, puis une ligne de la liste.
        regle.souris("video")
        regle.souris("liste")
        regle.attendre("chaines")
        attendreAnnonce("B")
        assertEquals(2, textes("chaine").size)
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        regle.souris("chaine-choisi")
        attendreOuverte("a:C")
        attendreVideo()
        assertEquals(listOf("a:A", "a:B", "a:C"), lecteur.ouvertes)
        assertFalse(lecteur.doublee)
    }

    @Test
    fun retourNeChangeRien() {
        ajouter("Une", "A/Info/1", "B/Info/2", "C/Info/3")
        commencer()
        ouvrirSurLImage()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN, fois = 2)
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreVideo()

        // Rouverte, elle montre de nouveau la chaîne regardée. À la souris, un clic sur ce qu'on regarde la ferme.
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        attendreAnnonce("A, ")
        regle.souris("vous-regardez")
        attendreVideo()
        if (surTele) {
            appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
            regle.attendre("chaines")
            regle.souris("retour-video")
            attendreVideo()
        }
        // Choisir la chaîne déjà ouverte ne la rouvre pas non plus.
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        regle.attendre("chaines").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreVideo()
        assertEquals(listOf("a:A"), lecteur.ouvertes)
        assertEquals(0, lecteur.fermetures)
    }

    @Test
    fun leProgrammeEtSaProgressionSeVoient() {
        ajouter("Une", "A/Info/1/a", "B/Info/2/b", "C/Info/3")
        guide("a", "b")
        commencer()
        ouvrirSurLImage()
        attendreTexte("fiche-titre", "Émission 2 de a")
        attendreTexte("fiche-suivant", "Émission 3 de a")
        regle.waitUntil(20_000) { textes("chaine") == listOf("B, Émission 2 de b", "C") }
        // Une demi-heure sur une heure ; rien pour la chaîne dont on ne sait rien.
        val parts =
            regle.onAllNodesWithTag("chaine").fetchSemanticsNodes().map {
                it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current
            }
        assertEquals(0.5f, parts[0]!!, 0.02f)
        assertEquals(null, parts[1])
        attendreAnnonce("Émission 2 de a")

        // Sans programme connu, le nom prend sa place.
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN, fois = 2)
        attendreTexte("fiche-titre", "C")
        regle.onNodeWithTag("fiche-suivant").assertDoesNotExist()
    }

    /** Sans vidéo, l'horaire et le résumé prennent la place de l'image. */
    @Test
    fun sansVideoLeResumeSeLit() {
        ajouter("Une", "A/Info/1/a", "B/Info/2")
        guide("a")
        commencer()
        attendreTexte("fiche-titre", "Émission 2 de a")
        regle.onNodeWithTag("vous-regardez").assertDoesNotExist()
        if (!surTele) return
        attendreTexte("fiche-resume", "Un résumé inventé.")
        regle.attendre("fiche-horaire")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        regle.waitUntil(20_000) { !regle.onAllNodesPresent("fiche-resume") }
    }

    @Test
    fun lesGroupesSeParcourentDeCote() {
        ajouter("Une", "A/Info/1", "B/Info/2", "C/Sport/3")
        commencer()
        regle.attendre("chaines").assertIsFocused()
        // De côté, le groupe change et sa première chaîne est choisie.
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreAnnonce("A, ${phrase(R.string.groupe_nombre, "Info", 2)}")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        // Une touche maintenue s'arrête à la première ligne ; un nouvel appui va à l'onglet.
        appuyerLong(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(annonce(), annonce().contains("A,"))
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals(phrase(R.string.groupe_nombre, "Info", 2), annonce())
        // Depuis les onglets, on y reste ; bas ou OK rend les chaînes.
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(phrase(R.string.groupe_nombre, "Sport", 1), annonce())
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreAnnonce("C")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreAnnonce("C")
        assertEquals(emptyList<String>(), lecteur.ouvertes)

        // À la souris, un clic sur un onglet suffit.
        regle.souris("groupe")
        attendreAnnonce("A, ${phrase(R.string.groupe_nombre, "Info", 2)}")
        // « ⋮ » ouvre les actions de la chaîne choisie, sans la lancer.
        regle.souris("ligne-options")
        regle.attendre("action-favori")
        assertEquals(emptyList<String>(), lecteur.ouvertes)
    }

    @Test
    fun chaqueEtatSeDitEtLeTitreVerrouilleNeSortPas() {
        lecteur.panne = { if (it == "a:P") Panne.RESEAU else null }
        val liste = ajouter("Une", "A/Info/1", "Secrète/Info/2/b", "P/Info/3")
        guide("b")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquer(donnees.chaines(liste, 1, 1).single(), Genre.VERROU, true)
        }
        commencer()
        ouvrirSurLImage()
        // Verrouillée : ni nom, ni programme, choisie ou non, puis le code est demandé.
        val verrouillee = phrase(R.string.chaine_verrouillee)
        val interdits = listOf("Secrète", "Émission")
        assertEquals(listOf(verrouillee, "P"), textes("chaine"))
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreTexte("fiche-titre", verrouillee)
        toutLu().let { lu -> interdits.forEach { assertFalse("$it dans $lu", it in lu) } }
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreTexte("message-lecture", phrase(R.string.lecture_verrou))
        toutLu().let { lu -> interdits.forEach { assertFalse("$it dans $lu", it in lu) } }
        assertEquals(listOf("a:A"), lecteur.ouvertes)

        // En panne : le message et ses boutons, puis la liste, qui le dit aussi.
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        regle.attendre("chaines").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("reessayer").assertIsFocused()
        attendreTexte("message-lecture", phrase(R.string.lecture_muette))
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreTexte("vous-regardez", phrase(R.string.lecture_muette))

        // Hors ligne.
        appuyer(KeyEvent.KEYCODE_DPAD_UP, fois = 2)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.waitUntil(20_000) { lecteur.ouvertes.last() == "a:A" && lecteur.ouvert }
        reseau.value = false
        regle.runOnUiThread { lecteur.emettre(Constat(panne = Panne.RESEAU)) }
        attendreTexte("message-lecture", phrase(R.string.lecture_hors_ligne))
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        regle.attendre("hors-ligne")
        attendreTexte("vous-regardez", phrase(R.string.lecture_hors_ligne))
    }

    /** Les mesures du dessin tiennent dans l'écran d'une télé : sept lignes, entre les marges. */
    @Test
    fun septLignesTiennentEntreLesMarges() {
        ajouter("Une", *Array(20) { "C$it/Info/$it" })
        commencer()
        attendreAnnonce("C0")
        assertEquals(6, textes("chaine").size)
        if (!surTele) return
        val densite = contexte.resources.displayMetrics.density
        val basses = regle.onAllNodesWithTag("chaine").fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
        val ecran = regle.onRoot().fetchSemanticsNode()
        val libre = (ecran.boundsInRoot.bottom - basses) / densite
        assertTrue("sous la dernière ligne : $libre", libre >= GRAND.haut.value)
    }
}
