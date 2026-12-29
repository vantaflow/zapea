package app.zapea.tv

import android.view.SurfaceView
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.lecture.CauseArret
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.listes.Episode
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Titre
import app.zapea.tv.donnees.Video
import app.zapea.tv.donnees.video
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.lecture.Projecteur
import app.zapea.tv.lecture.Seance
import app.zapea.tv.lecture.Zappeur
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
private const val SERVEUR = "http://203.0.113.5"

/** Films et épisodes, avec un faux lecteur : ce qui s'ouvre, ce qui se reprend, et ce qui s'écrit. */
@RunWith(AndroidJUnit4::class)
class ProjecteurTest : EssaiBase() {
    private class Ecrite(
        val video: Video,
        val minutes: Long,
        val finie: Boolean,
    )

    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lecteur = FauxLecteur()
    private val reseau = MutableStateFlow(true)
    private val ecrites = mutableListOf<Ecrite>()

    /** Très patient : une place oubliée ferait échouer l'essai, au lieu de le ralentir. */
    private val gardien = Gardien({ donnees.abonnement(it) }, { _, _ -> }, 60_000)

    /** Ce qui se passe, dans l'ordre : textes du catalogue arrêtés, puis ouverture. */
    private val gestes = mutableListOf<String>()
    private var temps = 0L

    /** Faux : une autre application est passée devant. */
    private var devant = true
    private lateinit var projecteur: Projecteur
    private lateinit var films: List<Titre>
    private lateinit var serie: Titre
    private var liste = 0L

    @After
    fun arreter() = finir(portee)

    private fun essai(
        ecritureMs: Long = 60_000,
        action: suspend () -> Unit,
    ) = runBlocking {
        withContext(Dispatchers.Main) {
            liste = donnees.ajouterListe("Compte", Acces.Xtream(SERVEUR, "moi", "code"))
            donnees.importer(liste, sequenceOf(ChaineImportee("Une", "Info", "x:1")))
            val deux = listOf(1, 2).map { TitreImporte("f:$it", "Film $it", "mkv") }
            films = remplir(Sorte.FILM, deux)
            serie = remplir(Sorte.SERIE, listOf(TitreImporte("s:7", "Une série", sorte = Sorte.SERIE))).single()
            lecteur.deplacable = true
            lecteur.dureeMs = 100 * MINUTE
            projecteur =
                Projecteur(
                    donnees = donnees,
                    lecteur = lecteur,
                    surface = SurfaceView(contexte),
                    portee = portee,
                    enLigne = reseau,
                    gardien = gardien,
                    devant = { devant },
                    garder = { video, position, _, finie -> ecrites += Ecrite(video, position / MINUTE, finie) },
                    ceder = { gestes += "céder, ouvert=${lecteur.ouvert}" },
                    rythme = Rythme(listOf(100, 100, 100), refusMs = 100, stableMs = 60_000, silenceMs = 1_000),
                    ecritureMs = ecritureMs,
                    horloge = { temps },
                )
            action()
            assertFalse("deux flux en même temps", lecteur.doublee)
        }
    }

    private suspend fun remplir(
        sorte: Sorte,
        titres: List<TitreImporte>,
    ): List<Titre> {
        donnees.films.ranger(liste, sorte, mapOf("5" to "Catégorie"))
        val categorie = donnees.films.categories(liste, sorte).single()
        donnees.films.remplir(categorie.id, titres.asSequence())
        return donnees.films.page(categorie.id, 0, 9)
    }

    private fun seance(): Seance = projecteur.etat.value!!

    private suspend fun attendre(voulu: () -> Boolean) {
        repeat(300) {
            if (voulu()) return
            delay(20)
        }
        throw AssertionError("vu ${projecteur.etat.value}, ouvertures ${lecteur.departs}")
    }

    private suspend fun attendreOuvertures(nombre: Int) {
        attendre { lecteur.ouvertes.size >= nombre && projecteur.etat.value?.etat is EtatLecture.Image }
        assertEquals("${lecteur.departs}", nombre, lecteur.ouvertes.size)
    }

    private suspend fun attendreArret(cause: CauseArret) = attendre { seance().etat == EtatLecture.Echec(cause) }

