package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.guide.recherche
import app.zapea.coeur.lecture.Usage
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.INDEX_DEPUIS
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.listes.Catalogues
import app.zapea.tv.listes.Delais
import app.zapea.tv.listes.EtatIndex
import app.zapea.tv.listes.Indexeur
import app.zapea.tv.listes.Marche
import app.zapea.tv.listes.Telechargement
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FilterInputStream
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

private const val UTILISATEUR = "quelquun-invente"
private const val CODE = "code-invente"
private const val REPOS_MS = 1_000L

/** Assez long pour qu'une demande de trop se voie, pauses entre deux catégories comprises. */
private const val CALME_MS = 1_500L

/** La recherche complète se prépare une catégorie après l'autre, et passe après tout le reste. */
@RunWith(AndroidJUnit4::class)
class IndexeurTest : EssaiListes() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val vus = Collections.synchronizedList(mutableListOf<String>())
    private val appels = Collections.synchronizedMap(mutableMapOf<String, () -> ReponseEssai>())
    private val video = MutableStateFlow(false)
    private val reseau = MutableStateFlow(true)

    @Volatile
    private var place = 1_000_000_000L
    private lateinit var indexeur: Indexeur

    private val catalogue = listOf("get_vod_categories", "get_series_categories")
    private val drames = "get_vod_streams&category_id=1"
    private val feuilletons = "get_series&category_id=1"
    private val comedies = "get_vod_streams&category_id=2"
    private val nuit = "get_vod_streams&category_id=3"

    /** Films et séries alternent : un passage coupé trouve déjà des deux. */
    private val toutes = listOf(drames, feuilletons, comedies, nuit)

    @Before
    fun fournisseur() {
        appels["get_vod_categories"] = { texte(categories("1" to "Drames", "2" to "Comédies", "3" to "Nuit")) }
        appels["get_series_categories"] = { texte(categories("1" to "Feuilletons")) }
        appels[drames] = { texte(films(1..3, "1")) }
        appels[feuilletons] = { texte("[{\"series_id\":7,\"name\":\"Série inventée\",\"category_id\":\"1\"}]") }
        appels[comedies] = { texte(films(11..13, "2")) }
        appels[nuit] = { texte(films(21..23, "3")) }
        reponses["/player_api.php"] = { adresse ->
            val action = adresse.substringAfter("&action=")
            vus += action
            appels[action]?.invoke() ?: ReponseEssai("404 Absent")
        }
        indexeur = nouveau()
    }

    @After
    fun arreterLesDemandes() = finir(portee)

    private fun nouveau(occupe: Flow<Boolean> = video): Indexeur {
        val telechargement = Telechargement(journal::noter, delais = Delais(5_000, 10_000))
        val catalogues = Catalogues(donnees, telechargement, journal::noter, { reseau.value }, portee)
        return Indexeur(donnees, catalogues, occupe, reseau, { place }, portee, journal::noter, REPOS_MS)
    }

    private fun categories(vararg toutes: Pair<String, String>) =
        toutes.joinToString(",", "[", "]") { (id, nom) -> "{\"category_id\":\"$id\",\"category_name\":\"$nom\"}" }

    private fun films(
        numeros: IntRange,
        categorie: String,
    ) = numeros.joinToString(",", "[", "]") {
        "{\"stream_id\":$it,\"name\":\"Film inventé $it\",\"category_id\":\"$categorie\"}"
    }

    private suspend fun compte(): Long {
        val acces = Acces.Xtream("localhost:${http.port}", UTILISATEUR, CODE)
        val liste = donnees.ajouterListe("Compte", acces)
        donnees.importer(liste, sequenceOf(ChaineImportee("Une", "Info", "x:1")))
        return liste
    }

    /** L'application est à l'écran, et la personne demande la recherche complète. */
    private suspend fun lancer() {
        indexeur.demarrer()
        indexeur.devant(true)
        indexeur.preparer()
    }

    private suspend fun jusquA(condition: (EtatIndex) -> Boolean): EtatIndex =
        try {
            withTimeout(40_000) { indexeur.etat.first(condition) }
        } catch (e: Exception) {
            throw AssertionError("resté à ${indexeur.etat.value}, demandes $vus", e)
        }

    private suspend fun jusquALaFin() = jusquA { it.marche == Marche.ARRETEE && it.complet }

    private suspend fun jusquALaDemande(action: String) =
        try {
            withTimeout(20_000) { while (vus.lastOrNull() != action) delay(20) }
        } catch (e: Exception) {
            throw AssertionError("attendu $action, vu $vus", e)
        }

    /** La réponse n'arrive jamais : le passage s'arrête sur cette catégorie. */
    private suspend fun lancerJusquA(action: String) {
        val normale = appels.getValue(action)
        appels[action] = { ReponseEssai(corps = Lent()) }
        lancer()
        jusquALaDemande(action)
        delay(200)
        appels[action] = normale
    }

    private suspend fun trouves(texte: String): Int {
        val lus = donnees.repertoire.chercher(recherche(texte)!!)
        return lus.films.size + lus.series.size
    }

    /** Rien de plus n'est demandé, même en attendant. */
    private suspend fun verifierSilence() {
        val avant = vus.toList()
        delay(CALME_MS)
        assertEquals(avant, vus.toList())
    }

    @Test
    fun ilAvanceDitOuIlEnEstEtFinit() =
        runBlocking {
            val liste = compte()
            val dits = CopyOnWriteArrayList<Int>()
            val ecoute =
                launch(Dispatchers.Default) {
                    indexeur.etat.collect { if (it.marche == Marche.EN_COURS && it.categories > 0) dits += it.faites }
                }
            lancer()
            val fin = jusquALaFin()
            assertEquals(catalogue + toutes, vus.toList())
            assertEquals(listOf(0, 1, 2, 3, 4), dits.distinct())
            assertEquals(listOf(4, 4, 10, 0), fin.run { listOf(categories, connues, titres, sautees) })
            assertNull(fin.cause)
            assertNotNull(fin.date)
            assertNull(donnees.reglage(INDEX_DEPUIS))
            ecoute.cancelAndJoin()

            // Tout se cherche, mais rien n'est entré au catalogue.
            assertEquals(10, trouves("inv"))
            val rangees = donnees.films.categories(liste, Sorte.FILM)
            assertEquals(listOf(0, 0, 0), rangees.map { donnees.films.nombre(it.id) })

            // « Mettre à jour » relit tout, même ce qui vient de l'être.
            vus.clear()
            indexeur.preparer()
            jusquA { it.marche == Marche.EN_COURS }
            jusquALaFin()
            assertEquals(toutes, vus.toList())
            val note = journal.lire()
            assertTrue(note, note.contains("Recherche : 4 catégories, 10 titres, "))
        }

    @Test
    fun uneVideoLeSuspendEtIlReprendLaOuIlEtait() =
        runBlocking {
            compte()
            lancerJusquA(feuilletons)
            video.value = true
            assertEquals(1, jusquA { it.marche == Marche.EN_PAUSE }.faites)
            verifierSilence()
            // Entre deux essais, la vidéo ferme sa connexion un instant : ce n'est pas le moment de la prendre.
            video.value = false
            delay(REPOS_MS / 4)
            assertEquals(Marche.EN_PAUSE, indexeur.etat.value.marche)
            video.value = true
            verifierSilence()
            video.value = false
            jusquALaFin()
            assertEquals(catalogue + drames + feuilletons + feuilletons + comedies + nuit, vus.toList())
        }

    @Test
    fun unEnregistrementAussi() =
        runBlocking {
            val liste = compte()
            val gardien = Gardien(donnees::abonnement, journal::noter)
            indexeur = nouveau(gardien.occupe)
            lancerJusquA(feuilletons)
            val finDuFilm = CompletableDeferred<Unit>()
            val enregistre =
                launch(Dispatchers.Default) {
                    gardien.tenir(liste, Usage.ENREGISTREMENT, { }, { }) { finDuFilm.await() }
                }
            jusquA { it.marche == Marche.EN_PAUSE }
            verifierSilence()
            finDuFilm.complete(Unit)
            enregistre.join()
            jusquALaFin()
            assertEquals(catalogue + drames + feuilletons + feuilletons + comedies + nuit, vus.toList())
        }

    @Test
    fun ilSArreteDerriereUneAutreApplication() =
        runBlocking {
            compte()
            lancerJusquA(comedies)
            indexeur.devant(false)
            jusquA { it.marche == Marche.EN_PAUSE }
            verifierSilence()
            indexeur.devant(true)
            jusquALaFin()
            assertEquals(catalogue + drames + feuilletons + comedies + comedies + nuit, vus.toList())
        }

    @Test
    fun sansReseauIlAttend() =
        runBlocking {
            compte()
            lancerJusquA(comedies)
            reseau.value = false
            jusquA { it.marche == Marche.HORS_LIGNE }
            verifierSilence()
            reseau.value = true
            assertEquals(0, jusquALaFin().sautees)
        }

    @Test
    fun arreterGardeCeQuiEstFait() =
        runBlocking {
            compte()
            lancerJusquA(comedies)
            indexeur.arreter()
            val arret = jusquA { it.marche == Marche.ARRETEE }
            assertEquals(listOf(4, 2, null), arret.run { listOf(categories, connues, cause) })
            assertEquals(4, trouves("inv"))
            verifierSilence()
            // Même à l'ouverture suivante : la personne a dit non.
            indexeur = nouveau()
            indexeur.demarrer()
            indexeur.devant(true)
            verifierSilence()
            assertEquals(2, indexeur.etat.value.connues)
            vus.clear()
            indexeur.preparer()
            jusquALaFin()
            assertEquals(listOf(comedies, nuit), vus.toList())
        }

    @Test
    fun apresUneFermetureIlReprendSeul() =
        runBlocking {
            compte()
            lancerJusquA(comedies)
            // Comme un arrêt brutal : rien n'a le temps de se ranger.
            val travaux = portee.coroutineContext.job
            travaux.children.toList().forEach { it.cancelAndJoin() }
            rouvrir()
            vus.clear()
            indexeur = nouveau()
            indexeur.demarrer()
            jusquA { it.marche == Marche.EN_PAUSE }
            verifierSilence()
            assertTrue(vus.isEmpty())
            indexeur.devant(true)
            jusquALaFin()
            assertEquals(listOf(comedies, nuit), vus.toList())
        }

    @Test
    fun unRefusLArreteSansInsister() =
        runBlocking {
            compte()
            appels[feuilletons] = { ReponseEssai("403 Forbidden") }
            lancer()
            val arret = jusquA { it.cause != null && it.marche == Marche.ARRETEE }
            assertEquals(CauseEchec.REFUSE to 1, arret.cause to arret.connues)
            verifierSilence()
            assertEquals(catalogue + drames + feuilletons, vus.toList())
            indexeur = nouveau()
            indexeur.demarrer()
            indexeur.devant(true)
            verifierSilence()
        }

    @Test
    fun unCompteRefuseDesLaListeNeDemandeRienDAutre() =
        runBlocking {
            compte()
            appels["get_vod_categories"] = { ReponseEssai("403 Forbidden") }
            lancer()
            jusquA { it.cause == CauseEchec.REFUSE && it.marche == Marche.ARRETEE }
            assertEquals(catalogue, vus.toList())
            // Redemandée par la personne, la liste est relue sans attendre le lendemain.
            appels["get_vod_categories"] = { texte(categories("1" to "Drames")) }
            indexeur.preparer()
            assertEquals(2, jusquALaFin().categories)
        }

    @Test
    fun unEchecIsoleSauteLaCategorie() =
        runBlocking {
            compte()
            val normale = appels.getValue(feuilletons)
            appels[feuilletons] = { ReponseEssai("500 Panne") }
            lancer()
            val fin = jusquA { it.marche == Marche.ARRETEE && it.sautees == 1 }
            assertEquals(listOf(4, 3, null, false), fin.run { listOf(categories, connues, cause, complet) })
            assertEquals(catalogue + toutes, vus.toList())
            // « Réessayer » ne redemande qu'elle.
            appels[feuilletons] = normale
            vus.clear()
            indexeur.preparer()
            jusquALaFin()
            assertEquals(listOf(feuilletons), vus.toList())
        }

    @Test
    fun troisEchecsDeSuiteLArretent() =
        runBlocking {
            compte()
            val listees = Array(9) { "${it + 1}" to "Catégorie ${it + 1}" }
            appels["get_vod_categories"] = { texte(categories(*listees)) }
            listOf(feuilletons, comedies, nuit).forEach { appels[it] = { ReponseEssai("500 Panne") } }
            lancer()
            val arret = jusquA { it.cause != null && it.marche == Marche.ARRETEE }
            assertEquals(listOf(CauseEchec.SERVEUR, 1, 3), arret.run { listOf(cause, connues, sautees) })
            verifierSilence()
            assertEquals(catalogue + toutes, vus.toList())
        }

    /** Il enverrait tout son catalogue à chaque demande : des dizaines de mégaoctets, des centaines de fois. */
    @Test
    fun unFournisseurQuiIgnoreLeFiltreLArreteAussitot() =
        runBlocking {
            compte()
            val envoyes = AtomicInteger()
            val tout =
                sequence {
                    yield("[{\"stream_id\":1,\"name\":\"Film\",\"category_id\":\"1\"}")
                    repeat(500_000) {
                        envoyes.incrementAndGet()
                        yield(",{\"stream_id\":${it + 2},\"name\":\"Film inventé $it\",\"category_id\":\"77\"}")
                    }
                    yield("]")
                }
            appels[drames] = { ReponseEssai(corps = FluxFabrique(tout)) }
            lancer()
            val arret = jusquA { it.cause != null && it.marche == Marche.ARRETEE }
            assertEquals(CauseEchec.PAS_UNE_LISTE to 0, arret.cause to arret.connues)
            assertTrue("${envoyes.get()} titres envoyés", envoyes.get() < 250_000)
            verifierSilence()
            assertEquals(catalogue + drames, vus.toList())
        }

    @Test
    fun jamaisDeuxConnexions() =
        runBlocking {
            val liste = compte()
            val ouvertes = AtomicInteger()
            val plusHaut = AtomicInteger()
            appels.toMap().forEach { (action, normale) ->
                appels[action] = {
                    val nombre = ouvertes.incrementAndGet()
                    plusHaut.updateAndGet { maxOf(it, nombre) }
                    ReponseEssai(corps = Retarde(normale().corps) { ouvertes.decrementAndGet() })
                }
            }
            lancer()
            jusquALaFin()
            assertEquals(1, plusHaut.get())
            assertEquals(6, vus.size)
            assertEquals(3, donnees.films.categories(liste, Sorte.FILM).size)
        }

    /** Fait attendre sa réponse ; [avant] est appelé juste avant de la donner. */
    private class Retarde(
        corps: InputStream,
        private val avant: () -> Unit,
    ) : FilterInputStream(corps) {
        private var attendu = false

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (!attendu) {
                attendu = true
                Thread.sleep(300)
                avant()
            }
            return super.read(b, off, len)
        }
    }

    @Test
    fun sansPlaceIlNeCommencePas() =
        runBlocking {
            compte()
            place = 299_000_000
            lancer()
            val refus = jusquA { it.cause != null }
            assertEquals(CauseEchec.ENREGISTREMENT to Marche.ARRETEE, refus.cause to refus.marche)
            verifierSilence()
            assertTrue("$vus", vus.isEmpty())
            // La place manque en route : ce qui est fait reste.
            place = 1_000_000_000
            appels[feuilletons] = {
                place = 199_000_000
                texte("[]")
            }
            indexeur.preparer()
            val arret = jusquA { it.marche == Marche.ARRETEE && it.connues == 2 }
            assertEquals(CauseEchec.ENREGISTREMENT, arret.cause)
            assertEquals(catalogue + drames + feuilletons, vus.toList())
        }

    /** Une catégorie vide est lue ; une réponse abîmée ne retire rien de ce qui se cherchait. */
    @Test
    fun uneReponseVideOuAbimeeNEffaceRien() =
        runBlocking {
            compte()
            lancer()
            jusquALaFin()
            appels[drames] = { texte("[]") }
            appels[comedies] = { texte(films(11..13, "2").dropLast(9)) }
            appels[nuit] = { texte(films(21..21, "3")) }
            indexeur.preparer()
            jusquA { it.marche == Marche.EN_COURS }
            jusquA { it.marche == Marche.ARRETEE && it.sautees == 1 }
            // Trois drames, une série, trois comédies, et le seul film que la dernière donne encore.
            assertEquals(8, trouves("inv"))
        }

    @Test
    fun uneRestaurationArreteLaPreparation() =
        runBlocking {
            compte()
            lancerJusquA(feuilletons)
            // Ce que fait la bascule : les catégories qui suivent ne sont plus les bonnes.
            donnees.regler(INDEX_DEPUIS, null)
            jusquA { it.marche == Marche.ARRETEE }
            verifierSilence()
        }

    @Test
    fun leJournalNeDitNiNomNiAdresse() =
        runBlocking {
            compte()
            appels[feuilletons] = { ReponseEssai("500 Panne") }
            appels[nuit] = { ReponseEssai("403 Forbidden") }
            lancer()
            jusquA { it.cause == CauseEchec.REFUSE }
            donnees.repertoire.chercher(recherche("inventé")!!)
            val note = journal.lire()
            assertTrue(note, note.contains("Recherche : échec SERVEUR") && note.contains("Recherche : échec REFUSE"))
            val interdits = listOf("localhost", "${http.port}", UTILISATEUR, CODE, "category", "Drames", "nvent", "f:1")
            interdits.forEach { assertFalse("$it dans $note", note.contains(it)) }
        }
}
