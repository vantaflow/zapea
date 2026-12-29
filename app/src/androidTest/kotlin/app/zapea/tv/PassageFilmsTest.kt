package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.listes.NomEpisode
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Passage
import app.zapea.tv.donnees.Titre
import app.zapea.tv.donnees.Video
import app.zapea.tv.donnees.video
import app.zapea.tv.listes.BilanFiche
import app.zapea.tv.listes.Catalogues
import app.zapea.tv.listes.Delais
import app.zapea.tv.listes.Telechargement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections

private const val AFFICHE = "http://x.invalid/affiche.jpg"

/** Rien d'un film ou d'une série verrouillés ne sort sans le code : ni nom, ni affiche, ni fiche, ni adresse. */
@RunWith(AndroidJUnit4::class)
class PassageFilmsTest : EssaiListes() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val vus = Collections.synchronizedList(mutableListOf<String>())
    private lateinit var catalogues: Catalogues

    @Before
    fun fournisseur() {
        val telechargement = Telechargement(journal::noter, delais = Delais(5_000, 10_000))
        catalogues = Catalogues(donnees, telechargement, journal::noter, { enLigne }, portee)
        reponses["/player_api.php"] = { adresse ->
            vus += adresse.substringAfter("&action=")
            if ("get_vod_info" in adresse) {
                texte("{\"info\":{\"plot\":\"Histoire\"},\"movie_data\":{}}")
            } else {
                texte("{\"info\":[],\"episodes\":{\"1\":[{\"id\":71,\"episode_num\":1,\"title\":\"Un\"}]}}")
            }
        }
    }

    @After
    fun arreterLesDemandes() = finir(portee)

    private suspend fun compte(): Long {
        val liste = donnees.ajouterListe("Compte", Acces.Xtream("localhost:${http.port}", "moi", "code"))
        donnees.importer(liste, sequenceOf(ChaineImportee("Une", "Info", "x:1")))
        return liste
    }

    /** Une catégorie par nom, avec ses titres. */
    private suspend fun remplir(
        liste: Long,
        sorte: Sorte,
        vararg categories: List<TitreImporte>,
    ): List<Long> {
        donnees.films.ranger(liste, sorte, categories.indices.associate { "${it + 1}" to "Catégorie ${it + 1}" })
        val lignes = donnees.films.categories(liste, sorte)
        lignes.zip(categories.toList()).forEach { (ligne, titres) ->
            donnees.films.remplir(ligne.id, titres.asSequence())
        }
        return lignes.map { it.id }
    }

    private fun film(
        numero: Int,
        adulte: Boolean = false,
    ) = TitreImporte("f:$numero", "Film $numero", "mkv", adulte = adulte, affiche = AFFICHE)

    private suspend fun titres(categorie: Long): List<Titre> = donnees.films.page(categorie, 0, 99)

    private suspend fun code(): Accord = Parental(donnees).choisir("1234", null)!!

    private fun Titre.fabriquee(episode: String? = null) = Video(liste, trace, conteneur.ifEmpty { "mkv" }, episode)

    /** Ferme les quatre portes à la fois, puis les ouvre toutes avec le code. */
    private suspend fun verifierVerrouille(
        titre: Titre,
        accord: Accord,
        nom: String,
        episode: String? = null,
    ) {
        vus.clear()
        assertEquals("", donnees.films.actuel(titre)!!.nom)
        assertNull(donnees.films.affiche(titre))
        assertEquals(BilanFiche.Verrouillee, catalogues.fiche(titre))
        assertEquals(Passage.Verrouille, donnees.films.passage(titre.fabriquee(episode)))
        assertTrue("$vus", vus.isEmpty())

        assertEquals(nom, donnees.films.actuel(titre, accord)!!.nom)
        assertEquals(AFFICHE, donnees.films.affiche(titre, accord))
        assertFalse(catalogues.fiche(titre, accord) is BilanFiche.Verrouillee)
        assertTrue(donnees.films.passage(titre.fabriquee(episode), accord) is Passage.Libre)
    }

    @Test
    fun unFilmLibreDonneSaFicheEtSonAdresse() =
        runBlocking {
            val (drames) = remplir(compte(), Sorte.FILM, listOf(film(1)))
            val titre = titres(drames).single()
            assertEquals(AFFICHE, donnees.films.affiche(titre))
            assertEquals("Histoire", (catalogues.fiche(titre) as BilanFiche.Film).fiche.resume)
            assertEquals(listOf("get_vod_info&vod_id=1"), vus.toList())
            val passage = donnees.films.passage(titre.fabriquee()) as Passage.Libre
            assertEquals("http://localhost:${http.port}/movie/moi/code/1.mkv", passage.adresse)
        }

    /** Le titre vient de la page lue avant le verrou : ce qu'il croit savoir ne compte pas. */
    @Test
    fun leVerrouPoseApresLAffichageCompteAussitot() =
        runBlocking {
            val (drames, nuit) = remplir(compte(), Sorte.FILM, listOf(film(1), film(2)), listOf(film(2)))
            val (libre, partage) = titres(drames)
            assertFalse(partage.verrouille)
            val accord = code()
            donnees.verrouillerCategorie(nuit)
            verifierVerrouille(partage, accord, "Film 2")
            assertTrue(donnees.films.passage(libre.fabriquee()) is Passage.Libre)
        }

    @Test
    fun unFilmAdulteSeVerrouilleQuandLeCodeEstChoisi() =
        runBlocking {
            val liste = compte()
            val (drames) = remplir(liste, Sorte.FILM, listOf(film(1, adulte = true)))
            val titre = titres(drames).single()
            assertTrue(donnees.films.passage(titre.fabriquee()) is Passage.Libre)
            assertTrue(donnees.films.marqueDesAdultes(liste))
            verifierVerrouille(titre, code(), "Film 1")
        }

    /** Une série ouverte depuis une autre catégorie que celle du verrou, et ses épisodes, restent fermés. */
    @Test
    fun unEpisodeSuitLeVerrouDeSaSerie() =
        runBlocking {
            val serie = TitreImporte("s:7", "Série", affiche = AFFICHE, sorte = Sorte.SERIE)
            val (une, deux) = remplir(compte(), Sorte.SERIE, listOf(serie), listOf(serie))
            val titre = titres(une).single()
            val lue = catalogues.fiche(titre) as BilanFiche.Serie
            assertEquals(listOf("e:71"), lue.fiche.episodes.map { it.cle })
            val libre = donnees.films.passage(titre.fabriquee("e:71")) as Passage.Libre
            assertEquals("http://localhost:${http.port}/series/moi/code/71.mkv", libre.adresse)
            val accord = code()
            donnees.verrouillerCategorie(deux)
            verifierVerrouille(titre, accord, "Série", episode = "e:71")
        }

    @Test
    fun uneAdresseNeSeConstruitPasSurUneCleDouteuse() =
        runBlocking {
            val liste = compte()
            val (films) = remplir(liste, Sorte.FILM, listOf(film(1)))
            val titre = titres(films).single()
            // Un film libre ne sert pas de laissez-passer à un épisode, ni un numéro fabriqué.
            assertEquals(Passage.Illisible, donnees.films.passage(titre.fabriquee("e:71")))
            val inconnu = Video(liste, Trace("f:../autre", ""), "mkv")
            assertEquals(Passage.Illisible, donnees.films.passage(inconnu))
            donnees.activer(liste, false)
            assertEquals(Passage.Illisible, donnees.films.passage(titre.fabriquee()))
            assertNull(donnees.films.affiche(titre))
            assertEquals(BilanFiche.Echec(CauseEchec.INTROUVABLE), catalogues.fiche(titre))
        }

    @Test
    fun uneListeM3uSuitLaMemeRegle() =
        runBlocking {
            val liste = donnees.ajouterListe("Fichier", Acces.Fichier)
            donnees.importer(liste, chaines(1))

            fun episode(
                numero: Int,
                saison: Int,
                groupe: String,
            ) = TitreImporte(
                cle = "m:|Série ${saison}x$numero",
                nom = "Série ${saison}x$numero",
                conteneur = "avi",
                affiche = AFFICHE,
                groupe = groupe,
                sorte = Sorte.SERIE,
                repere = "x/$saison/$numero",
                adresse = "http://x.invalid/$saison-$numero.avi|User-Agent=essai",
                episode = NomEpisode("Série", saison, numero, ""),
            )
            val films = listOf(episode(2, 1, "Séries"), episode(1, 2, "Séries"), episode(1, 1, "Nuit"))
            donnees.films.remplacerM3u(liste, films, 0)
            val (series, nuit) = donnees.films.categories(liste, Sorte.SERIE).map { it.id }
            val titre = titres(series).single()
            val lue = (catalogues.fiche(titre) as BilanFiche.Serie).fiche.episodes
            assertEquals(listOf("1x1", "1x2", "2x1"), lue.map { "${it.saison}x${it.numero}" })
            val video = Video(liste, Trace(lue[1].cle, lue[1].empreinte), lue[1].conteneur)
            assertEquals("http://x.invalid/1-2.avi", (donnees.films.passage(video) as Passage.Libre).adresse)

            val accord = code()
            donnees.verrouillerCategorie(nuit)
            assertEquals(BilanFiche.Verrouillee, catalogues.fiche(titre))
            assertTrue(donnees.films.episodes(titre).isEmpty())
            assertEquals(Passage.Verrouille, donnees.films.passage(video))
            assertEquals(3, donnees.films.episodes(titre, accord).size)
            assertTrue(donnees.films.passage(video, accord) is Passage.Libre)
            assertEquals(0, http.demandes)
        }

    @Test
    fun uneFicheRefuseeDitSaCauseSansAdresseAuJournal() =
        runBlocking {
            val (drames) = remplir(compte(), Sorte.FILM, listOf(film(1)))
            val titre = titres(drames).single()
            reponses["/player_api.php"] = { texte("<html>") }
            assertEquals(BilanFiche.Echec(CauseEchec.PAS_UNE_LISTE), catalogues.fiche(titre))
            val port = "${http.port}"
            http.close()
            assertEquals(BilanFiche.Echec(CauseEchec.SANS_REPONSE), catalogues.fiche(titre))
            enLigne = false
            assertEquals(BilanFiche.Echec(CauseEchec.HORS_LIGNE), catalogues.fiche(titre))
            val note = journal.lire()
            assertTrue(note, note.contains("Fiche : échec PAS_UNE_LISTE"))
            listOf(port, "Film 1", "f:1", "vod_id").forEach { assertFalse("$it dans $note", note.contains(it)) }
        }

    /** D-29 : la liste dit d'où vient le film. Donnée en fichier, elle ne dit rien : la maison reste permise. */
    @Test
    fun chaqueFilmDitDOuVientSaListe() =
        runBlocking {
            val film = TitreImporte("m:|Un", "Un", "mkv", groupe = "G", adresse = "http://192.168.1.9/un.mkv")

            suspend fun origine(acces: Acces): String? {
                val liste = donnees.ajouterListe("Liste", acces)
                donnees.importer(liste, chaines(1))
                donnees.films.remplacerM3u(liste, listOf(film), 0)
                val groupe = donnees.films.categories(liste, Sorte.FILM).single()
                return (donnees.films.passage(titres(groupe.id).single().video()) as Passage.Libre).origine
            }
            assertEquals("http://203.0.113.5/liste", origine(Acces.M3u("http://203.0.113.5/liste")))
            assertNull(origine(Acces.Fichier))
            val (drames) = remplir(compte(), Sorte.FILM, listOf(film(1)))
            val passage = donnees.films.passage(titres(drames).single().video()) as Passage.Libre
            assertTrue(passage.origine!!.startsWith("http://localhost:${http.port}/"))
        }

    /** Le propriétaire d'un nom peut, après l'import, lui faire désigner un appareil de la maison. */
    @Test
    fun uneListeVenueDInternetLeResteJusquAuProchainImport() =
        runBlocking {
            val adresse = "http://192.168.1.2/liste"
            val liste = donnees.ajouterListe("Liste", Acces.M3u(adresse))
            assertEquals(adresse, donnees.origine(liste))
            donnees.importer(liste, chaines(1), { InfosListe(maison = false) })
            assertFalse(donnees.origine(liste).contains("192.168"))
            donnees.importer(liste, chaines(1), { InfosListe(maison = true) })
            assertEquals(adresse, donnees.origine(liste))
            // Une nouvelle adresse n'hérite de rien.
            donnees.importer(liste, chaines(1), { InfosListe(maison = false) })
            donnees.remplacerAcces(liste, Acces.M3u("$adresse/2"))
            assertEquals("$adresse/2", donnees.origine(liste))
        }

    /** Vu dans une catégorie verrouillée, disparue depuis ; le fournisseur range maintenant le film dans une autre. */
    @Test
    fun unFilmCommenceSousVerrouResteFermeAilleurs() =
        runBlocking {
            val liste = compte()
            val (nuit) = remplir(liste, Sorte.FILM, listOf(film(1), film(2)))
            val accord = code()
            donnees.verrouillerCategorie(nuit)
            donnees.positions.garder(titres(nuit).first().video(), 60_000, 3_600_000, finie = false)
            donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Libre"))
            val libre = donnees.films.categories(liste, Sorte.FILM).single()
            donnees.films.remplir(libre.id, sequenceOf(film(1), film(2)))
            val (commence, autre) = titres(libre.id)
            assertEquals(Passage.Verrouille, donnees.films.passage(commence.video()))
            assertNull(donnees.films.affiche(commence))
            assertTrue(donnees.films.passage(commence.video(), accord) is Passage.Libre)
            assertTrue(donnees.films.passage(autre.video()) is Passage.Libre)
        }

    /** La catégorie verrouillée a cédé sa place : seul le répertoire de la recherche sait que le film en vient. */
    @Test
    fun leRepertoireProtegeUnFilmDontLaCategorieEstPartie() =
        runBlocking {
            val liste = compte()
            val (nuit, drames) = remplir(liste, Sorte.FILM, listOf(film(1), film(3)), listOf(film(1), film(2)))
            val accord = code()
            donnees.verrouillerCategorie(nuit)
            // Comme au-delà de 50 000 titres : elle reste dans la liste des catégories, mais vide.
            executer("DELETE FROM titre WHERE categorie = $nuit")
            val (partage, libre) = titres(drames)
            assertEquals(listOf("" to true, "Film 2" to false), listOf(partage, libre).map { it.nom to it.verrouille })
            verifierVerrouille(partage, accord, "Film 1")
            // Absent du catalogue, il demande déjà le code : rien n'est à demander au fournisseur pour le savoir.
            assertTrue(donnees.films.ferme(liste, Trace("f:3", "")))
            assertFalse(donnees.films.ferme(liste, libre.trace))
            assertNull(donnees.films.titre(liste, Trace("f:3", "")))
            donnees.deverrouillerCategorie(nuit, accord)
            assertEquals(listOf("Film 1", "Film 2"), titres(drames).map { it.nom })
            assertFalse(donnees.films.ferme(liste, Trace("f:3", "")))
        }

    /** Choisi dans une catégorie verrouillée, disparue depuis ; le fournisseur range maintenant le film ailleurs. */
    @Test
    fun unFavoriSousVerrouResteFermeAilleurs() =
        runBlocking {
            val liste = compte()
            val (nuit) = remplir(liste, Sorte.FILM, listOf(film(1), film(2)))
            val accord = code()
            donnees.verrouillerCategorie(nuit)
            assertTrue(donnees.favoris.poser(titres(nuit).first()))
            donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Libre"))
            val libre = donnees.films.categories(liste, Sorte.FILM).single()
            donnees.films.remplir(libre.id, sequenceOf(film(1), film(2)))
            val (favori, autre) = titres(libre.id)
            assertEquals(Passage.Verrouille, donnees.films.passage(favori.video()))
            assertNull(donnees.films.affiche(favori))
            assertTrue(donnees.films.ferme(liste, favori.trace))
            assertTrue(donnees.films.passage(favori.video(), accord) is Passage.Libre)
            assertTrue(donnees.films.passage(autre.video()) is Passage.Libre)
        }

    /** Un épisode se lit avec sa série, un film avec lui-même : personne d'autre ne construit une vidéo. */
    @Test
    fun uneVideoSeConstruitDepuisUneSeuleFiche() =
        runBlocking {
            val serie = TitreImporte("s:7", "Série", sorte = Sorte.SERIE)
            val (series) = remplir(compte(), Sorte.SERIE, listOf(serie))
            val titre = titres(series).single()
            val lue = (catalogues.fiche(titre) as BilanFiche.Serie).fiche
            val video = titre.video(lue.episodes.single())
            assertEquals(titre.trace to "e:71", video.titre to video.episode)
            assertEquals(1 to 1, video.saison to video.numero)
            // Sans épisode, une série n'est pas une vidéo.
            assertEquals(Passage.Illisible, donnees.films.passage(titre.video()))
        }
}