    private suspend fun regarder(
        minutes: Long = 0,
        accord: Accord? = null,
    ) {
        projecteur.regarder(films[0].video(), "Film 1", minutes * MINUTE, accord)
        attendreOuvertures(1)
    }

    private fun image(minutes: Long) = Constat(imageAffichee = true, enLecture = true, positionMs = minutes * MINUTE)

    private fun minutesEcrites() = ecrites.map { it.minutes }

    private suspend fun verrouiller(): Accord {
        val accord = Parental(donnees).choisir("1234", null)!!
        val categorie = donnees.films.categories(liste, Sorte.FILM).single()
        donnees.verrouillerCategorie(categorie.id)
        return accord
    }

    @Test
    fun leFilmPartDeLEndroitDemandeEtDonneSonOrigine() =
        essai {
            regarder(minutes = 42)
            assertEquals(listOf("$SERVEUR/movie/moi/code/1.mkv"), lecteur.ouvertes)
            assertEquals(listOf(42 * MINUTE), lecteur.departs)
            // Pour D-29 : le lecteur saura que cette liste vient d'internet.
            assertTrue("${lecteur.origines}", lecteur.origines.single()!!.startsWith("$SERVEUR/"))
            assertEquals(listOf(true, 100 * MINUTE), listOf(seance().avancer, seance().dureeMs))
            assertEquals(42 * MINUTE, projecteur.position())
            assertEquals(listOf("céder, ouvert=false"), gestes)
        }

    @Test
    fun unFilmCoupeSeRouvreOuIlEtait() =
        essai {
            regarder(minutes = 10)
            lecteur.emettre(image(12))
            // Une panne arrive sans position : la dernière connue est gardée.
            lecteur.emettre(Constat(panne = Panne.RESEAU))
            attendreOuvertures(2)
            assertEquals(listOf(10 * MINUTE, 12 * MINUTE), lecteur.departs)
            assertEquals(listOf(12L), minutesEcrites())
            // Un flux qui s'arrête à mi-chemin sans erreur est coupé, lui aussi.
            lecteur.emettre(image(40).copy(terminee = true))
            attendreOuvertures(3)
            assertEquals(40 * MINUTE, lecteur.departs.last())
            assertFalse(seance().finie)
        }

    @Test
    fun auBoutLaSuitePeutEtreProposee() =
        essai {
            regarder(minutes = 90)
            temps += 9 * MINUTE
            lecteur.emettre(image(99).copy(terminee = true))
            attendreArret(CauseArret.FINIE)
            assertEquals(true to true, seance().finie to seance().enchainer)
            val derniere = ecrites.last()
            assertEquals(99L to true, derniere.minutes to derniere.finie)
            assertFalse(lecteur.ouvert)
            assertEquals(1, lecteur.ouvertes.size)
        }

    /** « Abonnement expiré », en dix secondes et sans sauts : la fin de ce message n'est pas celle du film. */
    @Test
    fun unMessageALaPlaceDuFilmNePerdPasLaPlaceGardee() =
        essai(ecritureMs = 100) {
            lecteur.deplacable = false
            lecteur.dureeMs = 0
            regarder(minutes = 60)
            temps += 10_000
            lecteur.emettre(image(0).copy(positionMs = 10_000, terminee = true))
            attendreArret(CauseArret.FINIE)
            assertFalse(seance().enchainer)
            projecteur.fermer()
            assertTrue("${minutesEcrites()}", ecrites.isEmpty())
        }

    /** Plus long, avec sa durée, et chez un serveur qui accepte les sauts : la fiche, elle, annonce un vrai film. */
    @Test
    fun uneVideoBienPlusCourteQueSaFicheNEcritRien() =
        essai(ecritureMs = 100) {
            lecteur.dureeMs = 90_000
            projecteur.regarder(films[0].video(), "Film 1", dureeFicheMs = 100 * MINUTE)
            attendreOuvertures(1)
            temps += 90_000
            lecteur.emettre(image(0).copy(positionMs = 90_000))
            delay(300)
            lecteur.emettre(image(0).copy(positionMs = 90_000, terminee = true))
            attendreArret(CauseArret.FINIE)
            assertFalse("la suite partirait seule", seance().enchainer)
            assertTrue("${minutesEcrites()}", ecrites.isEmpty())
        }

