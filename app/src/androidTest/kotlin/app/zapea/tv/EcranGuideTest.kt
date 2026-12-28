package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.essai.guideXmltv
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Genre
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EcranGuideTest : EssaiGuide() {
    @Test
    fun laGrilleSOuvreMaintenantEtLanceLaChaine() {
        ajouter("Une", "A/Info/1/a", "B/Info/2/b", "C/Sport/3/c")
        guide("a", "b", "c")
        commencer()
        regle.attendre("chaines").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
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
}
