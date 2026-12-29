package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Passage
import app.zapea.tv.enregistrement.Depart
import app.zapea.tv.enregistrement.Ordre
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.lecture.EnCours
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Les écrans pendant un enregistrement : le vrai enregistreur, et une fausse vidéo. */
@RunWith(AndroidJUnit4::class)
class EcranEnregistrementTest : EssaiTele() {
    private val dossier = DossierLarge(contexte)

    /** Le fournisseur ne répond qu'une fois cette porte ouverte : l'image se fait attendre. */
    private val porte = CountDownLatch(1)
    private val adresse get() = "http://localhost:${http.port}/a"
    private lateinit var chaine: Chaine
    private var nom = ""

    @After
    fun effacerFichiers() {
        porte.countDown()
        dossier.nettoyer(listOf(nom))
    }

    private fun regarderLaChaine() {
        reponses["/a"] = {
            porte.await(30, TimeUnit.SECONDS)
            ReponseEssai(corps = ChaineSansFin(videoDEssai(contexte)))
        }
        runBlocking {
            val liste = donnees.ajouterListe("Une", Acces.Fichier)
            donnees.importer(liste, sequenceOf(ChaineImportee("A", "Info", "m:|A", "rA", adresse, 1)))
            chaine = donnees.chaines(liste, 0, 1).single()
        }
        commencer()
        regle.attendre("chaine-choisi").performClick()
        attendreOuverte(adresse)
        regle.attendre("video")
    }

    /** Celui qui tourne ; nul s'il est fini. */
    private fun enCours(): EnCours? {
        val enregistreur = services.enregistreur
        return enregistreur.enCours.value
    }

    private fun enregistrer(): Deferred<Depart> {
        val ordre = Ordre(chaine, dossier)
        val depart = CoroutineScope(Dispatchers.Default).async { services.enregistreur.demarrer(ordre) }
        regle.waitUntil(20_000) { enCours() != null }
        val passage = runBlocking { donnees.enregistrements.passage(enCours()!!.id) }
        nom = (passage as Passage.Enregistre).nom
        return depart
    }

    private fun attendreFichier(fois: Int) = regle.waitUntil(20_000) { lecteur.suivies.size == fois }

    private fun finirEtRevenirAuDirect() {
        services.enregistreur.arreter()
        val derniere = services.enregistreur.derniere
        val fin = runBlocking { withTimeout(20_000) { derniere.first { it != null } } }
        assertEquals(CauseFin.ARRETE, fin!!.cause)
        regle.runOnUiThread { lecteur.emettre(Constat(imageAffichee = true, terminee = true)) }
        regle.waitUntil(20_000) { lecteur.ouvertes.size == 2 }
    }

    /** L'image n'est pas encore revenue : l'accueil ne doit ni la perdre, ni arrêter l'enregistrement. */
    @Test
    fun passerParLAccueilAvantLImageNeGeneRien() {
        regarderLaChaine()
        val depart = enregistrer()
        regle.attendre("message-lecture").assertTextContains(phrase(R.string.lecture_attente))
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("accueil")
        Thread.sleep(1_000)
        assertNotNull(enCours())
        assertTrue(lecteur.suivies.isEmpty())

        porte.countDown()
        runBlocking { assertTrue(withTimeout(20_000) { depart.await() } is Depart.Commence) }
        // Elle revient derrière l'accueil, et y retourner ne rouvre rien.
        attendreFichier(1)
        regle.attendre("regarder").performClick()
        regle.attendre("video")
        regle.waitForIdle()
        regle.onNodeWithTag("message-lecture").assertDoesNotExist()
        assertEquals(1, lecteur.suivies.size)
        assertEquals(listOf(adresse), lecteur.ouvertes)
        finirEtRevenirAuDirect()
    }

    /** Derrière une autre application, puis sur une autre chaîne : l'enregistrement ne voit rien de tout cela. */
    @Test
    fun quitterLEcranNArreteRien() {
        porte.countDown()
        regarderLaChaine()
        val depart = enregistrer()
        runBlocking { assertTrue(withTimeout(20_000) { depart.await() } is Depart.Commence) }
        attendreFichier(1)
        val scene = regle.activityRule.scenario
        scene.moveToState(Lifecycle.State.CREATED)
        val ecrite = runBlocking { enCours()!!.video.await()!! }
        val avant = ecrite.direct()
        // L'écran est arrêté : rien à attendre de lui.
        repeat(200) { if (ecrite.direct() <= avant) Thread.sleep(50) }
        assertTrue("$avant", ecrite.direct() > avant)
        scene.moveToState(Lifecycle.State.RESUMED)
        attendreFichier(2)
        assertEquals(listOf(adresse), lecteur.ouvertes)
        assertEquals(1, http.demandes)
        finirEtRevenirAuDirect()
    }
}