    /** Sans durée connue, un flux coupé ressemble à une fin : la place est gardée, le film n'est pas « vu ». */
    @Test
    fun unFluxCoupeTropTotNEstPasUnFilmFini() =
        essai {
            lecteur.dureeMs = 0
            projecteur.regarder(films[0].video(), "Film 1", dureeFicheMs = 100 * MINUTE)
            attendreOuvertures(1)
            temps += 5 * MINUTE
            lecteur.emettre(image(5).copy(terminee = true))
            attendreArret(CauseArret.FINIE)
            assertFalse(seance().enchainer)
            assertEquals(5L to false, ecrites.last().minutes to ecrites.last().finie)
        }

    /** Des épisodes piégés d'une seconde se suivraient sans fin, tous marqués « vu ». */
    @Test
    fun uneDureeFausseNeLancePasLaSuite() =
        essai {
            lecteur.dureeMs = 1_000
            regarder()
            temps += 1_000
            lecteur.emettre(Constat(imageAffichee = true, enLecture = true, positionMs = 1_000, terminee = true))
            attendreArret(CauseArret.FINIE)
            assertEquals(true to false, seance().finie to seance().enchainer)
        }

    @Test
    fun unFormatNonLuDitSaCauseSansRienEcrire() =
        essai {
            lecteur.panne = { Panne.FORMAT }
            projecteur.regarder(films[0].video(), "Film 1", 42 * MINUTE)
            attendreArret(CauseArret.FORMAT)
            assertEquals(1, lecteur.ouvertes.size)
            projecteur.fermer()
            assertTrue("la position gardée serait perdue", ecrites.isEmpty())
        }

    @Test
    fun unRefusNEstRedemandeQuUneFois() =
        essai {
            lecteur.panne = { Panne.REFUS }
            projecteur.regarder(films[0].video(), "Film 1", 42 * MINUTE)
            attendreArret(CauseArret.PEUT_ETRE_COMPLET)
            delay(500)
            assertEquals(2, lecteur.ouvertes.size)
            // Réessayer repart du même endroit, ou du début si on le demande.
            lecteur.panne = { null }
            projecteur.reessayer()
            attendreOuvertures(3)
            projecteur.reessayer(depuisLeDebut = true)
            attendreOuvertures(4)
            assertEquals(listOf(42L, 42, 42, 0), lecteur.departs.map { it / MINUTE })
        }

    @Test
    fun laPositionSEcritRegulierementEtAChaqueGeste() =
        essai(ecritureMs = 200) {
            regarder()
            lecteur.emettre(image(1))
            attendre { ecrites.size >= 2 }
            assertEquals(setOf(1L), minutesEcrites().toSet())
            assertEquals(films[0].video(), ecrites.first().video)
            projecteur.basculerPause()
            assertTrue(seance().enPause && lecteur.enPause)
            // En pause, une seule écriture suffit.
            val avant = ecrites.size
            delay(700)
            assertEquals(avant, ecrites.size)
            projecteur.basculerPause()
            projecteur.allerA(30 * MINUTE)
            assertEquals(30L, ecrites.last().minutes)
            lecteur.emettre(image(31))
            projecteur.fermer()
            assertEquals(31L, ecrites.last().minutes)
            assertNull(projecteur.etat.value)
        }

    @Test
    fun cinqAppuisFontUnSeulSautDansLeFilm() =
        essai {
            regarder(minutes = 10)
            repeat(5) { projecteur.sauter(MINUTE) }
            assertEquals(15 * MINUTE, projecteur.position())
            attendre { ecrites.isNotEmpty() }
            assertEquals(listOf(15L), minutesEcrites())
            assertEquals(1, lecteur.ouvertes.size)
            projecteur.sauter(-60 * MINUTE)
            assertEquals(0L, projecteur.position())
            projecteur.sauter(1_000 * MINUTE)
            assertEquals(100 * MINUTE - 1_000, projecteur.position())
        }

