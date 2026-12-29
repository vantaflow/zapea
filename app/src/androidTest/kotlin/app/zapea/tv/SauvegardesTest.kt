package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.lecture.Usage
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.sauvegarde.CauseSauvegarde
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.video
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.listes.Catalogues
import app.zapea.tv.listes.Delais
import app.zapea.tv.listes.Guides
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.listes.Telechargement
import app.zapea.tv.sauvegarde.Issue
import app.zapea.tv.sauvegarde.Lecture
import app.zapea.tv.sauvegarde.Sauvegardes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.OutputStream

private const val MOT = "un mot inventé"

/** L'enchaînement complet, avec de vrais fichiers et un faux fournisseur. */
@RunWith(AndroidJUnit4::class)
class SauvegardesTest : EssaiListes() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val reseau = MutableStateFlow(true)
    private val fichier = File(contexte.cacheDir, "essai.zapea")
    private var demandes = 0

    @After
    fun nettoyer() {
        finir(portee)
        fichier.delete()
    }

    private fun sauvegardes(
        iterations: Int = 100_000,
        gardien: Gardien = Gardien(donnees::abonnement, journal::noter),
        films: Catalogues? = null,
    ): Sauvegardes {
        val telechargement = Telechargement(journal::noter, delais = Delais(5_000, 10_000))
        val guides = Guides(donnees, telechargement, journal::noter, { true }, portee, { 1_000_000_000L })
        val misesAJour = MisesAJour(donnees, importateur, portee, guides)
        return Sauvegardes(
            donnees = donnees,
            importateur = importateur,
            misesAJour = misesAJour,
            guides = guides,
            films = films ?: catalogues(),
            gardien = gardien,
            enLigne = reseau,
            portee = portee,
            noter = journal::noter,
            iterations = iterations,
        )
    }

    private fun catalogues() = Catalogues(donnees, Telechargement(journal::noter), journal::noter, { false }, portee)

    private suspend fun remplir() {
        reponses["/l"] = {
            demandes++
            texte("#EXTM3U\n#EXTINF:-1,Une\nhttp://x.invalid/une\n#EXTINF:-1,Deux\nhttp://x.invalid/deux\n")
        }
        importateur.ajouter("Adresse", Acces.M3u("http://localhost:${http.port}/l"))
        val liste = donnees.listes().single().id
        donnees.marquerFavori(donnees.chaines(liste, 1, 1).single().id, true)
        val grande = donnees.ajouterListe("Grande", Acces.Fichier)
        donnees.importer(grande, chaines(2_000)) { InfosListe() }
        demandes = 0
    }

    private suspend fun ecrire(sauvegardes: Sauvegardes = sauvegardes()) =
        sauvegardes.sauvegarder(MOT, "essai.zapea", fichier::outputStream, fichier::inputStream)

    @Test
    fun uneSauvegardeRevientEtSeMetAJourAuRetourDuReseau() =
        runBlocking {
            remplir()
            assertNull(sauvegardes().derniere())
            assertNull(ecrire())
            assertEquals("essai.zapea", sauvegardes().derniere()!!.lieu)

            donnees.fermer()
            ouvrirNeuve()
            demarrer()
            reseau.value = false
            val ici = sauvegardes()
            var vues = 0
            val lue = ici.preparer(MOT, fichier::inputStream) { vues = it } as Lecture.Prete
            assertEquals(2_000, vues)
            assertEquals(Issue.FAITE, ici.remplacer(lue, null))
            // Visible tout de suite, encore sans chaînes ; rien n'est demandé hors ligne.
            assertEquals(listOf(0, 2_000), donnees.listes().map { it.chaines })
            assertEquals(0, demandes)
        }

    /**
     * Le film tourne encore quand la personne confirme : il s'arrête, sa dernière position s'écrit avant la bascule, et
     * ne remplace pas celle qui revient.
     */
    @Test
    fun unePositionEnRetardNeRevientPas() =
        runBlocking {
            // Rien ne se met à jour ensuite : ce serveur n'existe pas.
            reseau.value = false
            val compte = donnees.ajouterListe("Compte", Acces.Xtream("http://x.invalid", "moi", "code"))
            donnees.importer(compte, chaines(1)) { InfosListe() }
            donnees.films.ranger(compte, Sorte.FILM, mapOf("5" to "Drames"))
            val drames = donnees.films.categories(compte, Sorte.FILM).single()
            donnees.films.remplir(drames.id, sequenceOf(TitreImporte("f:1", "Un film", "mkv")))
            val film = donnees.films.page(drames.id, 0, 1).single()
            val video = film.video()
            donnees.positions.garder(video, 60_000, 3_600_000, finie = false)
            assertNull(ecrire())

            val gardien = Gardien(donnees::abonnement, journal::noter)
            val films = catalogues()
            val ouverte = CompletableDeferred<Unit>()
            val regarde =
                launch(Dispatchers.Default) {
                    val fermer: suspend () -> Unit = { films.garder(video, 1_800_000, 3_600_000, finie = false) }
                    gardien.tenir(compte, Usage.LECTURE, fermer, { }) {
                        ouverte.complete(Unit)
                        awaitCancellation()
                    }
                }
            ouverte.await()
            val ici = sauvegardes(gardien = gardien, films = films)
            val lue = ici.preparer(MOT, fichier::inputStream) as Lecture.Prete
            assertEquals(Issue.FAITE, ici.remplacer(lue, null))
            regarde.join()
            films.finirEcritures()
            val commence = donnees.positions.commences(9).single()
            assertEquals(60_000L to "Un film", commence.position to commence.nom)
            assertFalse(commence.liste == compte)
            assertFalse(journal.lire().contains("Position non gardée"))
        }

    @Test
    fun leMauvaisMotDePasseEtLeFichierCoupeNeChangentRien() =
        runBlocking {
            remplir()
            val ici = sauvegardes()
            assertNull(ecrire(ici))
            val avant = donnees.listes()
            assertEquals(CauseSauvegarde.REFUSE, refus(ici, "un autre mot"))
            fichier.writeBytes(fichier.readBytes().dropLast(20).toByteArray())
            assertEquals(CauseSauvegarde.REFUSE, refus(ici, MOT))
            fichier.writeText("#EXTM3U\n".repeat(50))
            assertEquals(CauseSauvegarde.ETRANGER, refus(ici, MOT))
            fichier.delete()
            assertEquals(CauseSauvegarde.COUPE, refus(ici, MOT))
            assertEquals(avant, donnees.listes())
            assertFalse(journal.lire().contains(MOT))
        }

    private suspend fun refus(
        ici: Sauvegardes,
        mot: String,
    ) = (ici.preparer(mot, fichier::inputStream) as Lecture.Refusee).raison

    @Test
    fun unEmplacementRefuseOuUnFichierMalEcritSeDisent() =
        runBlocking {
            remplir()
            val ici = sauvegardes()
            val refuse: () -> OutputStream = { throw SecurityException() }
            assertEquals(CauseSauvegarde.EMPLACEMENT, ici.sauvegarder(MOT, null, refuse, null))
            // Un support qui perd la fin sans rien dire.
            val menteur: () -> OutputStream = {
                val vrai = fichier.outputStream()
                object : OutputStream() {
                    private var reste = 500

                    override fun write(b: Int) {
                        if (reste-- > 0) vrai.write(b)
                    }

                    override fun close() = vrai.close()
                }
            }
            assertEquals(CauseSauvegarde.REFUSE, ici.sauvegarder(MOT, null, menteur, fichier::inputStream))
            assertNull(ici.derniere())
            assertTrue(fichier.exists())
        }

    @Test
    fun unAncienFichierNEstVideQuUneFoisLaClePrete() =
        runBlocking {
            remplir()
            fichier.writeText("ancienne sauvegarde")
            val ici = sauvegardes(iterations = 2_000_000)
            val travail = launch(Dispatchers.Default) { ecrire(ici) }
            delay(500)
            assertEquals("ancienne sauvegarde", fichier.readText())
            travail.cancelAndJoin()
            assertEquals("ancienne sauvegarde", fichier.readText())
        }

    @Test
    fun leCalculDeLaCleSAnnule() =
        runBlocking {
            remplir()
            val ici = sauvegardes(iterations = 2_000_000)
            val travail = launch(Dispatchers.Default) { ecrire(ici) }
            delay(500)
            travail.cancelAndJoin()
            assertTrue(travail.isCancelled)
            assertNull(ici.derniere())
        }

    @Test
    fun uneCoupureDuReseauPendantLaLectureNeLaisseRien() =
        runBlocking {
            remplir()
            val ici = sauvegardes()
            assertNull(ecrire(ici))
            val moitie = fichier.readBytes().let { it.copyOf(it.size / 2) }
            val lue =
                ici.preparer(MOT, {
                    val debut = moitie.inputStream()
                    object : java.io.InputStream() {
                        override fun read(): Int = debut.read().also { if (it < 0) throw IOException() }
                    }
                })
            assertEquals(CauseSauvegarde.COUPE, (lue as Lecture.Refusee).raison)
            assertEquals(2, donnees.listes().size)
        }
}
