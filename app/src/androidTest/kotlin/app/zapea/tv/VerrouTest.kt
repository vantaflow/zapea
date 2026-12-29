package app.zapea.tv

import android.view.SurfaceView
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Passage
import app.zapea.tv.donnees.Reponse
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.lecture.Zappeur
import app.zapea.tv.listes.Logos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Aucun chemin ne doit mener à une chaîne verrouillée sans le code. */
@RunWith(AndroidJUnit4::class)
class VerrouTest : EssaiBase() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lecteur = FauxLecteur()
    private var maintenant = 1_000_000L
    private lateinit var zappeur: Zappeur
    private var liste = 0L
    private val enLigne = MutableStateFlow(true)
    private val gardien = Gardien({ donnees.abonnement(it) }, { _, _ -> })

    private fun parental() = Parental(donnees) { maintenant }

    @After
    fun arreter() = finir(portee)

    /** A et C libres, B verrouillée, toutes du même groupe ; B a un doublon de numéro. */
    private fun essai(action: suspend (Accord) -> Unit) =
        runBlocking {
            withContext(Dispatchers.Main) {
                liste = donnees.ajouterListe("Liste", Acces.Fichier)
                val chaines =
                    listOf("A" to 1, "B" to 2, "C" to 3, "D" to 2).asSequence().map { (nom, numero) ->
                        ChaineImportee(nom, "G", "m:|$nom", "r$nom", "a:$nom", numero, logo = "http://x.invalid/$nom")
                    }
                donnees.importer(liste, chaines) { InfosListe() }
                val accord = parental().choisir("0042", null)!!
                donnees.marquer(lue(1).id, Genre.VERROU, true)
                nouveauZappeur()
                action(accord)
            }
        }

    private fun nouveauZappeur() {
        zappeur = Zappeur(donnees, lecteur, SurfaceView(contexte), portee, enLigne, gardien, MutableStateFlow(null))
    }

    private suspend fun lue(rang: Int): Chaine = donnees.chaines(liste, rang, 1).single()

    private suspend fun attendre(
        numero: Int,
        voulu: (EtatLecture) -> Boolean,
    ) {
        repeat(200) {
            val vision = zappeur.etat.value
            if (vision?.regard?.chaine?.numero == numero && voulu(vision.etat)) return
            delay(25)
        }
        throw AssertionError("vu ${zappeur.etat.value}, ouvertes ${lecteur.ouvertes}")
    }

    private suspend fun attendreImage(numero: Int) = attendre(numero) { it is EtatLecture.Image }

    /** Le code est demandé, et rien n'a été ouvert. */
    private suspend fun attendreVerrou() {
        attendre(2) { it == EtatLecture.Verrou }
        delay(400)
        assertFalse("${lecteur.ouvertes}", "a:B" in lecteur.ouvertes)
        assertFalse(lecteur.ouvert)
    }

    @Test
    fun listeZappingEtNumeroDemandentLeCode() =
        essai {
            zappeur.regarder(lue(1), "G")
            attendreVerrou()
            zappeur.zapper(false)
            attendreImage(1)
            zappeur.zapper(true)
            attendreVerrou()
            zappeur.zapper(true)
            attendreImage(3)
            val regard = zappeur.parNumero(2).first()
            assertEquals("", regard.chaine.nom)
            zappeur.regarder(regard.chaine, regard.groupe)
            attendreVerrou()
        }

    @Test
    fun leCodeVautPourUneSeuleVisite() =
        essai { accord ->
            zappeur.regarder(lue(1), "G")
            attendreVerrou()
            zappeur.autoriser(accord)
            attendreImage(2)
            val vision = zappeur.etat.value!!
            assertEquals("B", vision.regard.chaine.nom)
            // Une reprise sur la même chaîne ne redemande rien.
            zappeur.reessayer()
            attendreImage(2)
            assertEquals(2, lecteur.ouvertes.count { it == "a:B" })

            zappeur.zapper(true)
            attendreImage(3)
            lecteur.ouvertes.clear()
            zappeur.derniereVue()
            attendreVerrou()
            zappeur.autoriser(accord)
            attendreImage(2)
            lecteur.ouvertes.clear()
            zappeur.suspendre()
            zappeur.continuer()
            attendreVerrou()
        }

    @Test
    fun leVraiNomNeResteNiHorsLigneNiEnArrierePlan() =
        essai { accord ->
            zappeur.regarder(lue(1), "G")
            attendreVerrou()
            zappeur.autoriser(accord)
            attendreImage(2)
            zappeur.suspendre()
            // Un code validé trop tard ne compte pas.
            zappeur.autoriser(accord)
            enLigne.value = false
            zappeur.continuer()
            attendre(2) { it == EtatLecture.HorsLigne }
            val vision = zappeur.etat.value!!
            assertEquals("", vision.regard.chaine.nom)
            lecteur.ouvertes.clear()
            enLigne.value = true
            attendreVerrou()
        }

    @Test
    fun laRepriseAuDemarrageDemandeLeCode() =
        essai { accord ->
            zappeur.regarder(lue(1), "G")
            attendreVerrou()
            zappeur.autoriser(accord)
            attendreImage(2)
            delay(300)
            zappeur.fermer()
            lecteur.ouvertes.clear()
            nouveauZappeur()
            assertTrue(zappeur.reprendre())
            attendreVerrou()
        }

    @Test
    fun unVerrouPosePendantLaLectureLaCoupe() =
        essai {
            zappeur.regarder(lue(0), "G")
            attendreImage(1)
            donnees.marquer(lue(0).id, Genre.VERROU, true)
            zappeur.verifier()
            attendre(1) { it == EtatLecture.Verrou }
            assertFalse(lecteur.ouvert)
        }

    @Test
    fun niAdresseNiLogoNiNomNeSortentSansAccord() =
        essai { accord ->
            val b = lue(1)
            assertEquals("", b.nom)
            assertNull(donnees.adresse(b.id))
            assertEquals(Passage.Verrouille, donnees.passage(b.id))
            assertEquals("a:B", (donnees.passage(b.id, accord) as Passage.Libre).adresse)
            assertNull(donnees.details(b.id))
            assertNull(Logos(donnees).charger(b))
            repeat(20) { assertFalse(b.id in donnees.auHasard(3)) }
        }

    @Test
    fun cinqCodesFauxBloquentMemeApresUneReouverture() =
        essai {
            repeat(4) { assertEquals(Reponse.Faux(4 - it), parental().essayer("9999")) }
            rouvrir()
            assertEquals(Reponse.Attendre(60_000), parental().essayer("9999"))
            rouvrir()
            assertEquals(Reponse.Attendre(60_000), parental().essayer("0042"))
            maintenant += 59_999
            assertEquals(1L, parental().attente())
            // Appareil redémarré : le temps écoulé repart de zéro, l'attente aussi.
            maintenant = 10
            assertEquals(59_990L, parental().attente())
            maintenant = 60_000
            assertTrue(parental().essayer("0042") is Reponse.Bon)
            assertEquals(Reponse.Faux(4), parental().essayer("9999"))
        }

    @Test
    fun deuxSaisiesEnMemeTempsComptentDeuxFois() =
        essai {
            val parental = parental()
            val reponses = List(2) { portee.async { parental.essayer("9999") } }.map { it.await() }
            assertEquals(setOf(Reponse.Faux(4), Reponse.Faux(3)), reponses.toSet())
        }

    @Test
    fun leCodeNeSeChangePasSansAccord() =
        essai { accord ->
            assertNull(parental().choisir("1111", null))
            assertTrue(parental().essayer("0042") is Reponse.Bon)
            assertNotNull(parental().choisir("1111", accord))
            assertTrue(parental().essayer("1111") is Reponse.Bon)
            assertTrue(parental().essayer("0042") is Reponse.Faux)
            assertFalse(donnees.reglage("parental_code")!!.contains("1111"))
        }
}