    /** Critère 5 : il se lit depuis le début, le dit, et la place gardée n'est pas perdue. */
    @Test
    fun sansSautsLeFilmLeDitEtNePerdPasLaPlaceGardee() =
        essai(ecritureMs = 100) {
            lecteur.deplacable = false
            regarder(minutes = 60)
            assertEquals(false, seance().avancer)
            lecteur.emettre(image(5))
            projecteur.sauter(MINUTE)
            projecteur.allerA(70 * MINUTE)
            assertEquals(5 * MINUTE, projecteur.position())
            delay(500)
            assertTrue("${minutesEcrites()}", ecrites.isEmpty())
            // Une coupure tardive ne relance pas le film du début à l'insu de la personne.
            lecteur.emettre(Constat(panne = Panne.RESEAU))
            attendreArret(CauseArret.MUETTE)
            delay(500)
            assertEquals(1, lecteur.ouvertes.size)
            // Réessayer le relit du début ; la place ne bouge qu'une fois dépassée.
            projecteur.reessayer()
            attendreOuvertures(2)
            lecteur.emettre(image(59))
            delay(300)
            assertTrue("${minutesEcrites()}", ecrites.isEmpty())
            lecteur.emettre(image(61))
            attendre { ecrites.isNotEmpty() }
            assertEquals(61L, ecrites.first().minutes)
        }

    /** Le verrou est relu à chaque ouverture, nouvel essai compris. */
    @Test
    fun unVerrouPoseEntreDeuxEssaisArreteTout() =
        essai {
            regarder(minutes = 10)
            verrouiller()
            lecteur.emettre(Constat(panne = Panne.RESEAU))
            attendre { seance().etat == EtatLecture.Verrou }
            assertEquals("", seance().nom)
            assertEquals(1, lecteur.ouvertes.size)
            assertFalse(lecteur.ouvert)
        }

    @Test
    fun lAccordTientPourCeFilmEtPasPourLeSuivant() =
        essai {
            val accord = verrouiller()
            regarder(accord = accord)
            lecteur.emettre(Constat(panne = Panne.RESEAU))
            attendreOuvertures(2)
            projecteur.regarder(films[1].video(), "Film 2")
            attendre { seance().etat == EtatLecture.Verrou }
            assertEquals(2, lecteur.ouvertes.size)
            // Fermé, puis rouvert sans le code : il est redemandé.
            projecteur.regarder(films[0].video(), "Film 1", accord = accord)
            attendreOuvertures(3)
            projecteur.fermer()
            projecteur.regarder(films[0].video(), "Film 1")
            attendre { seance().etat == EtatLecture.Verrou }
            assertEquals(3, lecteur.ouvertes.size)
        }

    /** Une demande partie juste avant peut arriver trop tard : personne n'est plus devant l'écran. */
    @Test
    fun derriereUneAutreApplicationRienNeSOuvre() =
        essai {
            devant = false
            val accord = verrouiller()
            projecteur.regarder(films[0].video(), "Film 1", accord = accord)
            delay(500)
            assertEquals(null to 0, projecteur.etat.value to lecteur.ouvertes.size)

            // De retour, rien ne part seul, et le code n'a pas été gardé.
            devant = true
            projecteur.reessayer()
            delay(500)
            assertEquals(0, lecteur.ouvertes.size)
            regarder(accord = accord)
            // Toujours en panne : il retente de lui-même avant de s'arrêter.
            lecteur.panne = { Panne.FORMAT }
            lecteur.emettre(Constat(panne = Panne.FORMAT))
            attendreArret(CauseArret.FORMAT)
            val ouvertes = lecteur.ouvertes.size
            devant = false
            projecteur.reessayer()
            delay(500)
            assertEquals(null to ouvertes, projecteur.etat.value to lecteur.ouvertes.size)
            assertFalse(lecteur.ouvert)
        }

    /** Beaucoup de comptes n'admettent qu'une connexion : tout est fermé avant chaque ouverture. */
    @Test
    fun lEpisodeSuivantNOuvreJamaisUneSecondeConnexion() =
        essai {
            val episodes = listOf(Episode("e:71", 1, 1, "Un", "mkv", 0), Episode("e:72", 1, 2, "Deux", "avi", 0))
            projecteur.regarder(serie.video(episodes[0]), "Un")
            attendreOuvertures(1)
            lecteur.emettre(image(5))
            projecteur.regarder(serie.video(episodes[1]), "Deux")
            attendreOuvertures(2)
            val attendues = listOf("71.mkv", "72.avi").map { "$SERVEUR/series/moi/code/$it" }
            assertEquals(attendues, lecteur.ouvertes)
            assertEquals(List(2) { "céder, ouvert=false" }, gestes)
            // Le premier garde sa place, sous son propre nom.
            assertEquals(serie.video(episodes[0]) to 5L, ecrites.single().let { it.video to it.minutes })
            // Cinq appuis de suite n'ouvrent que le dernier demandé.
            repeat(5) { projecteur.regarder(films[it % 2].video(), "Film") }
            attendreOuvertures(3)
            assertTrue(lecteur.ouvertes.last().endsWith("/1.mkv"))
        }

