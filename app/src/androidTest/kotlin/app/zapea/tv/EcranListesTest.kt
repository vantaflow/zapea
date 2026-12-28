package app.zapea.tv

import android.app.job.JobScheduler
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.HEURE_MS
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.listes.Bilan
import app.zapea.tv.listes.TRAVAIL_MISE_A_JOUR
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EcranListesTest : EssaiEcrans() {
    private fun m3u(vararg noms: String) =
        noms.joinToString("", "#EXTM3U\n") { "#EXTINF:-1,$it\nhttp://x.invalid/$it\n" }

    private fun ajouter(nom: String): Long =
        runBlocking {
            reponses["/$nom"] = { texte(m3u("A", "B")) }
            assertTrue(importateur.ajouter(nom, Acces.M3u("http://localhost:${http.port}/$nom")) is Bilan.Reussi)
            donnees.listes().last().id
        }

    private fun chaines(liste: Long) = runBlocking { donnees.chaines(liste, 0, 99).map { it.nom } }

    private fun liste(id: Long) = runBlocking { donnees.listes().first { it.id == id } }

    private fun allerAuxListes() = regle.allerAuxListes()

    @Test
    fun uneListeSeRenommeSeDesactiveEtSeSupprimeSansToucherLesAutres() {
        val (une, deux) = listOf(ajouter("une"), ajouter("deux"))
        allerAuxListes()
        regle.cliquer("liste-$une")
        saisir("nom", " bis")
        regle.waitUntil(20_000) { liste(une).nom != "une" }
        assertTrue(liste(une).nom.contains("bis"))
        regle.cliquer("active")
        regle.waitUntil(20_000) { !liste(une).active }
        assertTrue(liste(deux).active)

        regle.cliquer("supprimer")
        regle.attendre("annuler").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.cliquer("supprimer")
        regle.cliquer("confirmer")
        regle.attendre("liste-$deux")
        regle.onNodeWithTag("liste-$une").assertDoesNotExist()
        assertEquals(listOf("A", "B"), chaines(deux))
    }

    @Test
    fun leSurplusDeFilmsEstAnnonce() {
        val une = ajouter("une")
        allerAuxListes()
        regle.cliquer("liste-$une")
        regle.attendre("nom")
        regle.onNodeWithTag("films-surplus").assertDoesNotExist()
        // Deux films sans nom : comptés, mais impossibles à garder.
        val films = "#EXTINF:-1,\nhttp://x.invalid/movie/a/b/1.mp4\n#EXTINF:-1,\nhttp://x.invalid/movie/a/b/2.mp4\n"
        reponses["/une"] = { texte(m3u("A") + films) }
        regle.cliquer("mettre-a-jour")
        regle.attendre("films-surplus").assertTextContains("2", substring = true)
    }

    @Test
    fun mettreAJourMaintenantPuisHorsLigne() {
        val une = ajouter("une")
        allerAuxListes()
        regle.cliquer("liste-$une")
        reponses["/une"] = { texte(m3u("A", "B", "C")) }
        regle.cliquer("mettre-a-jour")
        regle.waitUntil(20_000) { chaines(une).size == 3 }

        http.close()
        enLigne = false
        regle.waitUntil(20_000) { misesAJour.enCours.value.isEmpty() }
        regle.cliquer("mettre-a-jour")
        regle.waitUntil(20_000) { liste(une).historique.echec == CauseEchec.HORS_LIGNE }
        assertEquals(3, chaines(une).size)
        appuyer(KeyEvent.KEYCODE_BACK)
        val conservee = regle.activity.getString(R.string.etat_echec, "").take(20)
        regle.attendre("liste-$une").assertIsFocused().assertTextContains(conservee, substring = true)
        regle.attendre("delai")
    }

    @Test
    fun leRattrapageSuitLeDelaiChoisi() =
        runBlocking {
            val une = ajouter("une")
            var demandes = 0
            reponses["/une"] = { texte(m3u("A")).also { demandes++ } }
            maintenant = System.currentTimeMillis()
            misesAJour.rattraper()
            assertEquals(0, demandes)
            maintenant += 24 * HEURE_MS + 60_000
            misesAJour.rattraper()
            assertEquals(1, demandes)
            donnees.activer(une, false)
            maintenant += 24 * HEURE_MS + 60_000
            misesAJour.rattraper()
            assertEquals(1, demandes)

            assertEquals(24, misesAJour.delaiHeures())
            assertEquals(listOf(72, 6, 12, 24), List(4) { misesAJour.changerDelai() })
        }

    @Test
    fun ressaisirRelanceAussitotEtGardeLesFavoris() {
        val une = ajouter("une")
        runBlocking { donnees.marquerFavori(donnees.chaines(une, 1, 1).single().id, true) }
        runBlocking { donnees.remplacerAcces(une, Acces.M3u("http://localhost:1/perdu")) }
        reponses["/nouvelle"] = { texte(m3u("Z", "B")) }
        allerAuxListes()
        regle.cliquer("liste-$une")
        regle.cliquer("ressaisir")
        saisir("adresse", "localhost:${http.port}/nouvelle")
        regle.cliquer("enregistrer")
        regle.waitUntil(20_000) { chaines(une) == listOf("Z", "B") }
        assertEquals(listOf("B"), runBlocking { donnees.favoris(une).map { it.nom } })
    }

    @Test
    fun androidReveilleraLesMisesAJour() {
        val travail = contexte.getSystemService(JobScheduler::class.java).getPendingJob(TRAVAIL_MISE_A_JOUR)
        assertEquals(HEURE_MS, travail!!.intervalMillis)
        assertFalse(travail.isPersisted)
    }
}
