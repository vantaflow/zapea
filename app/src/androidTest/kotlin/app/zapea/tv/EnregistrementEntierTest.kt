package app.zapea.tv

import android.content.Context
import android.view.SurfaceView
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Passage
import app.zapea.tv.enregistrement.Depart
import app.zapea.tv.enregistrement.Ordre
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.lecture.LecteurMedia3
import app.zapea.tv.lecture.SousTitre
import app.zapea.tv.lecture.VideoEcrite
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Tout est vrai, sauf le fournisseur : lecteur, enregistreur, fichiers. Lui ne voit jamais deux connexions. */
@RunWith(AndroidJUnit4::class)
class EnregistrementEntierTest : EssaiEcrans() {
    private val dossier = DossierLarge(contexte)
    private val connexions = CopyOnWriteArrayList<String>()
    private val ouvertes = AtomicInteger()

    /** Lectures du direct et du fichier, dans l'ordre. */
    private val lectures = CopyOnWriteArrayList<String>()
    private lateinit var vrai: Lecteur
    private var nom = ""

    private inner class Note(
        private val lecteur: Lecteur,
    ) : Lecteur by lecteur {
        override fun ouvrir(
            adresse: String,
            surface: SurfaceView,
            sousTitres: (List<SousTitre>) -> Unit,
            changement: (Constat) -> Unit,
            depuisLeDebut: Boolean,
            departMs: Long,
            origine: String?,
        ) {
            lecteur.ouvrir(adresse, surface, sousTitres, changement, depuisLeDebut, departMs, origine)
            lectures += "direct"
        }

        override fun suivre(
            video: VideoEcrite,
            depuis: Long,
            surface: SurfaceView,
            sousTitres: (List<SousTitre>) -> Unit,
            changement: (Constat) -> Unit,
        ) {
            lecteur.suivre(video, depuis, surface, sousTitres, changement)
            lectures += "fichier"
        }
    }

    override fun vraiLecteur(contexte: Context): Lecteur =
        Note(LecteurMedia3(contexte, journal::noter)).also { vrai = it }

    @After
    fun effacerFichiers() = dossier.nettoyer(listOf(nom))

    private fun attendreImage(vararg attendues: String) =
        try {
            regle.waitUntil(20_000) {
                var lu = Constat()
                regle.runOnUiThread { lu = vrai.constat() }
                lectures.toList() == attendues.toList() && lu.imageAffichee
            }
        } catch (e: Throwable) {
            throw AssertionError("pas d'image : $lectures, connexions $connexions", e)
        }

    @Test
    fun lImagePasseParLeFichierPuisRevientAuDirectSansJamaisDeuxConnexions() {
        val octets = videoDEssai(contexte)
        reponses["/a"] = {
            // Le serveur n'apprend un départ qu'en écrivant de nouveau, quelques millisecondes plus tard.
            repeat(40) { if (ouvertes.get() > 0) Thread.sleep(5) }
            connexions += "ouvre"
            ouvertes.incrementAndGet()
            val ferme: () -> Unit = {
                connexions += "ferme"
                ouvertes.decrementAndGet()
            }
            ReponseEssai(corps = ChaineSansFin(octets, ferme))
        }
        val chaine =
            runBlocking {
                val liste = donnees.ajouterListe("Une", Acces.Fichier)
                val adresse = "http://localhost:${http.port}/a"
                donnees.importer(liste, sequenceOf(ChaineImportee("A", "G", "m:|A", "rA", adresse)))
                donnees.regler("droits_acceptes", "oui")
                donnees.chaines(liste, 0, 1).single()
            }
        rouvrirEcrans()
        ouvrirChaines()
        regle.attendre("chaine-choisi").performClick()
        attendreImage("direct")

        val depart = runBlocking { withTimeout(20_000) { services.enregistreur.demarrer(Ordre(chaine, dossier)) } }
        assertTrue("$depart", depart is Depart.Commence)
        val id = (depart as Depart.Commence).id
        nom = runBlocking { (donnees.enregistrements.passage(id) as Passage.Enregistre).nom }
        attendreImage("direct", "fichier")
        assertEquals(listOf("ouvre", "ferme", "ouvre"), connexions.toList())

        // Derrière une autre application, il continue ; au retour, l'image reprend du fichier.
        val scene = regle.activityRule.scenario
        scene.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(1_000)
        assertEquals(3, connexions.size)
        scene.moveToState(Lifecycle.State.RESUMED)
        regle.waitUntil(20_000) { lectures.size == 3 }
        assertEquals(3, connexions.size)

        services.enregistreur.arreter()
        attendreImage("direct", "fichier", "fichier", "direct")
        assertEquals(listOf("ouvre", "ferme", "ouvre", "ferme", "ouvre"), connexions.toList())
    }
}