    /** Une chaîne et un film ont chacun leur lecteur : seul le gardien empêche deux connexions. */
    @Test
    fun leFilmFermeLaChaineAvantDeSOuvrir() =
        essai {
            val tele = FauxLecteur()
            val surface = SurfaceView(contexte)
            val zappeur = Zappeur(donnees, tele, surface, portee, reseau, gardien, MutableStateFlow(null))
            zappeur.regarder(donnees.chaines(liste, 0, 1).single(), null)
            attendre { zappeur.etat.value?.etat is EtatLecture.Image }
            val coupure = Job()
            tele.retard = coupure
            projecteur.regarder(films[0].video(), "Film 1")
            attendre { !tele.ouvert }
            delay(500)
            assertTrue("${lecteur.departs}", lecteur.ouvertes.isEmpty())
            coupure.complete()
            attendreOuvertures(1)
            // Remplacée, la chaîne ne revient pas seule reprendre la place.
            delay(800)
            assertNull(zappeur.etat.value)
            assertEquals(1 to 1, tele.ouvertes.size to tele.fermetures)
            assertTrue(lecteur.ouvert)
        }

    @Test
    fun unEnregistrementFaitRefuserLeFilm() =
        essai {
            val enregistrement = FauxEnregistrement(gardien, liste)
            assertTrue(enregistrement.accorde())
            projecteur.regarder(films[0].video(), "Film 1", 42 * MINUTE)
            attendreArret(CauseArret.ENREGISTREMENT_EN_COURS)
            delay(500)
            assertTrue("${lecteur.departs}", lecteur.ouvertes.isEmpty())
            assertTrue("${minutesEcrites()}", ecrites.isEmpty())
            enregistrement.finir()
            projecteur.reessayer()
            attendreOuvertures(1)
            assertEquals(listOf(42 * MINUTE), lecteur.departs)
        }

    @Test
    fun unFilmCedeGardeSaPositionEtNeSeRouvrePas() =
        essai {
            regarder(minutes = 10)
            lecteur.emettre(image(25))
            val enregistrement = FauxEnregistrement(gardien, liste)
            assertTrue(enregistrement.accorde())
            assertFalse(lecteur.ouvert)
            attendreArret(CauseArret.ENREGISTREMENT_EN_COURS)
            assertEquals(listOf(25L), minutesEcrites())
            delay(800)
            assertEquals(1, lecteur.ouvertes.size)
            enregistrement.finir()
            projecteur.reessayer()
            attendreOuvertures(2)
            assertEquals(25 * MINUTE, lecteur.departs.last())
        }

    @Test
    fun horsLigneLeFilmAttendPuisReprend() =
        essai {
            regarder(minutes = 10)
            lecteur.emettre(image(20))
            reseau.value = false
            lecteur.emettre(Constat(panne = Panne.RESEAU))
            attendre { seance().etat == EtatLecture.HorsLigne }
            assertEquals(20L, ecrites.last().minutes)
            reseau.value = true
            attendreOuvertures(2)
            assertEquals(20 * MINUTE, lecteur.departs.last())
        }

    @Test
    fun unTitreDisparuOuUnCompteIllisibleLeDit() =
        essai {
            donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Neuve"))
            projecteur.regarder(films[0].video(), "Film 1")
            attendreArret(CauseArret.ABSENTE)
            assertTrue(lecteur.ouvertes.isEmpty())
        }

    /** Une erreur ou un journal qui citerait ces objets ne dirait ni le nom, ni la clé. */
    @Test
    fun niNomNiCleDansCeQuiSEcrit() =
        essai {
            regarder()
            val textes = listOf(seance(), films[0].video(), films[0], films[0].trace).joinToString()
            listOf("Film 1", "f:1", "moi", SERVEUR).forEach { assertFalse("$it dans $textes", textes.contains(it)) }
        }
}
