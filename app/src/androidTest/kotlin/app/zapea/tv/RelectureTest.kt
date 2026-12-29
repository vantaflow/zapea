package app.zapea.tv

import android.view.SurfaceView
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.essai.guideXmltv
import app.zapea.coeur.guide.Connues
import app.zapea.coeur.guide.LecteurXmltv
import app.zapea.coeur.lecture.CauseArret
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Revue
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.coeur.secrets.Relecture
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Passage
import app.zapea.tv.lecture.EnCours
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.lecture.Regard
import app.zapea.tv.lecture.Zappeur
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Test
import org.junit.runner.RunWith

private const val MINUTE = 60_000L
private const val HEURE = 60 * MINUTE

/** Revoir un programme passé : l'adresse demandée, la place gardée, et le code parental. */
@RunWith(AndroidJUnit4::class)
class RelectureTest : EssaiBase() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lecteur = FauxLecteur()
    private val gardien = Gardien({ donnees.abonnement(it) }, { _, _ -> })
    private val enCours = MutableStateFlow<EnCours?>(null)

    /** Une heure ronde ; les programmes durent une heure et commencent à l'heure. */
    private var maintenant = System.currentTimeMillis() / HEURE * HEURE + 30 * MINUTE
    private lateinit var zappeur: Zappeur
    private lateinit var chaine: Chaine

    @After
    fun arreter() = finir(portee)

    private fun essai(
        mode: String? = "shift",
        source: String? = null,
        action: suspend () -> Unit,
    ) = runBlocking {
        withContext(Dispatchers.Main) {
            val liste = donnees.ajouterListe("Liste", Acces.Fichier)
            val relecture = mode?.let { Relecture(it, 3, source) }
            val chaines =
                listOf("A", "B").asSequence().map {
                    ChaineImportee(it, "G", "m:|$it", "r$it", "http://x.invalid/$it", tvg = "a", relecture = relecture)
                }
            donnees.importer(liste, chaines) { InfosListe() }
            chaine = donnees.chaines(liste, 0, 1).single()
            val guide = donnees.guides.ajouter("http://x.invalid/g")
            val flux = FluxFabrique(guideXmltv(listOf("a"), heure(-10), 24))
            val lu = LecteurXmltv(flux, Connues(donnees.guides.connues(null), maintenant))
            donnees.guides.importer(guide, 10_000_000, lu.programmes(), lu::bilan)
            zappeur =
                Zappeur(
                    donnees = donnees,
                    lecteur = lecteur,
                    surface = SurfaceView(contexte),
                    portee = portee,
                    enLigne = MutableStateFlow(true),
                    gardien = gardien,
                    enCours = enCours,
                    rythme = Rythme(listOf(100, 100, 100), refusMs = 100, stableMs = 400, silenceMs = 1_000),
                    horloge = { maintenant },
                )
            action()
        }
    }

    /** Début du programme commencé il y a [heures] heures, au signe près. */
    private fun heure(heures: Int) = maintenant - 30 * MINUTE + heures * HEURE

    private fun revoir(heures: Int) = zappeur.regarder(Regard(chaine, null, revue = Revue(heure(heures) + MINUTE)))

    private suspend fun attendre(voulu: (EtatLecture?) -> Boolean) {
        repeat(300) {
            if (voulu(zappeur.etat.value?.etat)) return
            delay(20)
        }
        throw AssertionError("vu ${zappeur.etat.value}, ouvertes ${lecteur.ouvertes}")
    }

    private suspend fun attendreImage() = attendre { it is EtatLecture.Image }

    private suspend fun attendreOuvertures(nombre: Int) {
        attendre { lecteur.ouvertes.size >= nombre && it is EtatLecture.Image }
        assertEquals("${lecteur.ouvertes}", nombre, lecteur.ouvertes.size)
    }

    private fun demandee(instant: Long) = "?utc=${instant / 1_000}&"

    private fun revue(): Revue? {
        val vision = zappeur.etat.value!!
        return vision.regard.revue
    }

    private fun emettre(minutes: Long) =
        lecteur.emettre(Constat(imageAffichee = true, enLecture = true, positionMs = minutes * MINUTE))

    @Test
    fun leProgrammeRepartDeSonDebutEtLeDirectRevient() =
        essai {
            revoir(-3)
            attendreImage()
            assertTrue(lecteur.ouvertes.single().contains(demandee(heure(-3))))
            assertEquals("Émission 7 de a", revue()!!.titre)
            assertEquals(heure(-3), zappeur.heureRevue())
            zappeur.direct()
            attendreOuvertures(2)
            assertEquals("http://x.invalid/A", lecteur.ouvertes.last())
            assertNull(revue())
            // Zapper depuis une relecture montre le direct de la voisine.
            revoir(-3)
            attendreOuvertures(3)
            zappeur.zapper(true)
            attendreOuvertures(4)
            assertEquals("http://x.invalid/B", lecteur.ouvertes.last())
        }

    @Test
    fun leProgrammeEnCoursSeRevoitPuisRejointLeDirect() =
        essai {
            val debut = heure(0)
            val revue = Revue(debut, debut, debut + HEURE, "En cours", commencee = true)
            zappeur.regarder(Regard(chaine, null, revue = revue))
            attendreImage()
            assertTrue(lecteur.ouvertes.single().contains(demandee(debut)))

            // Coupé en route, il reprend au même endroit.
            lecteur.emettre(Constat(imageAffichee = true, positionMs = 10 * MINUTE, terminee = true))
            attendreOuvertures(2)
            assertTrue(lecteur.ouvertes.last().contains(demandee(debut + 10 * MINUTE)))
            assertEquals("En cours", revue()!!.titre)

            // Arrivé à l'heure présente, une demi-heure après le début : la suite est le direct.
            lecteur.emettre(Constat(imageAffichee = true, positionMs = 19 * MINUTE, terminee = true))
            attendreOuvertures(3)
            assertEquals("http://x.invalid/A", lecteur.ouvertes.last())
            assertNull(revue())
            assertFalse(lecteur.doublee)
        }

    @Test
    fun cinqAppuisFontUneSeuleDemandeALaBonneHeure() =
        essai {
            revoir(-3)
            attendreImage()
            emettre(10)
            repeat(5) { zappeur.sauter(MINUTE) }
            assertEquals(heure(-3) + 15 * MINUTE, zappeur.heureRevue())
            attendreOuvertures(2)
            assertTrue(lecteur.ouvertes.last().contains(demandee(heure(-3) + 15 * MINUTE)))
            assertFalse(lecteur.doublee)

            // Un flux qui le permet avance sans nouvelle demande.
            lecteur.deplacable = true
            zappeur.sauter(5 * MINUTE)
            delay(800)
            assertEquals(2, lecteur.ouvertes.size)
            assertEquals(heure(-3) + 20 * MINUTE, zappeur.heureRevue())
        }

    @Test
    fun unePauseLongueNeRouvreRien() =
        essai {
            revoir(-3)
            attendreImage()
            zappeur.basculerPause()
            assertTrue(lecteur.enPause && zappeur.etat.value!!.enPause)
            delay(1_500)
            assertEquals(1, lecteur.ouvertes.size)
            zappeur.basculerPause()
            assertFalse(lecteur.enPause)
            attendreImage()
            assertEquals(1, lecteur.ouvertes.size)
        }

    @Test
    fun uneCoupureReprendALaMemeHeureEtLaFinSeDit() =
        essai {
            revoir(-3)
            attendreImage()
            emettre(20)
            lecteur.emettre(Constat(imageAffichee = true, positionMs = 20 * MINUTE, terminee = true))
            attendreOuvertures(2)
            assertTrue(lecteur.ouvertes.last().contains(demandee(heure(-3) + 20 * MINUTE)))
            lecteur.emettre(Constat(imageAffichee = true, positionMs = 39 * MINUTE, terminee = true))
            attendre { it == EtatLecture.Echec(CauseArret.FINIE) }
            assertEquals(2, lecteur.ouvertes.size)
        }

    @Test
    fun lArrierePlanGardeLaPlace() =
        essai {
            revoir(-3)
            attendreImage()
            emettre(12)
            zappeur.suspendre()
            zappeur.continuer()
            attendreOuvertures(2)
            assertTrue(lecteur.ouvertes.last().contains(demandee(heure(-3) + 12 * MINUTE)))
        }

    @Test
    fun ceQuiNePeutPasEtreRevuEstDitSansRienOuvrir() =
        essai {
            val anciens = Revue(maintenant - 80 * HEURE)
            zappeur.regarder(Regard(chaine, null, revue = anciens))
            attendre { it == EtatLecture.Echec(CauseArret.TROP_ANCIEN) }
            revoir(0)
            attendre { it == EtatLecture.Echec(CauseArret.PAS_FINI) }
            assertTrue(lecteur.ouvertes.isEmpty())
        }

    @Test
    fun uneChaineSansRelectureLeDit() =
        essai(mode = null) {
            revoir(-3)
            attendre { it == EtatLecture.Echec(CauseArret.SANS_RELECTURE) }
            assertTrue(lecteur.ouvertes.isEmpty())
        }

    @Test
    fun unModeleInconnuLeDitAussi() =
        essai(mode = "append", source = "?x={mystere}") {
            revoir(-3)
            attendre { it == EtatLecture.Echec(CauseArret.SANS_RELECTURE) }
            assertTrue(lecteur.ouvertes.isEmpty())
        }

    @Test
    fun laRelectureDUneChaineVerrouilleeDemandeLeCode() =
        essai {
            val accord = Parental(donnees).choisir("0042", null)!!
            donnees.marquer(chaine, Genre.VERROU, true)
            chaine = donnees.actuelle(chaine)!!
            revoir(-3)
            attendre { it == EtatLecture.Verrou }
            assertNull(revue()!!.titre)
            assertTrue(lecteur.ouvertes.isEmpty())
            zappeur.autoriser(accord)
            attendreImage()
            assertTrue(lecteur.ouvertes.single().contains(demandee(heure(-3))))
            assertEquals("Émission 7 de a", revue()!!.titre)

            zappeur.suspendre()
            zappeur.continuer()
            attendre { it == EtatLecture.Verrou }
            assertNull(revue()!!.titre)
            assertEquals(1, lecteur.ouvertes.size)
        }

    @Test
    fun unVerrouVenuDUneMiseAJourCacheAussiLeTitre() =
        essai {
            revoir(-3)
            attendreImage()
            assertEquals("Émission 7 de a", revue()!!.titre)
            // Posé en base, sans que l'écran soit prévenu.
            Parental(donnees).choisir("0042", null)
            donnees.marquer(chaine, Genre.VERROU, true)
            lecteur.emettre(Constat(imageAffichee = true, positionMs = 20 * MINUTE, terminee = true))
            attendre { it == EtatLecture.Verrou }
            assertNull(revue()!!.titre)
            assertEquals(1, lecteur.ouvertes.size)
        }

    @Test
    fun unCompteXtreamEssaieSesDeuxEcritures() = deuxEcritures(Panne.RESEAU)

    /** Le serveur répond, mais par une page : l'autre écriture est essayée quand même. */
    @Test
    fun uneReponseIllisibleFaitAussiEssayerLAutreEcriture() = deuxEcritures(Panne.FORMAT)

    private fun deuxEcritures(panne: Panne) =
        runBlocking {
            withContext(Dispatchers.Main) {
                val liste = donnees.ajouterListe("Compte", Acces.Xtream("x.invalid", "a", "b"))
                val une = ChaineImportee("X", "G", "x:7", tvg = "", relecture = Relecture("xtream", 3))
                donnees.importer(liste, sequenceOf(une)) { InfosListe(fuseau = "UTC") }
                chaine = donnees.chaines(liste, 0, 1).single()
                lecteur.panne = { if ("streaming" in it) null else panne }
                zappeur =
                    Zappeur(
                        donnees = donnees,
                        lecteur = lecteur,
                        surface = SurfaceView(contexte),
                        portee = portee,
                        enLigne = MutableStateFlow(true),
                        gardien = gardien,
                        enCours = enCours,
                        rythme = Rythme(listOf(100, 100, 100), refusMs = 100),
                        horloge = { maintenant },
                    )
                revoir(-3)
                attendreOuvertures(2)
                assertTrue(lecteur.ouvertes[0].contains("/timeshift/a/b/"))
                assertTrue(lecteur.ouvertes[1].contains("/streaming/timeshift.php?"))
                assertTrue(donnees.passage(chaine.id) is Passage.Libre)
            }
        }

    /** Ce qui s'enregistre est le direct : une relecture de la même chaîne n'a rien à y voir. */
    @Test
    fun enregistrerLaChaineRevueCedeLaPlaceEtLeDit() =
        essai {
            revoir(-3)
            attendreImage()
            enCours.value = EnCours(1, chaine.liste, chaine.trace, MutableStateFlow(false), CompletableDeferred())
            delay(500)
            assertTrue(lecteur.ouvert)
            val film = FauxEnregistrement(gardien, chaine.liste)
            assertTrue(film.accorde())
            attendre { it == EtatLecture.Echec(CauseArret.ENREGISTREMENT_EN_COURS) }
            assertTrue(lecteur.suivies.isEmpty())
            assertEquals(1, lecteur.ouvertes.size)
            film.finir()
        }

    /** Un flux qui avance à la seconde ne doit pas être ramené à la minute. */
    @Test
    fun unSautDansLeFluxEstExact() =
        essai {
            revoir(-3)
            attendreImage()
            lecteur.deplacable = true
            lecteur.emettre(Constat(imageAffichee = true, enLecture = true, positionMs = 59_000))
            zappeur.allerA(zappeur.heureRevue()!! + MINUTE)
            assertEquals(119_000L, lecteur.constat().positionMs)
            assertEquals(1, lecteur.ouvertes.size)
        }

    @Test
    fun laPauseTientApresUnPassageEnArrierePlan() =
        essai {
            revoir(-3)
            attendreImage()
            emettre(12)
            zappeur.basculerPause()
            zappeur.suspendre()
            zappeur.continuer()
            attendreOuvertures(2)
            assertTrue(zappeur.etat.value!!.enPause && lecteur.enPause)
            // Choisir le direct, lui, relance la lecture.
            zappeur.direct()
            attendreOuvertures(3)
            assertFalse(zappeur.etat.value!!.enPause)
        }

    @Test
    fun unProgrammeALaLimiteDAgeSeRegardeJusquAuBout() =
        essai {
            // Commencé il y a un peu moins de trois jours : la limite passe pendant qu'on le regarde.
            val debut = maintenant - 72 * HEURE + 5 * MINUTE
            zappeur.regarder(Regard(chaine, null, revue = Revue(debut, debut, debut + HEURE, "Limite")))
            attendreImage()
            emettre(20)
            maintenant += 10 * MINUTE
            zappeur.allerA(debut + 30 * MINUTE)
            attendreOuvertures(2)
        }
}
