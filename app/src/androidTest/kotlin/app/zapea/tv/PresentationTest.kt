package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Genre
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val RETOURS_MAX = 6

/** La nouvelle présentation, écran par écran : des noms, une sélection qui se voit en entier, des bords alignés. */
@RunWith(AndroidJUnit4::class)
class PresentationTest : EssaiFilms() {
    private val entrees =
        listOf("vos-listes", "guides", "lecture", "masquees", "parental", "sauvegarde", "langue", "a-propos")
    private val surTele get() = contexte.resources.configuration.screenWidthDp >= 720

    private fun place(nom: String): Rect = regle.attendre(nom).fetchSemanticsNode().boundsInRoot

    private fun ecran(): Rect {
        val racine = regle.onRoot().fetchSemanticsNode()
        return racine.boundsInRoot
    }

    /** Un élément à moitié caché par le bord serait plus petit que lui-même. */
    private fun SemanticsNode.entier() =
        boundsInRoot.height >= size.height - 1 && boundsInRoot.width >= size.width - 1 && size.height > 0

    /** [protegee] : Android y interdit les captures. */
    private fun verifier(
        ecran: String,
        protegee: Boolean,
    ) {
        try {
            regle.waitUntil(20_000) {
                val choisis = regle.onAllNodes(isFocused()).fetchSemanticsNodes()
                choisis.singleOrNull()?.entier() == true
            }
        } catch (e: Throwable) {
            throw AssertionError("$ecran : sélection absente ou coupée", e)
        }
        regle.controlerLesNoms(ecran)
        if (!protegee) regle.verifierCadre()
    }

    /** Ouvre chaque bouton à la suite, vérifie chaque écran, puis revient aux réglages. */
    private fun visiter(
        vararg boutons: String,
        protegees: Set<String> = emptySet(),
    ) {
        boutons.forEach { bouton ->
            regle.cliquer(bouton)
            regle.waitUntil(20_000) { !regle.onAllNodesPresent(bouton) }
            verifier(bouton, bouton in protegees)
        }
        repeat(RETOURS_MAX) { if (!regle.onAllNodesPresent("a-propos")) appuyer(KeyEvent.KEYCODE_BACK) }
        regle.attendre("a-propos")
    }

    @Test
    fun chaquePageMontreSaSelectionEtSesNoms() {
        val liste = ajouter("Une", "A/Info/1", "B/Info/2", "C/Info/3")
        runBlocking { donnees.marquer(donnees.chaines(liste, 2, 1).single(), Genre.MASQUE, true) }
        commencer()
        regle.allerAuxReglages()
        visiter("vos-listes", "liste-$liste", "supprimer")
        visiter("guides", protegees = setOf("guides"))
        visiter("lecture")
        visiter("masquees")
        visiter("parental")
        val sauvegarde = arrayOf("sauvegarde", "sauvegarder", "voie-telephone")
        visiter(*sauvegarde, protegees = sauvegarde.toSet())
        visiter("langue")
        visiter("a-propos", "droits")
        visiter("vos-listes", "ajouter", "telephone")
        listOf("M3U", "XTREAM", "FICHIER").forEach { type ->
            visiter("vos-listes", "ajouter", "type-$type", protegees = setOf("type-$type"))
        }
    }

    /** Note de la story : « À propos » était passé sous le bord. Même avec trois listes, et sans réseau. */
    @Test
    fun lesReglagesTiennentSansDescendre() {
        listOf("Une", "Deux", "Trois").forEach { ajouter(it, "A/Info/1") }
        commencer()
        reseau.value = false
        regle.allerAuxReglages()
        regle.attendre("hors-ligne")
        regle.attendre("vos-listes").assertIsFocused()
        if (!surTele) return
        val densite = contexte.resources.displayMetrics.density
        val bas = ecran().bottom - 27 * densite
        entrees.forEach { nom ->
            val noeud = regle.attendre(nom).fetchSemanticsNode()
            assertTrue("$nom coupé : ${noeud.boundsInRoot}", noeud.entier())
            assertTrue("$nom : ${noeud.boundsInRoot.bottom} pour $bas", noeud.boundsInRoot.bottom <= bas)
        }
    }

