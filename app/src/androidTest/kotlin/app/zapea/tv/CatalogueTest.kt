package app.zapea.tv

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.titresFabriques
import app.zapea.coeur.guide.recherche
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.HEURE_MS
import app.zapea.coeur.listes.LecteurTitres
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.LigneCategorie
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.ouvrirBase
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.essai.ServeurEssai
import app.zapea.tv.listes.BilanFiche
import app.zapea.tv.listes.BilanIndex
import app.zapea.tv.listes.Catalogues
import app.zapea.tv.listes.Delais
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.listes.Telechargement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val UTILISATEUR = "quelquun-invente"
private const val CODE = "code-invente"
private const val MEMOIRE_MAX = 64L * 1024 * 1024

/** Films et séries d'un compte, une catégorie à la fois. */
@RunWith(AndroidJUnit4::class)
class CatalogueTest : EssaiListes() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val vus = Collections.synchronizedList(mutableListOf<String>())
    private val appels = mutableMapOf<String, () -> ReponseEssai>()

    /** Un peu en avance sur l'horloge de la base : une date dans le futur ferait tout relire. */
    private var maintenant = System.currentTimeMillis() + 600_000
    private lateinit var catalogues: Catalogues

    @Before
    fun fournisseur() {
        // Le journal d'un essai précédent ferait croire à une fuite.
        File(contexte.cacheDir, "essai-journal.txt").delete()
        catalogues = nouveaux()
        appels["get_vod_categories"] = { texte(categories("5" to "Drames", "6" to "Comédies")) }
        appels["get_series_categories"] = { texte(categories("5" to "Feuilletons")) }
        appels["get_vod_streams&category_id=5"] = { texte(films(1..3, "5")) }
        appels["get_vod_streams&category_id=6"] = { texte(films(11..12, "6")) }
        appels["get_series&category_id=5"] = { texte("[{\"series_id\":7,\"name\":\"Une série\"}]") }
        reponses["/player_api.php"] = { adresse ->
            val action = adresse.substringAfter("&action=")
            vus += action
            appels[action]?.invoke() ?: ReponseEssai("404 Absent")
        }
    }

    @After
    fun arreterLesChargements() = finir(portee)

    private fun nouveaux(): Catalogues {
        val telechargement = Telechargement(journal::noter, delais = Delais(5_000, 10_000))
        return Catalogues(donnees, telechargement, journal::noter, { enLigne }, portee) { maintenant }
    }

    private fun categories(vararg toutes: Pair<String, String>) =
        toutes.joinToString(",", "[", "]") { (id, nom) -> "{\"category_id\":\"$id\",\"category_name\":\"$nom\"}" }

    private fun films(
        numeros: IntRange,
        categorie: String,
    ) = numeros.joinToString(",", "[", "]") {
        "{\"stream_id\":$it,\"name\":\"Film $it\",\"category_id\":\"$categorie\",\"container_extension\":\"mkv\"}"
    }

    private fun titres(numeros: IntRange) = numeros.asSequence().map { TitreImporte("f:$it", "Film $it") }

    /** Un compte déjà importé, avec une seule chaîne. */
    private suspend fun compte(): Long {
        val liste = donnees.ajouterListe("Compte", Acces.Xtream("localhost:${http.port}", UTILISATEUR, CODE))
        donnees.importer(liste, sequenceOf(ChaineImportee("Une", "Info", "x:1")))
        return liste
    }

    /** Catégories du compte, sans passer par le réseau. */
    private suspend fun rangees(
        liste: Long,
        vararg noms: String,
    ): List<LigneCategorie> {
        donnees.films.ranger(liste, Sorte.FILM, noms.withIndex().associate { "${it.index + 1}" to it.value })
        return donnees.films.categories(liste, Sorte.FILM)
    }

    private suspend fun noms(categorie: LigneCategorie) = donnees.films.page(categorie.id, 0, 99).map { it.nom }

    private suspend fun etat(categorie: LigneCategorie) = donnees.films.categorie(categorie.id)!!

    private suspend fun ouvrir(
        categorie: LigneCategorie,
        forcer: Boolean = false,
    ) = withTimeout(60_000) { catalogues.ouvrir(categorie.id, forcer).join() }

    /** Lignes réellement présentes : rien ne doit rester des anciens chargements. */
    private suspend fun gardes(): Int {
        val base = ouvrirBase(contexte, "essai.db")
        return base.requetesCatalogue().compter().also { base.close() }
    }

    @Test
    fun seuleLaCategorieOuverteEstDemandee() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            assertEquals(listOf("get_vod_categories", "get_series_categories"), vus.toList())
            val (drames, comedies) = donnees.films.categories(liste, Sorte.FILM)
            assertEquals(listOf("Drames", "Comédies"), listOf(drames.nom, comedies.nom))
            vus.clear()

            ouvrir(drames)
            assertEquals(listOf("get_vod_streams&category_id=5"), vus.toList())
            assertEquals(listOf("Film 1", "Film 2", "Film 3"), noms(drames))
            assertEquals(listOf(3, true, null), etat(drames).run { listOf(titres, complete, echec) })
            assertEquals(0, donnees.films.nombre(comedies.id))
            val premier = donnees.films.page(drames.id, 0, 1).single()
            assertEquals(listOf("f:1", "mkv", false), listOf(premier.cle, premier.conteneur, premier.verrouille))

            // Gardée 24 heures, puis à rafraîchir ; pareil pour la liste des catégories.
            ouvrir(drames)
            catalogues.rafraichir()
            assertEquals(1, vus.size)
            maintenant += 24 * HEURE_MS + 60_000
            ouvrir(drames)
            assertEquals(2, vus.size)

            val feuilletons = donnees.films.categories(liste, Sorte.SERIE).single()
            ouvrir(feuilletons)
            assertEquals("get_series&category_id=5", vus.last())
            assertEquals(listOf("Une série"), noms(feuilletons))
            assertTrue(catalogues.enCours.value.isEmpty())
        }

    @Test
    fun lesPremiersTitresSeLisentAvantLaFin() =
        runBlocking {
            val drames = rangees(compte(), "Drames").single()
            val enCours = CountDownLatch(1)
            val reprendre = CountDownLatch(1)
            val source =
                titres(1..1_000).onEachIndexed { i, _ ->
                    if (i == 450) {
                        enCours.countDown()
                        reprendre.await(60, TimeUnit.SECONDS)
                    }
                }
            val chargement = async(Dispatchers.IO) { donnees.films.remplir(drames.id, source) }
            assertTrue(enCours.await(60, TimeUnit.SECONDS))
            withTimeout(5_000) {
                assertEquals(400, donnees.films.nombre(drames.id))
                assertEquals("Film 1", noms(drames).first())
                // Comptés tout de suite : un arrêt brutal ne les ferait pas sortir du plafond.
                assertEquals(400, etat(drames).titres)
                assertFalse(etat(drames).complete)
            }
            reprendre.countDown()
            assertEquals(1_000, chargement.await())
            assertEquals(1_000 to true, etat(drames).run { titres to complete })

            // Déjà remplie, elle ne change qu'à la fin.
            val vues = mutableListOf<Int>()
            donnees.films.remplir(drames.id, titres(1..300)) {
                vues += runBlocking { donnees.films.nombre(drames.id) }
            }
            assertEquals(listOf(1_000, 1_000, 1_000), vues)
            assertEquals(300, donnees.films.nombre(drames.id))
            assertEquals(300, gardes())
        }

    @Test
    fun uneCoupureMarqueLaCategorieIncomplete() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            val drames = donnees.films.categories(liste, Sorte.FILM).first()
            appels["get_vod_streams&category_id=5"] = { texte(films(1..250, "5").dropLast(20)) }
            ouvrir(drames)
            val coupee = etat(drames)
            assertEquals(listOf(200, false, CauseEchec.COUPEE), coupee.run { listOf(titres, complete, echec) })
            assertNull(coupee.importee)
            assertEquals(200, donnees.films.nombre(drames.id))

            // Une coupure plus tôt ne fait rien perdre ; une plus tardive remplace.
            appels["get_vod_streams&category_id=5"] = { texte(films(1..150, "5").dropLast(20)) }
            ouvrir(drames, forcer = true)
            assertEquals(200, donnees.films.nombre(drames.id))
            appels["get_vod_streams&category_id=5"] = { texte(films(1..350, "5").dropLast(20)) }
            ouvrir(drames, forcer = true)
            assertEquals(300 to false, etat(drames).run { titres to complete })

            appels["get_vod_streams&category_id=5"] = { texte(films(1..250, "5")) }
            maintenant += HEURE_MS + 60_000
            ouvrir(drames)
            assertEquals(listOf(250, true, null), etat(drames).run { listOf(titres, complete, echec) })
            assertEquals(250, gardes())
        }

    /** Sans serveur : lui aussi garderait sa part de la mémoire. */
    @Test
    fun vingtMilleTitresPrennentMoinsDe64Mo() =
        runBlocking {
            val grande = rangees(compte(), "Grande").single()

            fun occupee(): Long {
                System.gc()
                return Runtime.getRuntime().run { totalMemory() - freeMemory() }
            }
            val depart = occupee()
            var hausse = 0L
            val lecteur = LecteurTitres(titresFabriques(20_000), Sorte.FILM, "1")
            val nombre =
                donnees.films.remplir(grande.id, lecteur.titres()) { n ->
                    if (n % 2_000 == 0) hausse = maxOf(hausse, occupee() - depart)
                }
            assertEquals(20_000, nombre)
            assertEquals(20_000, donnees.films.nombre(grande.id))
            println("ZAPEA catalogue de 20 000 titres : +${hausse / 1_048_576} Mo")
            assertTrue("+${hausse / 1_048_576} Mo", hausse < MEMOIRE_MAX)
        }

    /** Le même chemin que sur la box, du serveur à la base, au poids mesuré d'une série. */
    @Test
    fun vingtMilleTitresArriventParLeReseauLesPremiersDAbord() =
        runBlocking {
            val dynamique: (String) -> ReponseEssai? = { ReponseEssai(corps = titresFabriques(20_000, resume = 1_100)) }
            ServeurEssai({ null }, dureeMaxMs = 300_000, dynamique = dynamique).use { serveur ->
                val acces = Acces.Xtream("localhost:${serveur.port}", UTILISATEUR, CODE)
                val liste = donnees.ajouterListe("Grand compte", acces)
                donnees.importer(liste, sequenceOf(ChaineImportee("Une", "Info", "x:1")))
                val grande = rangees(liste, "Grande").single()
                val chargement = catalogues.ouvrir(grande.id)
                withTimeout(60_000) { catalogues.enCours.first { (it[grande.id] ?: 0) >= 100 } }
                assertEquals(99, noms(grande).size)
                assertTrue(chargement.isActive)
                assertFalse(etat(grande).complete)
                withTimeout(280_000) { chargement.join() }
                assertEquals(listOf(20_000, true, null), etat(grande).run { listOf(titres, complete, echec) })
            }
        }

    @Test
    fun uneMauvaiseReponseGardeLAncienne() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            val drames = donnees.films.categories(liste, Sorte.FILM).first()
            ouvrir(drames)
            val importee = etat(drames).importee
            val port = "${http.port}"
            val mauvaises =
                listOf<Pair<CauseEchec, () -> ReponseEssai>>(
                    CauseEchec.VIDE to { texte("") },
                    CauseEchec.VIDE to { texte("[]") },
                    CauseEchec.PAS_UNE_LISTE to { texte("<html>") },
                    CauseEchec.PAS_UNE_LISTE to { texte("[{abime},{abime}]") },
                    CauseEchec.COUPEE to { texte(films(1..900, "5").dropLast(9)) },
                    CauseEchec.REFUSE to { ReponseEssai("403 Forbidden") },
                    CauseEchec.REFUSE to { texte("{\"user_info\":{\"auth\":0}}") },
                    CauseEchec.EXPIRE to { texte("{\"user_info\":{\"auth\":0,\"status\":\"Expired\"}}") },
                    CauseEchec.SERVEUR to { ReponseEssai("500 Panne") },
                    CauseEchec.PAS_UNE_LISTE to { texte(films(20..40, "6")) },
                )
            mauvaises.forEachIndexed { i, (cause, reponse) ->
                appels["get_vod_streams&category_id=5"] = reponse
                ouvrir(drames, forcer = true)
                assertEquals("essai $i", listOf("Film 1", "Film 2", "Film 3"), noms(drames))
                val apres = etat(drames)
                assertEquals("essai $i", listOf(cause, true, importee), apres.run { listOf(echec, complete, importee) })
            }
            http.close()
            ouvrir(drames, forcer = true)
            assertEquals(CauseEchec.SANS_REPONSE, etat(drames).echec)
            enLigne = false
            ouvrir(drames, forcer = true)
            assertEquals(CauseEchec.HORS_LIGNE, etat(drames).echec)
            assertEquals(3, donnees.films.nombre(drames.id))
            assertEquals(3, gardes())

            val note = journal.lire()
            assertTrue(note, note.contains("échec COUPEE"))
            listOf("localhost", port, UTILISATEUR, CODE, "Drames", "category").forEach {
                assertFalse("$it dans $note", note.contains(it))
            }
        }

    @Test
    fun desCategoriesVidesOuAbimeesNEffacentRien() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            val drames = donnees.films.categories(liste, Sorte.FILM).first()
            ouvrir(drames)
            listOf("[]" to CauseEchec.VIDE, "<html>" to CauseEchec.PAS_UNE_LISTE).forEach { (corps, cause) ->
                appels["get_vod_categories"] = { texte(corps) }
                catalogues.rafraichir(forcer = true)
                assertEquals(2, donnees.films.categories(liste, Sorte.FILM).size)
                assertEquals(cause, donnees.films.catalogue(liste, Sorte.FILM)!!.echec)
            }
            // Renommée et déplacée, une catégorie garde ses titres ; disparue, elle part avec eux.
            appels["get_vod_categories"] = { texte(categories("9" to "Neuve", "5" to "Drame")) }
            catalogues.rafraichir(forcer = true)
            val apres = donnees.films.categories(liste, Sorte.FILM)
            assertEquals(listOf("Neuve", "Drame"), apres.map { it.nom })
            assertEquals(drames.id, apres[1].id)
            assertEquals(3, donnees.films.nombre(drames.id))
            appels["get_vod_categories"] = { texte(categories("9" to "Neuve")) }
            catalogues.rafraichir(forcer = true)
            assertEquals(0, gardes())

            // Un compte sans série n'est pas en panne.
            appels["get_series_categories"] = { texte("[]") }
            val autre = compte()
            catalogues.rafraichir()
            assertTrue(donnees.films.categories(autre, Sorte.SERIE).isEmpty())
            assertNull(donnees.films.catalogue(autre, Sorte.SERIE)!!.echec)
        }

    @Test
    fun ouvrirUneAutreCategorieArreteLaPremiereSansLaPunir() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            val (drames, comedies) = donnees.films.categories(liste, Sorte.FILM)
            appels["get_vod_streams&category_id=5"] = { ReponseEssai(corps = Lent()) }
            val premiere = catalogues.ouvrir(drames.id)
            withTimeout(10_000) { catalogues.enCours.first { drames.id in it } }
            delay(500)
            ouvrir(comedies)
            assertTrue(premiere.isCancelled)
            assertEquals(2, donnees.films.nombre(comedies.id))
            assertEquals(null to null, etat(drames).run { tentative to echec })
            appels["get_vod_streams&category_id=5"] = { texte(films(1..3, "5")) }
            ouvrir(drames)
            assertEquals(3, donnees.films.nombre(drames.id))

            appels["get_vod_streams&category_id=5"] = { ReponseEssai(corps = Lent()) }
            val derniere = catalogues.ouvrir(drames.id, forcer = true)
            withTimeout(10_000) { catalogues.enCours.first { drames.id in it } }
            catalogues.arreter()
            withTimeout(5_000) { derniere.join() }
            assertEquals(3, donnees.films.nombre(drames.id))
            assertTrue(catalogues.enCours.value.isEmpty())
        }

    @Test
    fun lesPlusAnciennesCategoriesPartentDAbord() =
        runBlocking {
            val m3u = donnees.ajouterListe("Fichier", Acces.Fichier)
            donnees.importer(m3u, chaines(1))
            donnees.films.remplacerM3u(m3u, titres(1..200).toList(), 0)
            val (une, deux, trois) = rangees(compte(), "Une", "Deux", "Trois")
            listOf(une, deux).forEach {
                donnees.films.toucher(it.id)
                donnees.films.remplir(it.id, titres(1..20_000))
                delay(5)
            }
            // La première est revue : c'est la deuxième qui part.
            donnees.films.toucher(une.id)
            delay(5)
            donnees.films.toucher(trois.id)
            donnees.films.remplir(trois.id, titres(1..15_000))
            assertEquals(listOf(20_000, 0, 15_000), listOf(une, deux, trois).map { donnees.films.nombre(it.id) })
            assertEquals(listOf(0, false, null), etat(deux).run { listOf(titres, complete, importee) })
            val films = donnees.films.categories(m3u, Sorte.FILM).single()
            assertEquals(200, donnees.films.nombre(films.id))
            assertEquals(35_200, gardes())
        }

    @Test
    fun uneCategorieDemesureeSArreteAuPlafond() =
        runBlocking {
            val grande = rangees(compte(), "Grande").single()
            val erreur =
                assertThrows(EchecLecture::class.java) {
                    runBlocking { donnees.films.remplir(grande.id, titres(1..50_001)) }
                }
            assertEquals(CauseEchec.TROP_GROS, erreur.raison)
            assertEquals(50_000 to false, etat(grande).run { titres to complete })
        }

    @Test
    fun uneMemoirePleineGardeLAncienne() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            val drames = donnees.films.categories(liste, Sorte.FILM).first()
            ouvrir(drames)
            refuserLesEcritures("titre")
            ouvrir(drames, forcer = true)
            assertEquals(CauseEchec.ENREGISTREMENT, etat(drames).echec)
            assertEquals(3, donnees.films.nombre(drames.id))
        }

    @Test
    fun leVerrouDUneCategorieSuitSesTitresPartout() =
        runBlocking {
            val liste = compte()
            val (drames, nuit) = rangees(liste, "Drames", "Nuit")
            val partage = TitreImporte("f:1", "Partagé", categories = listOf("1", "2"), annee = "2020", note = "7")
            val adulte = TitreImporte("f:2", "Adulte", adulte = true, categories = listOf("1"))
            val libre = TitreImporte("f:3", "Libre", categories = listOf("1"))
            donnees.films.remplir(drames.id, sequenceOf(partage, adulte, libre))
            assertEquals(listOf("Partagé", "Adulte", "Libre"), noms(drames))

            // La marque adulte ne joue qu'une fois le code choisi.
            val accord = Parental(donnees).choisir("1234", null)!!
            assertEquals(listOf("Partagé", "", "Libre"), noms(drames))
            assertTrue(donnees.verrouillerCategorie(nuit.id))
            assertEquals(listOf("", "", "Libre"), noms(drames))
            val cache = donnees.films.page(drames.id, 0, 1).single()
            assertEquals(listOf(true, null, null), listOf(cache.verrouille, cache.annee, cache.note))

            val verrou = donnees.verrous(accord).single()
            assertEquals(listOf("Nuit", false, false), verrou.run { listOf(nom, sansChaine, groupe) })
            assertEquals(0, donnees.nombreVerrousSansChaine())
            // Une mise à jour des chaînes ne libère rien.
            donnees.importer(liste, sequenceOf(ChaineImportee("Deux", "Info", "x:2")))
            assertEquals(listOf("", "", "Libre"), noms(drames))
            donnees.deverrouillerCategorie(nuit.id, accord)
            assertEquals(listOf("Partagé", "", "Libre"), noms(drames))

            donnees.verrouillerCategorie(nuit.id)
            donnees.retirerVerrou(donnees.verrous(accord).single(), accord)
            assertEquals(0, donnees.nombreVerrous())
            // Catégorie disparue : son verrou est signalé, comme pour un groupe.
            donnees.verrouillerCategorie(nuit.id)
            rangees(liste, "Drames")
            assertEquals(1, donnees.nombreVerrousSansChaine())
        }

    @Test
    fun supprimerLaListeEffaceSesTitres() =
        runBlocking {
            val liste = compte()
            val drames = rangees(liste, "Drames").single()
            donnees.films.remplir(drames.id, titres(1..1_200))
            donnees.marquer(donnees.chaines(liste, 0, 1).single().id, Genre.FAVORI, true)
            donnees.activer(liste, false)
            assertEquals(0, donnees.films.nombre(drames.id))
            donnees.supprimer(liste)
            assertEquals(0, gardes())
            assertNull(donnees.films.categorie(drames.id))
        }

    /** Beaucoup de fournisseurs ne donnent qu'une catégorie par réponse. */
    @Test
    fun unFilmVerrouilleDansUneCategorieLEstDansLesAutres() =
        runBlocking {
            val liste = compte()
            val (drames, nuit) = rangees(liste, "Drames", "Nuit")
            donnees.films.remplir(drames.id, titres(1..3))
            donnees.films.remplir(nuit.id, titres(3..4))
            donnees.verrouillerCategorie(nuit.id)
            assertEquals(listOf("Film 1", "Film 2", ""), noms(drames))
            val cache = donnees.films.page(drames.id, 2, 1).single()
            assertEquals("Titre(${cache.id})", cache.toString())
        }

    /** Garde-fou large : un émulateur ne prouve pas les 0,2 s, réservées à la box. */
    @Test
    fun unePageParmiVingtMilleTitresVerrouillesSeLitVite() =
        runBlocking {
            val (grande, doubles) = rangees(compte(), "Grande", "Doubles")
            donnees.films.remplir(grande.id, titres(1..20_000))
            donnees.films.remplir(doubles.id, titres(1..20_000))
            donnees.verrouillerCategorie(doubles.id)
            val autres = (1..300).joinToString { "(${grande.liste}, 'VERROU', 'cf:9$it', '')" }
            executer("INSERT INTO marque (liste, genre, cle, empreinte) VALUES $autres")
            donnees.films.page(grande.id, 0, 100)
            val debut = SystemClock.elapsedRealtime()
            val page = donnees.films.page(grande.id, 19_900, 100)
            val duree = SystemClock.elapsedRealtime() - debut
            println("ZAPEA page de 100 titres au rang 19 900, 301 verrous : $duree ms")
            assertEquals(100, page.count { it.verrouille && it.nom.isEmpty() })
            assertTrue("$duree ms", duree < 1_000)
        }

    @Test
    fun lesRestesDUnArretBrutalPartentAuChargementSuivant() =
        runBlocking {
            val (une, deux) = rangees(compte(), "Une", "Deux")
            donnees.films.remplir(une.id, titres(1..300))
            // Comme si l'application s'était arrêtée pendant un rafraîchissement.
            executer("UPDATE categorie SET generation = generation + 1 WHERE id = ${une.id}")
            assertEquals(300, gardes())
            donnees.films.remplir(deux.id, titres(1..2))
            assertEquals(2, gardes())
        }

    @Test
    fun changerDeCompteOublieLeCatalogueMaisPasLesVerrous() =
        runBlocking {
            val liste = compte()
            val serveur = "localhost:${http.port}"
            val misesAJour = MisesAJour(donnees, importateur, portee, catalogues = catalogues)
            catalogues.rafraichir()
            val drames = donnees.films.categories(liste, Sorte.FILM).first()
            ouvrir(drames)
            val accord = Parental(donnees).choisir("1234", null)!!
            donnees.verrouillerCategorie(drames.id)

            // Le mot de passe seul : les mêmes numéros désignent les mêmes films.
            assertTrue(misesAJour.ressaisir(liste, Acces.Xtream(serveur, UTILISATEUR, "neuf"), accord = accord))
            assertEquals(3, donnees.films.nombre(drames.id))
            assertEquals(null, donnees.films.catalogue(liste, Sorte.FILM)!!.echec)
            assertFalse(donnees.verrousARevoir())

            // Un chargement est en route avec l'ancien compte : il s'arrête avant le changement.
            appels["get_vod_streams&category_id=5"] = { ReponseEssai(corps = Lent()) }
            val chargement = catalogues.ouvrir(drames.id, forcer = true)
            withTimeout(10_000) { catalogues.enCours.first { drames.id in it } }
            withTimeout(10_000) {
                assertTrue(misesAJour.ressaisir(liste, Acces.Xtream(serveur, "autre", "neuf"), accord = accord))
                chargement.join()
            }
            assertTrue(donnees.films.categories(liste, Sorte.FILM).isEmpty())
            assertNull(donnees.films.catalogue(liste, Sorte.FILM))
            assertEquals(0, gardes())
            assertEquals(1, donnees.nombreVerrous())
            // Ce verrou vise maintenant une autre catégorie : l'avis reste jusqu'à ce que le code soit donné.
            assertTrue(donnees.verrousARevoir())

            // Rien n'attend : le nouveau compte est lu aussitôt, et le verrou y vaut encore.
            appels["get_vod_streams&category_id=5"] = { texte(films(1..3, "5")) }
            catalogues.rafraichir()
            val neuve = donnees.films.categories(liste, Sorte.FILM).first()
            ouvrir(neuve)
            assertEquals(listOf("", "", ""), noms(neuve))
            donnees.verrousRevus(accord)
            assertFalse(donnees.verrousARevoir())
        }

    @Test
    fun annulerNEffacePasLAttenteApresUnRefus() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            val drames = donnees.films.categories(liste, Sorte.FILM).first()
            appels["get_vod_streams&category_id=5"] = { ReponseEssai("403 Forbidden") }
            ouvrir(drames)
            val refus = etat(drames)
            assertEquals(CauseEchec.REFUSE, refus.echec)

            appels["get_vod_streams&category_id=5"] = { ReponseEssai(corps = Lent()) }
            val force = catalogues.ouvrir(drames.id, forcer = true)
            withTimeout(10_000) { catalogues.enCours.first { drames.id in it } }
            delay(500)
            catalogues.arreter()
            withTimeout(5_000) { force.join() }
            val apres = etat(drames)
            assertEquals(refus.tentative to refus.echec, apres.tentative to apres.echec)
            vus.clear()
            ouvrir(drames)
            assertTrue("$vus", vus.isEmpty())
        }

    @Test
    fun uneSeuleConnexionALaFois() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            val drames = donnees.films.categories(liste, Sorte.FILM).first()
            val ouvertes = AtomicInteger()
            val plusHaut = AtomicInteger()
            appels.toMap().forEach { (action, normale) ->
                appels[action] = {
                    val nombre = ouvertes.incrementAndGet()
                    plusHaut.updateAndGet { maxOf(it, nombre) }
                    ReponseEssai(corps = Retarde(normale().corps) { ouvertes.decrementAndGet() })
                }
            }
            vus.clear()
            val listes = async { catalogues.rafraichir(forcer = true) }
            delay(100)
            ouvrir(drames, forcer = true)
            withTimeout(20_000) { listes.await() }
            assertEquals(3, vus.size)
            assertEquals(1, plusHaut.get())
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
                Thread.sleep(400)
                avant()
            }
            return super.read(b, off, len)
        }
    }

    /** L'action arrête la connexion, attend, et rien ne revient ensuite. */
    private suspend fun pendantUnChargement(action: suspend (MisesAJour, Long) -> Unit): LigneCategorie {
        val liste = compte()
        catalogues.rafraichir()
        val drames = donnees.films.categories(liste, Sorte.FILM).first()
        val debut = films(1..250, "5").dropLast(1).toByteArray()
        appels["get_vod_streams&category_id=5"] = {
            ReponseEssai(corps = SequenceInputStream(debut.inputStream(), Lent()))
        }
        val chargement = catalogues.ouvrir(drames.id)
        withTimeout(20_000) { catalogues.enCours.first { (it[drames.id] ?: 0) >= 200 } }
        withTimeout(10_000) {
            action(MisesAJour(donnees, importateur, portee, catalogues = catalogues), liste)
            chargement.join()
        }
        assertTrue(catalogues.enCours.value.isEmpty())
        return drames
    }

    @Test
    fun supprimerUneListeArreteSonChargement() =
        runBlocking {
            val drames = pendantUnChargement { misesAJour, liste -> assertTrue(misesAJour.supprimer(liste)) }
            assertTrue(donnees.listes().isEmpty())
            assertNull(donnees.films.categorie(drames.id))
            assertEquals(0, gardes())
        }

    @Test
    fun desactiverUneListeArreteSonChargement() =
        runBlocking {
            val drames = pendantUnChargement { misesAJour, liste -> misesAJour.activer(liste, false) }
            // Ce qui était déjà lu attend le retour de la liste, sans se montrer.
            assertEquals(200 to false, etat(drames).run { titres to complete })
            assertEquals(0, donnees.films.nombre(drames.id))
            vus.clear()
            ouvrir(drames, forcer = true)
            assertTrue("$vus", vus.isEmpty())
        }

    /** Le fournisseur a marqué le film entre deux chargements : l'exemplaire d'hier ne le livre pas. */
    @Test
    fun laMarqueAdulteDUnExemplaireVautPourTous() =
        runBlocking {
            val (hier, recente) = rangees(compte(), "Hier", "Récente")
            donnees.films.remplir(hier.id, titres(1..2))
            donnees.films.remplir(recente.id, sequenceOf(TitreImporte("f:1", "Film 1", adulte = true)))
            assertEquals(listOf("Film 1", "Film 2"), noms(hier))
            Parental(donnees).choisir("1234", null)
            assertEquals(listOf("", "Film 2"), noms(hier))
            val cache = donnees.films.page(hier.id, 0, 1).single()
            assertEquals("", donnees.films.actuel(cache)!!.nom)
        }

    @Test
    fun uneFichePasseAvantLaCategorieQuiReprendEnsuite() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            val (drames, comedies) = donnees.films.categories(liste, Sorte.FILM)
            ouvrir(comedies)
            val titre = donnees.films.page(comedies.id, 0, 1).single()
            val ouvertes = AtomicInteger()
            var fiche = -1
            appels["get_vod_streams&category_id=5"] = {
                ouvertes.incrementAndGet()
                ReponseEssai(corps = Lent())
            }
            appels["get_vod_info&vod_id=11"] = {
                fiche = ouvertes.get()
                // La catégorie reprise, elle, ira au bout.
                appels["get_vod_streams&category_id=5"] = { texte(films(1..3, "5")) }
                texte("{\"info\":{\"plot\":\"Histoire\"}}")
            }
            catalogues.ouvrir(drames.id)
            withTimeout(10_000) { catalogues.enCours.first { drames.id in it } }
            withTimeout(10_000) { while (ouvertes.get() == 0) delay(20) }
            val lue = withTimeout(10_000) { catalogues.fiche(titre) }
            assertEquals("Histoire", (lue as BilanFiche.Film).fiche.resume)
            assertEquals(1, fiche)
            withTimeout(20_000) { while (!etat(drames).complete) delay(50) }
            assertEquals(3, donnees.films.nombre(drames.id))

            // Écran fermé entre-temps : rien ne repart derrière lui.
            appels["get_vod_streams&category_id=5"] = { ReponseEssai(corps = Lent()) }
            appels["get_vod_info&vod_id=11"] = {
                catalogues.arreter()
                texte("{\"info\":{}}")
            }
            catalogues.ouvrir(drames.id, forcer = true)
            withTimeout(10_000) { catalogues.enCours.first { drames.id in it } }
            catalogues.fiche(titre)
            delay(500)
            assertTrue(catalogues.enCours.value.isEmpty())
        }

    /** La lecture pour la recherche rend la connexion à ce que la personne attend : catégorie, fiche ou listes. */
    @Test
    fun uneDemandeDeLaPersonnePasseAvantLaPreparation() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            val (drames, comedies) = donnees.films.categories(liste, Sorte.FILM)
            ouvrir(comedies)
            val titre = donnees.films.page(comedies.id, 0, 1).single()
            val demandes: List<suspend () -> Unit> =
                listOf(
                    { ouvrir(comedies, forcer = true) },
                    { catalogues.fiche(titre) },
                    { catalogues.rafraichir(forcer = true) },
                )
            appels["get_vod_info&vod_id=11"] = { texte("{\"info\":{}}") }
            for (demande in demandes) {
                appels["get_vod_streams&category_id=5"] = { ReponseEssai(corps = Lent()) }
                vus.clear()
                val fond = async { catalogues.repertorier(drames) }
                withTimeout(10_000) { while (vus.isEmpty()) delay(20) }
                delay(200)
                withTimeout(8_000) { demande() }
                assertEquals(BilanIndex.Cedee, withTimeout(2_000) { fond.await() })
                assertEquals("get_vod_streams&category_id=5", vus.first())
                assertTrue("$vus", vus.size > 1)
                // Seule celle que la personne a ouverte est lue.
                assertEquals(1, donnees.repertoire.avancement(0).connues)
            }

            // Reprise ensuite, elle va au bout sans entrer au catalogue ni compter comme un essai de la catégorie.
            appels["get_vod_streams&category_id=5"] = { texte(films(1..3, "5")) }
            assertTrue(catalogues.repertorier(drames) is BilanIndex.Faite)
            assertEquals(0, donnees.films.nombre(drames.id))
            assertEquals(null to null, etat(drames).run { tentative to importee })
            val trouves = donnees.repertoire.chercher(recherche("film 2")!!)
            assertEquals(listOf("Film 2"), trouves.films.map { it.nom })
        }

    /** Avant un film : la connexion du catalogue est rendue, et rien ne la reprend derrière lui. */
    @Test
    fun cederFermeToutAvantDeRendreLaMain() =
        runBlocking {
            val liste = compte()
            catalogues.rafraichir()
            val drames = donnees.films.categories(liste, Sorte.FILM).first()
            appels["get_vod_streams&category_id=5"] = { ReponseEssai(corps = Lent()) }
            val chargement = catalogues.ouvrir(drames.id)
            withTimeout(10_000) { catalogues.enCours.first { drames.id in it } }
            delay(300)
            withTimeout(5_000) { catalogues.ceder() }
            assertTrue(chargement.isCancelled)
            assertTrue(catalogues.enCours.value.isEmpty())
            val avant = vus.size
            delay(500)
            assertEquals(avant, vus.size)

            // La lecture pour la recherche aussi.
            val fond = async { catalogues.repertorier(drames) }
            withTimeout(10_000) { while (vus.size == avant) delay(20) }
            withTimeout(5_000) { catalogues.ceder() }
            assertEquals(BilanIndex.Cedee, withTimeout(1_000) { fond.await() })
        }
}
