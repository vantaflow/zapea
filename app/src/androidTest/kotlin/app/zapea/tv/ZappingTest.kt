package app.zapea.tv

import android.view.SurfaceView
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.lecture.CauseArret
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.listes.EtatCompte
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.REPRISE
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.NON
import app.zapea.tv.lecture.Regard
import app.zapea.tv.lecture.Zappeur
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ZappingTest : EssaiBase() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lecteur = FauxLecteur()
    private val enLigne = MutableStateFlow(true)
    private var compte: EtatCompte? = null
    private val rythme = Rythme(listOf(100, 100, 100), refusMs = 100, stableMs = 400, silenceMs = 1_000)
    private lateinit var zappeur: Zappeur

    @Before
    fun creer() = runBlocking { withContext(Dispatchers.Main) { nouveauZappeur() } }

    @After
    fun arreter() = finir(portee)

    /** Comme une nouvelle ouverture de l'application. Depuis le fil principal. */
    private fun nouveauZappeur() {
        zappeur = Zappeur(donnees, lecteur, SurfaceView(contexte), portee, enLigne, { compte }, rythme)
    }

    /** Chaque chaîne s'écrit « nom/groupe » ou « nom/groupe/numéro ». */
    private suspend fun importer(
        liste: Long,
        vararg chaines: String,
    ) = donnees.importer(
        liste,
        chaines.asSequence().map {
            val (nom, groupe) = it.split('/')
            ChaineImportee(nom, groupe, "m:|$nom", "r$nom", "a:$nom", it.split('/').getOrNull(2)?.toInt())
        },
    ) { InfosListe() }

    private suspend fun nouvelleListe(vararg chaines: String): Long =
        donnees.ajouterListe("Liste", Acces.M3u("a")).also { importer(it, *chaines) }

    private suspend fun chaine(
        liste: Long,
        nom: String,
    ): Chaine = donnees.chaines(liste, 0, 99).first { it.nom == nom }

    private fun essai(action: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Main) { action() } }

    /** Attend une issue : image, ou panne définitive. */
    private suspend fun attendre(nom: String) =
        attendreEtat { etat ->
            val vision = zappeur.etat.value
            vision?.regard?.chaine?.nom == nom && (etat is EtatLecture.Image || etat is EtatLecture.Echec)
        }

    private suspend fun attendreEtat(voulu: (EtatLecture?) -> Boolean) {
        repeat(500) {
            if (voulu(zappeur.etat.value?.etat)) return
            delay(20)
        }
        throw AssertionError("vu ${zappeur.etat.value}, ouvertes ${lecteur.ouvertes}")
    }

    @Test
    fun onZappeDansLeGroupeAfficheEnBoucle() =
        essai {
            val liste = nouvelleListe("A/Info", "X/Sport", "B/Info", "Y/Sport", "C/Info")
            zappeur.regarder(chaine(liste, "A"), "Info")
            attendre("A")
            listOf("B", "C", "A").forEach {
                zappeur.zapper(true)
                attendre(it)
            }
            zappeur.zapper(false)
            attendre("C")
            zappeur.regarder(chaine(liste, "C"), null)
            attendre("C")
            zappeur.zapper(true)
            attendre("A")
            zappeur.zapper(true)
            attendre("X")
        }

    @Test
    fun cinqAppuisRapidesAvancentDeCinqEtNOuvrentQueLaDerniere() =
        essai {
            val liste = nouvelleListe(*Array(10) { "C$it/G" })
            zappeur.regarder(chaine(liste, "C0"), "G")
            attendre("C0")
            repeat(5) { zappeur.zapper(true) }
            attendre("C5")
            assertEquals(listOf("a:C0", "a:C5"), lecteur.ouvertes)
            assertFalse(lecteur.doublee)
        }

    @Test
    fun leZappingSurvitAUneMiseAJourDeLaListe() =
        essai {
            val liste = nouvelleListe("A/G", "B/G", "C/G")
            zappeur.regarder(chaine(liste, "B"), "G")
            attendre("B")
            importer(liste, "C/G", "B/G", "D/G")
            zappeur.zapper(true)
            attendre("D")
            zappeur.zapper(false)
            attendre("B")
        }

    @Test
    fun laDerniereVueAlterneEtIgnoreLesPannes() =
        essai {
            lecteur.panne = { if (it == "a:P") Panne.RESEAU else null }
            val liste = nouvelleListe("A/Info", "B/Sport", "P/Sport")
            zappeur.regarder(chaine(liste, "A"), "Info")
            attendre("A")
            zappeur.regarder(chaine(liste, "B"), "Sport")
            attendre("B")
            zappeur.derniereVue()
            attendre("A")
            val vision = zappeur.etat.value!!
            assertEquals("Info", vision.regard.groupe)
            zappeur.derniereVue()
            attendre("B")
            zappeur.zapper(true)
            attendre("P")
            assertTrue(zappeur.etat.value!!.etat is EtatLecture.Echec)
            zappeur.derniereVue()
            attendre("B")
        }

    @Test
    fun laDerniereChaineEstRepriseSaufSiElleADisparu() =
        essai {
            assertFalse(zappeur.reprendre())
            val liste = nouvelleListe("A/Info", "B/Info")
            zappeur.regarder(chaine(liste, "B"), "Info")
            attendre("B")
            delay(300)

            // Renommée, mais à la même adresse.
            donnees.importer(liste, sequenceOf(ChaineImportee("B2", "Info", "m:|B2", "rB", "a:B"))) { InfosListe() }
            nouveauZappeur()
            assertTrue(zappeur.reprendre())
            attendre("B2")
            delay(300)

            donnees.regler(REPRISE, NON)
            nouveauZappeur()
            assertFalse(zappeur.reprendre())
            donnees.regler(REPRISE, null)
            donnees.activer(liste, false)
            assertFalse(zappeur.reprendre())
            donnees.activer(liste, true)
            importer(liste, "Z/Info")
            assertFalse(zappeur.reprendre())
            donnees.supprimer(liste)
            assertFalse(zappeur.reprendre())
            assertNull(zappeur.etat.value)
        }

    @Test
    fun lesNumerosEnDoubleSontTousRendusDansLeBonOrdre() =
        essai {
            val une = nouvelleListe("A/Info/1", "B/Sport/7", "C/Info/7", "D/Sport/8")
            val deux = nouvelleListe("E/Info/7")
            zappeur.regarder(chaine(une, "A"), "Info")
            attendre("A")
            assertEquals(listOf("C", "B", "E"), zappeur.parNumero(7).map { it.chaine.nom })
            assertEquals(listOf("Info", "Sport", "Info"), zappeur.parNumero(7).map { it.groupe })
            assertTrue(zappeur.parNumero(99).isEmpty())
            donnees.activer(deux, false)
            assertEquals(listOf("C", "B"), zappeur.parNumero(7).map { it.chaine.nom })
        }

    @Test
    fun suspendreCoupeEtContinuerRouvre() =
        essai {
            val liste = nouvelleListe("A/G")
            zappeur.regarder(chaine(liste, "A"), "G")
            attendre("A")
            zappeur.suspendre()
            assertEquals(1, lecteur.fermetures)
            zappeur.continuer()
            attendre("A")
            assertEquals(2, lecteur.ouvertes.size)
        }

    @Test
    fun groupesPagesEtRangsSuiventLOrdreDeLaListe() =
        essai {
            val noms = Array(10_000) { "C$it/G${it % 3}" }
            val liste = nouvelleListe(*noms)
            assertEquals(listOf("G0", "G1", "G2"), donnees.groupes(liste).map { it.nom })
            assertEquals(3_334, donnees.groupes(liste).first().chaines)
            val page = donnees.chaines(liste, 3_000, 2, "G1")
            assertEquals(listOf("C9001", "C9004"), page.map { it.nom })
            assertEquals(3_000, donnees.rang(page.first(), "G1"))
            assertEquals(9_001, donnees.rang(page.first(), null))
            assertEquals(8, donnees.auHasard(8).toSet().size)
        }

    @Test
    fun uneCoupureATroisNouveauxEssaisPuisSArrete() =
        essai {
            lecteur.panne = { Panne.RESEAU }
            val liste = nouvelleListe("A/G")
            zappeur.regarder(chaine(liste, "A"), "G")
            attendre("A")
            assertEquals(EtatLecture.Echec(CauseArret.MUETTE), zappeur.etat.value!!.etat)
            assertEquals(4, lecteur.ouvertes.size)
            delay(500)
            assertEquals(4, lecteur.ouvertes.size)
            assertFalse(lecteur.doublee || lecteur.ouvert)

            lecteur.panne = { null }
            zappeur.reessayer()
            attendre("A")
            assertTrue(zappeur.etat.value!!.etat is EtatLecture.Image)
        }

    @Test
    fun unRefusAUnSeulEssaiEtLeComptePreciseLaCause() =
        essai {
            lecteur.panne = { Panne.REFUS }
            val liste = nouvelleListe("A/G")
            val reponses = mapOf(null to CauseArret.PEUT_ETRE_COMPLET, EtatCompte.COMPLET to CauseArret.COMPLET)
            reponses.forEach { (reponse, cause) ->
                compte = reponse
                val avant = lecteur.ouvertes.size
                zappeur.regarder(chaine(liste, "A"), "G")
                attendre("A")
                assertEquals(EtatLecture.Echec(cause), zappeur.etat.value!!.etat)
                assertEquals(avant + 2, lecteur.ouvertes.size)
            }
        }

    @Test
    fun zapperPendantLesEssaisLesArrete() =
        essai {
            lecteur.panne = { if (it == "a:A") Panne.RESEAU else null }
            val liste = nouvelleListe("A/G", "B/G")
            zappeur.regarder(chaine(liste, "A"), "G")
            attendreEtat { it is EtatLecture.Essai }
            zappeur.zapper(true)
            attendre("B")
            delay(600)
            assertEquals("a:B", lecteur.ouvertes.last())
            assertEquals(1, lecteur.ouvertes.count { it == "a:B" })
        }

    @Test
    fun leCompteurRepartDeZeroApresUneLectureStableSeulement() =
        essai {
            val liste = nouvelleListe("A/G")
            zappeur.regarder(chaine(liste, "A"), "G")
            attendre("A")
            // Quatre coupures, chacune après une lecture stable : toujours reprise.
            repeat(4) { couperPuisReprendre(attenteMs = 700) }
            assertTrue(zappeur.etat.value!!.etat is EtatLecture.Image)
            // La dernière reprise compte déjà pour une ; encore deux, et la suivante est de trop.
            repeat(2) { couperPuisReprendre(attenteMs = 0) }
            lecteur.emettre(Constat(panne = Panne.RESEAU))
            attendreEtat { it is EtatLecture.Echec }
        }

    private suspend fun couperPuisReprendre(attenteMs: Long) {
        delay(attenteMs)
        val avant = lecteur.ouvertes.size
        lecteur.emettre(Constat(imageAffichee = true, terminee = true))
        attendreEtat { it is EtatLecture.Image && lecteur.ouvertes.size == avant + 1 }
    }

    @Test
    fun uneChaineMuetteEstUnePanne() =
        essai {
            lecteur.muette = true
            val liste = nouvelleListe("A/G")
            zappeur.regarder(chaine(liste, "A"), "G")
            attendreEtat { it is EtatLecture.Essai }
            attendre("A")
            assertEquals(EtatLecture.Echec(CauseArret.MUETTE), zappeur.etat.value!!.etat)
            assertEquals(4, lecteur.ouvertes.size)
        }

    @Test
    fun sansReseauLaLectureAttendPuisRepartSeule() =
        essai {
            val liste = nouvelleListe("A/G")
            zappeur.regarder(chaine(liste, "A"), "G")
            attendre("A")
            enLigne.value = false
            lecteur.emettre(Constat(panne = Panne.RESEAU))
            attendreEtat { it == EtatLecture.HorsLigne }
            delay(500)
            assertEquals(1, lecteur.ouvertes.size)
            enLigne.value = true
            attendreEtat { it is EtatLecture.Image }
            assertEquals(2, lecteur.ouvertes.size)

            // Réseau tombé juste après l'arrêt définitif : la lecture repart aussi.
            lecteur.panne = { Panne.RESEAU }
            lecteur.emettre(Constat(panne = Panne.RESEAU))
            attendreEtat { it is EtatLecture.Echec }
            enLigne.value = false
            attendreEtat { it == EtatLecture.HorsLigne }
            lecteur.panne = { null }
            enLigne.value = true
            attendreEtat { it is EtatLecture.Image }
        }

    @Test
    fun uneDemandeEnRouteNOuvreRienEnArrierePlan() =
        essai {
            val liste = nouvelleListe("A/G", "B/G")
            zappeur.regarder(chaine(liste, "A"), "G")
            attendre("A")
            zappeur.zapper(true)
            zappeur.suspendre()
            delay(600)
            assertEquals(listOf("a:A"), lecteur.ouvertes)
            zappeur.continuer()
            attendre("B")
            assertEquals(listOf("a:A", "a:B"), lecteur.ouvertes)
        }

    @Test
    fun choisirAilleursLaChaineEnCoursDeplaceLeZappingSansRienCouper() =
        essai {
            val liste = nouvelleListe("A/Info", "B/Info", "C/Info")
            donnees.marquerFavori(chaine(liste, "A").id, true)
            donnees.marquerFavori(chaine(liste, "C").id, true)
            zappeur.regarder(chaine(liste, "A"), "Info")
            attendre("A")
            zappeur.situer(Regard(chaine(liste, "A"), null, favoris = true))
            assertEquals(1, lecteur.ouvertes.size)
            zappeur.zapper(true)
            attendre("C")
            assertEquals("a:C", lecteur.ouvertes.last())
        }

    @Test
    fun uneChaineTrouveeVerrouilleeSeZappeDansSonGroupeUneFoisLeCodeDonne() =
        essai {
            val liste = nouvelleListe("A/Info", "B/Films", "C/Films")
            val accord = Parental(donnees).choisir("0042", null)!!
            donnees.marquer(chaine(liste, "B"), Genre.VERROU, true)
            val cachee = donnees.chaines(liste, 1, 1).single()
            zappeur.regarder(Regard(cachee, null, aSituer = true))
            attendreEtat { it == EtatLecture.Verrou }
            val attendue = zappeur.etat.value!!
            assertNull(attendue.regard.groupe)
            zappeur.autoriser(accord)
            attendreEtat { it is EtatLecture.Image }
            zappeur.zapper(true)
            attendre("C")
        }
}