    /** Note de la story : le bouton choisi se décalait vers la gauche. */
    @Test
    fun uneColonneResteAligneeQuandLaSelectionPasse() {
        val liste = ajouter("Une", "A/Info/1")
        commencer()
        regle.allerAuxReglages()
        verifierLaColonne(entrees)
        regle.cliquer("vos-listes")
        verifierLaColonne(listOf("liste-$liste", "delai", "ajouter", "retour"))
        regle.cliquer("ajouter")
        verifierLaColonne(listOf("telephone", "type-M3U", "type-FICHIER", "type-XTREAM", "retour"))
    }

    private fun verifierLaColonne(noms: List<String>) {
        val depart = noms.associateWith { place(it) }
        val bords = depart.values.map { it.left }.toSet()
        assertEquals("$depart", 1, bords.size)
        noms.forEach { nom ->
            regle.attendre(nom).assertIsFocused()
            noms.forEach { assertEquals("$it, $nom choisi", depart[it], place(it)) }
            if (nom != noms.last()) appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        }
    }

    /** Le résumé arrive du fournisseur après l'ouverture : la personne vise déjà un bouton, qui ne doit pas bouger. */
    @Test
    fun laFicheNeBougePasQuandSonResumeArrive() {
        val feu = CountDownLatch(1)
        val resume = "Une histoire assez longue pour plusieurs lignes. ".repeat(40).trim()
        appels["get_vod_info&vod_id=1"] = {
            feu.await(20, TimeUnit.SECONDS)
            val infos = "\"plot\":\"$resume\",\"genre\":\"Drame\",\"rating\":\"7.4\",\"duration_secs\":6720"
            texte("{\"info\":{$infos},\"movie_data\":{}}")
        }
        compte()
        ouvrirFilms()
        attendreGrille("Drames (3)")
        verifier("films", protegee = true)
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("fiche-attente")
        val avant = listOf("film-nom", "fermer").map { place(it) }
        feu.countDown()
        attendreDit("film-resume", "Une histoire")
        attendreDit("film-genre", "Drame")
        attendreDit("film-infos", phrase(R.string.duree_heures, 1, 52))
        assertEquals(avant, listOf("film-nom", "fermer").map { place(it) })
        verifier("fiche", protegee = false)
        // Trop long, il s'arrête avant le bas de l'écran, et avant l'affiche.
        val ecran = ecran()
        val lu = place("film-resume")
        assertTrue("$lu dans $ecran", lu.bottom <= ecran.bottom && (!surTele || lu.right <= ecran.width * 0.65f))
    }

    @Test
    fun unCodeEtLesActionsSontDansUnPanneau() {
        val liste = compte()
        runBlocking { services.parental.choisir("0042", null) }
        ouvrirFilms()
        attendreGrille("Drames (3)")
        appuyer(KeyEvent.KEYCODE_MENU)
        regle.attendre("actions-categorie")
        verifier("actions", protegee = false)
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreGrille("Drames (3)")
        runBlocking { donnees.verrouillerCategorie(categorie(liste, "Drames").id) }
        regle.waitUntil(20_000) { textes("titre-choisi") == listOf(phrase(R.string.titre_verrouille)) }
        // Verrouillée, la carte dit seulement qu'elle l'est, et sa teinte ne trahit pas le titre.
        regle.cliquer("titre-choisi")
        regle.attendre("code-1").assertIsFocused()
        verifier("code", protegee = false)
        val choisi = regle.onAllNodes(isFocused()).fetchSemanticsNodes().single()
        assertEquals("code-1", choisi.config.getOrNull(SemanticsProperties.TestTag))
    }
}
