package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.essai.guideXmltv
import app.zapea.coeur.guide.Cadre
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Genre
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val MINUTE = 60_000L

@RunWith(AndroidJUnit4::class)
class EcranGuideTest : EssaiGuide() {
    @Test
    fun laGrilleSOuvreMaintenantEtLanceLaChaine() {
        ajouter("Une", "A/Info/1/a", "B/Info/2/b", "C/Sport/3/c")
        guide("a", "b", "c")
        commencer()
        regle.attendre("chaines").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        // La fiche de la chaîne choisie, dès la liste.
        attendreTexte("fiche-titre", "Émission 2 de a")
        attendreTexte("fiche-suivant", "Émission 3 de a")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreTexte("fiche-titre", "Émission 2 de b")

        ouvrirGuide()
        regle.attendre("grille").assertIsFocused()
        attendreTexte("grille", "Émission 2 de b")
        attendreTexte("fiche-resume", "Un résumé inventé.")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreTexte("grille", "Émission 2 de a")

        // À venir : rien ne se lance tout seul.
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreTexte("fiche-titre", "Émission 3 de a")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("programme-regarder").assertIsFocused()
        assertEquals(emptyList<String>(), lecteur.ouvertes)
        regle.attendre("programme-maintenant").performClick()
        attendreTexte("grille", "Émission 2 de a")
        regle.attendre("grille").assertIsFocused()

        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:A")
        attendreTexte("fiche-titre", "Émission 2 de a")
        // Le zapping reste dans le groupe d'où venait le guide.
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:B")
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        attendreOuverte("a:A")

        // Ouvrir puis fermer le guide ne coupe pas la vidéo.
        val ouvertes = lecteur.ouvertes.size
        commander("guide")
        attendreTexte("grille", "Émission 2 de a")
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("video")
        assertEquals(ouvertes, lecteur.ouvertes.size)
        assertTrue(lecteur.ouvert)
    }

    @Test
    fun uneChaineVerrouilleeNeDitRienEtDemandeLeCode() {
        val liste = ajouter("Une", "A/Info/1/a", "B/Info/2/b", "M/Info/3/b")
        guide("a", "b")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquer(donnees.chaines(liste, 2, 1).single(), Genre.MASQUE, true)
        }
        commencer()
        regle.attendre("chaines")
        ouvrirGuide()
        attendreTexte("grille", "Émission 2 de a")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreTexte("grille", "Émission 2 de b")
        // La chaîne masquée n'est pas dans la grille.
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreTexte("grille", "B")

