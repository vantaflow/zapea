package app.zapea.tv

import android.os.SystemClock
import android.view.SurfaceView
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.enregistrement.PAQUET
import app.zapea.coeur.lecture.CauseArret
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Parental
import app.zapea.tv.lecture.EnCours
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.lecture.VideoEcrite
import app.zapea.tv.lecture.Zappeur
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Du direct au fichier, et retour. L'enregistreur est joué par l'essai, dans le même ordre que le vrai. */
@RunWith(AndroidJUnit4::class)
class EnregistrerZappingTest : EssaiBase() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lecteur = FauxLecteur()
    private val enCours = MutableStateFlow<EnCours?>(null)

    /** Très patient : une place oubliée ferait échouer l'essai, au lieu de le ralentir. */
    private val gardien = Gardien({ donnees.abonnement(it) }, { _, _ -> }, 60_000)
    private lateinit var zappeur: Zappeur
    private var liste = 0L

    /** Tous les états passés à l'écran. */
    private val vus = mutableListOf<EtatLecture?>()

    /** Ce qui s'écrit, sans fichier. */
    private class Feinte : VideoEcrite {
        var direct = 1_880L
        var coutures = emptyList<Long>()

        /** Vrai : une couture par paquet, et un paquet toutes les cinq millisecondes. */
        var rafale = false
        private val debut = SystemClock.elapsedRealtime()

        override fun lire(
            depart: Long,
            position: Long,
            tampon: ByteArray,
            debut: Int,
            longueur: Int,
        ): Int = -1

        override fun direct(): Long =
            if (rafale) direct + (SystemClock.elapsedRealtime() - debut) / 5 * PAQUET else direct

        override fun suiteDe(depart: Long): Long? =
            if (rafale) depart + PAQUET else coutures.firstOrNull { it > depart }
    }

    private val video = Feinte()

    @After
    fun arreter() = finir(portee)

    private fun essai(
        acces: Acces = Acces.Fichier,
        action: suspend () -> Unit,
    ) = runBlocking {
        withContext(Dispatchers.Main) {
            liste = donnees.ajouterListe("Liste", acces)
            val chaines = listOf("A", "B").asSequence().map { ChaineImportee(it, "G", "m:|$it", "r$it", "a:$it") }
            donnees.importer(liste, chaines)
            val rythme = Rythme(listOf(100, 100, 100), refusMs = 100, stableMs = 400, silenceMs = 1_000)
            val surface = SurfaceView(contexte)
            val enLigne = MutableStateFlow(true)
            zappeur = Zappeur(donnees, lecteur, surface, portee, enLigne, gardien, enCours, rythme = rythme)
            portee.launch { zappeur.etat.collect { vus += it?.etat } }
            action()
        }
    }

    private suspend fun lue(rang: Int): Chaine = donnees.chaines(liste, rang, 1).single()

    private suspend fun attendre(voulu: (EtatLecture?) -> Boolean) {
        repeat(300) {
            if (voulu(zappeur.etat.value?.etat)) return
            delay(20)
        }
        throw AssertionError("vu ${zappeur.etat.value}, ouvertes ${lecteur.ouvertes}, suivies ${lecteur.suivies}")
    }

    private suspend fun attendreImage(
        directs: Int,
        fichiers: Int,
    ) = attendre { it is EtatLecture.Image && lecteur.ouvertes.size == directs && lecteur.suivies.size == fichiers }

    private suspend fun regarder(rang: Int) {
        zappeur.regarder(lue(rang), null)
        attendre { it is EtatLecture.Image }
    }

    private inner class Enregistrement(
        private val place: FauxEnregistrement,
    ) {
        val prete = enCours.value!!.video as CompletableDeferred<VideoEcrite?>

        /** La place, puis l'annonce, puis la fin de la vidéo : sinon la chaîne serait refusée par son propre film. */
        suspend fun finir(dernier: Constat = Constat(imageAffichee = true, terminee = true)) {
            place.finir()
            enCours.value = null
            if (!prete.complete(null)) lecteur.emettre(dernier)
        }
    }

    /** L'annonce d'abord, puis la place. */
    private suspend fun enregistrer(chaine: Chaine): Enregistrement {
        val id = donnees.enregistrements.inscrire(chaine.id, "Titre", "/mnt/essai")!!.id
        enCours.value = EnCours(id, chaine.liste, chaine.trace, MutableStateFlow(false), CompletableDeferred())
        val place = FauxEnregistrement(gardien, chaine.liste)
        assertTrue(place.accorde())
        return Enregistrement(place)
    }

    @Test
    fun lImageRevientDepuisLeFichierSansPlace() =
        essai {
            regarder(0)
            val film = enregistrer(lue(0))
            assertFalse(lecteur.ouvert)
            assertEquals(EtatLecture.VersFichier, zappeur.etat.value!!.etat)
            delay(1_500)
            // Ni image, ni panne : elle attend le premier octet, même longtemps.
            assertEquals(EtatLecture.VersFichier, zappeur.etat.value!!.etat)
            film.prete.complete(video)
            attendreImage(directs = 1, fichiers = 1)
            assertEquals(video to 1_880L, lecteur.suivies.single())

            // À une couture, l'image repart juste après, sans rien annoncer.
            video.coutures = listOf(3_760L, 5_640L)
            repeat(2) { deja ->
                lecteur.emettre(Constat(imageAffichee = true, terminee = true))
                attendreImage(directs = 1, fichiers = deja + 2)
            }
            assertEquals(listOf(1_880L, 3_760L, 5_640L), lecteur.suivies.map { it.second })

            // Quitter l'écran puis y revenir reprend près du direct, sans connexion.
            zappeur.suspendre()
            video.direct = 9_400L
            zappeur.continuer()
            attendreImage(directs = 1, fichiers = 4)
            assertEquals(9_400L, lecteur.suivies.last().second)
            assertFalse("$vus", vus.any { it is EtatLecture.Essai || it is EtatLecture.Echec })
            film.finir()
        }

    @Test
    fun aDeuxConnexionsLeDirectSeFermeQuandMeme() =
        essai(Acces.Xtream("tele.invalid", "moi", "a")) {
            donnees.noterConnexions(donnees.acces(liste)!!, 2)
            regarder(0)
            val film = enregistrer(lue(0))
            attendre { !lecteur.ouvert }
            film.prete.complete(video)
            attendreImage(directs = 1, fichiers = 1)
            // Une autre chaîne, elle, a droit à la seconde connexion.
            zappeur.zapper(true)
            attendreImage(directs = 2, fichiers = 1)
            assertEquals("a:B", lecteur.ouvertes.last())
            film.finir()
        }

    @Test
    fun laFinRameneAuDirectSansCompterDePanne() =
        essai {
            regarder(0)
            repeat(5) { tour ->
                val film = enregistrer(lue(0))
                film.prete.complete(video)
                attendreImage(directs = tour + 1, fichiers = tour + 1)
                film.finir()
                attendreImage(directs = tour + 2, fichiers = tour + 1)
            }
            assertFalse("$vus", vus.any { it is EtatLecture.Essai || it is EtatLecture.Echec })
            assertFalse(lecteur.doublee)
        }

    @Test
    fun unRefusRameneAuDirect() =
        essai {
            regarder(0)
            val film = enregistrer(lue(0))
            attendre { it == EtatLecture.VersFichier }
            film.finir()
            attendreImage(directs = 2, fichiers = 0)
            assertFalse("$vus", vus.any { it is EtatLecture.Essai || it is EtatLecture.Echec })
        }

    /** Le lecteur ne sait plus lire ce qui s'écrit : une panne comme les autres, sans rien demander au fournisseur. */
    @Test
    fun unFichierIllisibleCompteCommeUnePanne() =
        essai {
            regarder(0)
            val film = enregistrer(lue(0))
            film.prete.complete(video)
            attendreImage(directs = 1, fichiers = 1)
            repeat(3) { fois ->
                lecteur.emettre(Constat(panne = Panne.RESEAU))
                attendreImage(directs = 1, fichiers = fois + 2)
            }
            lecteur.emettre(Constat(panne = Panne.RESEAU))
            attendre { it == EtatLecture.Echec(CauseArret.MUETTE) }
            zappeur.reessayer()
            attendreImage(directs = 1, fichiers = 5)
            // La même panne une fois tout fini, ou juste avant une couture, ne se compte pas.
            video.coutures = listOf(3_760L)
            vus.clear()
            lecteur.emettre(Constat(panne = Panne.FORMAT))
            attendreImage(directs = 1, fichiers = 6)
            film.finir(Constat(panne = Panne.FORMAT))
            attendreImage(directs = 2, fichiers = 6)
            assertFalse("$vus", vus.any { it is EtatLecture.Essai || it is EtatLecture.Echec })
        }

    /** Un flux hostile peut faire des milliers de coutures : le lecteur ne se refait pas à chacune. */
    @Test
    fun desCouturesEnRafaleNeFontPasRefaireLeLecteurSansCesse() =
        essai {
            regarder(0)
            // Quelques centaines de coutures avant la première lecture, puis deux cents de plus par seconde.
            delay(1_500)
            video.rafale = true
            lecteur.boutsVides = true
            val film = enregistrer(lue(0))
            film.prete.complete(video)
            delay(3_700)
            // Trois bouts, une seconde, un bout, deux secondes, un bout, puis quatre secondes.
            val departs = lecteur.suivies.map { it.second }
            assertTrue("$departs", departs.size in 4..5)
            assertEquals(departs.distinct().sorted(), departs)
            // Chaque pause repart près du direct : les bouts sautés ne se lisent jamais.
            assertTrue("$departs", departs[3] - departs[2] > 100 * PAQUET)
            assertEquals(EtatLecture.VersFichier, zappeur.etat.value!!.etat)
            // Le flux redevient normal : l'image revient, et le compte repart de zéro.
            lecteur.boutsVides = false
            attendre { it is EtatLecture.Image }
            assertEquals(1, lecteur.ouvertes.size)
            film.finir()
        }

    @Test
    fun uneAutreChaineResteRefusee() =
        essai {
            regarder(0)
            val film = enregistrer(lue(0))
            film.prete.complete(video)
            attendreImage(directs = 1, fichiers = 1)
            zappeur.zapper(true)
            attendre { it == EtatLecture.Echec(CauseArret.ENREGISTREMENT_EN_COURS) }
            assertEquals(1, lecteur.ouvertes.size)
            // Y revenir la montre dans ce qui s'écrit, même renommée par une mise à jour de la liste.
            val renommee = ChaineImportee("A2", "G", "m:|A2", "rA", "a:A")
            donnees.importer(liste, sequenceOf(renommee, ChaineImportee("B", "G", "m:|B", "rB", "a:B")))
            zappeur.zapper(false)
            attendreImage(directs = 1, fichiers = 2)
            val regard = zappeur.etat.value!!.regard
            assertEquals("A2", regard.chaine.nom)
            film.finir()
        }

    @Test
    fun enregistrerUneAutreChaineNeToucheQuAuDirectQuIlRemplace() =
        essai {
            regarder(1)
            val film = enregistrer(lue(0))
            attendre { it == EtatLecture.Echec(CauseArret.ENREGISTREMENT_EN_COURS) }
            film.prete.complete(video)
            delay(500)
            assertTrue(lecteur.suivies.isEmpty())
            film.finir()
        }

    @Test
    fun verrouilleeElleRedemandeLeCode() =
        essai {
            val accord = Parental(donnees).choisir("0042", null)!!
            regarder(0)
            val film = enregistrer(lue(0))
            film.prete.complete(video)
            attendreImage(directs = 1, fichiers = 1)
            donnees.marquer(lue(0).id, Genre.VERROU, true)
            zappeur.verifier()
            attendre { it == EtatLecture.Verrou }
            val cache = zappeur.etat.value!!.regard
            assertEquals("", cache.chaine.nom)
            zappeur.autoriser(accord)
            attendreImage(directs = 1, fichiers = 2)
            // Comme en direct, le code ne vaut plus une fois l'application passée derrière une autre.
            zappeur.suspendre()
            zappeur.continuer()
            attendre { it == EtatLecture.Verrou }
            delay(500)
            assertEquals(2, lecteur.suivies.size)
            film.finir()
        }
}