        // Verrou posé pendant que le guide est ouvert : le titre disparaît.
        runBlocking { donnees.marquer(donnees.chaines(liste, 1, 1).single(), Genre.VERROU, true) }
        attendreTexte("grille", phrase(R.string.programme_masque))
        attendreTexte("fiche-titre", phrase(R.string.programme_masque))
        assertFalse(lue("grille").contains("Émission") || lue("grille").contains("B,"))
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreTexte("message-lecture", phrase(R.string.lecture_verrou))
        assertEquals(emptyList<String>(), lecteur.ouvertes)
    }

    @Test
    fun chaqueEtatDuGuideEstDit() {
        ajouter("Une", "A/Info/1/a")
        commencer()
        regle.attendre("chaines")
        ouvrirGuide()
        attendreTexte("guide-etat", phrase(R.string.guide_absent))
        attendreTexte("grille", "A")
        attendreTexte("grille", phrase(R.string.guide_non_communique))

        reponses["/lent.xml"] = { ReponseEssai(corps = Lent()) }
        val lent = runBlocking { donnees.guides.ajouter("http://localhost:${http.port}/lent.xml") }
        guides.lancer(lent)
        attendreTexte("guide-etat", phrase(R.string.guide_chargement))
        runBlocking { guides.annuler(lent) }
        attendreTexte("guide-etat", phrase(R.string.guide_absent))
        runBlocking { donnees.guides.retirer(lent) }

        val guide = guide("a")
        attendreTexte("grille", "Émission")
        regle.waitUntil(20_000) { !regle.onAllNodesPresent("guide-etat") }
        reseau.value = false
        regle.attendre("hors-ligne")
        attendreTexte("grille", "Émission")

        heureGuide = System.currentTimeMillis() + 30 * HEURE
        runBlocking { donnees.guides.noterEchec(guide, CauseEchec.SERVEUR) }
        regle.waitUntil(20_000) { regle.onAllNodesPresent("guide-etat") }
        assertTrue(lue("guide-etat").contains(phrase(R.string.guide_ancien, "").trim()))
    }

    @Test
    fun uneAdresseDeGuideSeTestePuisSEnregistre() {
        ajouter("Une", "A/Info/1/a")
        reponses["/g.xml"] = { ReponseEssai(corps = FluxFabrique(guideXmltv(listOf("a", "z"), depart, 5))) }
        commencer()
        regle.allerAuxReglages()
        regle.cliquer("guides")
        regle.attendre("sans-guide")
        saisir("guide-adresse", "http://localhost:${http.port}/rien.xml")
        regle.cliquer("guide-tester")
        attendreTexte("guide-bilan", phrase(R.string.echec_introuvable))
        assertTrue(runBlocking { donnees.guides.suivis() }.isEmpty())

        rouvrirEcrans()
        regle.allerAuxReglages()
        regle.cliquer("guides")
        saisir("guide-adresse", "http://localhost:${http.port}/g.xml")
        regle.cliquer("guide-enregistrer")
        attendreTexte("guide-bilan", phrase(R.string.guide_trouves, 5))
        regle.waitUntil(20_000) { runBlocking { donnees.guides.compter() } == 5 }
        val suivi = runBlocking { donnees.guides.suivis() }.single()
        val id = suivi.id
        regle.attendre("etat-guide-$id").assertTextContains("5", substring = true)
        regle.cliquer("retirer-guide-$id")
        regle.attendre("sans-guide")
        assertEquals(0, runBlocking { donnees.guides.compter() })
    }

    @Test
    fun unFavoriChangePendantLaLectureSeVoitToutDeSuite() {
        ajouter("Une", "A/Info/1")
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte("a:A")
        repeat(2) { fois ->
            commander("options")
            val attendu = if (fois == 0) R.string.favori_ajouter else R.string.favori_retirer
            regle.attendre("action-favori").assertTextContains(phrase(attendu)).performClick()
            regle.waitUntil(20_000) { runBlocking { donnees.nombreFavoris() } == 1 - fois }
        }
        assertEquals(listOf("a:A"), lecteur.ouvertes)
    }

    private fun place(nom: String): Rect = regle.attendre(nom).fetchSemanticsNode().boundsInRoot

    /** Un quart d'heure plus tard, le repère a avancé d'autant ; un autre jour, il n'y est plus. */
    @Test
    fun leRepereSuitLHeure() {
        ajouter("Une", "A/Info/1/a", "B/Info/2/b")
        guide("a", "b")
        commencer()
        regle.attendre("chaines")
        val avant = depart + HEURE / 2 + 5 * MINUTE
        val lus =
            listOf(avant, avant + 15 * MINUTE).map { instant ->
                heureGuide = instant
                ouvrirGuide()
                val lu = place("guide-repere").center.x
                appuyer(KeyEvent.KEYCODE_BACK)
                regle.attendre("accueil")
                lu
            }
        ouvrirGuide()
        // Le temps prend quatre parts sur cinq de la grille, après le nom de la chaîne.
        val largeur = place("grille").width * 4 / 5
        val attendu = largeur * 15 * MINUTE / Cadre(debut = 0, fin = HEURE).duree
        assertEquals("$lus sur $largeur", attendu, lus[1] - lus[0], largeur / 100)

        regle.cliquer("jour-apres")
        regle.waitUntil(20_000) { !regle.onAllNodesPresent("guide-repere") }
        regle.cliquer("guide-maintenant")
        regle.attendre("guide-repere")
    }

    /** Le guide reste ouvert : à la minute suivante, le repère avance sans que l'on touche à rien. */
    @Test
    fun leRepereAvancePendantQueLeGuideEstOuvert() {
        ajouter("Une", "A/Info/1/a", "B/Info/2/b")
        guide("a", "b")
        commencer()
        regle.attendre("chaines")
        val instant = depart + HEURE / 2 + 5 * MINUTE
        // L'écran relit l'heure à chaque minute : elle est toute proche.
        heureGuide = instant - 2_000
        ouvrirGuide()
        val avant = place("guide-repere").center.x
        val attendu = place("grille").width * 4 / 5 * 15 * MINUTE / Cadre(debut = 0, fin = HEURE).duree
        heureGuide = instant + 15 * MINUTE
        try {
            regle.waitUntil(20_000) { place("guide-repere").center.x > avant + attendu / 2 }
        } catch (e: Throwable) {
            throw AssertionError("repère resté à $avant", e)
        }
        assertEquals(attendu, place("guide-repere").center.x - avant, attendu / 20)
    }

    @Test
    fun chaqueLigneASonLogo() {
        val liste = ajouter("Une", "A/Info/1/a", "Secrète/Info/2/b", "C/Sport/3")
        guide("a", "b")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquer(donnees.chaines(liste, 1, 1).single(), Genre.VERROU, true)
        }
        commencer()
        regle.attendre("chaines")
        ouvrirGuide()
        val dansUneLigne = hasTestTag("tuile") and hasAnyAncestor(hasTestTag("rangee"))
        regle.waitUntil(20_000) { regle.onAllNodes(dansUneLigne).fetchSemanticsNodes().size == 3 }
        assertEquals(3, regle.onAllNodesWithTag("rangee").fetchSemanticsNodes().size)
        // La chaîne choisie est aussi en grand, avec son nom et l'horaire ; verrouillée, elle ne dit rien.
        attendreTexte("fiche-titre", "Émission 2 de a")
        attendreTexte("fiche-horaire", "A · ")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreTexte("fiche-titre", phrase(R.string.programme_masque))
        attendreTexte("fiche-horaire", phrase(R.string.chaine_verrouillee))
        regle.onNodeWithText("Secrète", substring = true).assertDoesNotExist()
    }

    /** « Gauche » remonte le temps, jusqu'à une semaine : le menu s'atteint donc autrement, d'où que l'on soit. */
    @Test
    fun leMenuResteProche() {
        ajouter("Une", "A/Info/1/a", "B/Info/2/a", "C/Info/3/a")
        guide("a")
        commencer()
        regle.attendre("chaines")
        ouvrirGuide()
        attendreTexte("grille", "Émission 2 de a")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN, fois = 2)
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        attendreTexte("grille", "C, Émission 1 de a")

        // La touche Menu, en une fois ; « Droite » rend la case d'où l'on vient.
        appuyer(KeyEvent.KEYCODE_MENU)
        regle.attendre("guide").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        regle.attendre("grille").assertIsFocused()
        attendreTexte("grille", "C, Émission 1 de a")

        // Sans elle : au-dessus de la grille, le premier bouton touche le menu.
        appuyer(KeyEvent.KEYCODE_DPAD_UP, fois = 3)
        regle.attendre("guide-maintenant").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        regle.attendre("guide").assertIsFocused()
    }
}
