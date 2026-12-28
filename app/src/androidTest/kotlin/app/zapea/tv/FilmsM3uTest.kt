package app.zapea.tv

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.NomEpisode
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.LigneCategorie
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Passage
import app.zapea.tv.donnees.Video
import app.zapea.tv.donnees.ouvrirBase
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val S = "http://exemple.invalid"

/** Films et épisodes d'une liste M3U, gardés à part de ses chaînes. */
@RunWith(AndroidJUnit4::class)
class FilmsM3uTest : EssaiListes() {
    private val chaine = "#EXTM3U\n#EXTINF:-1 group-title=\"Info\",Une\n$S/1.ts\n"

    private fun entree(
        groupe: String,
        nom: String,
        chemin: String,
    ) = "#EXTINF:-1 group-title=\"$groupe\",$nom\n$S/$chemin\n"

    private val films =
        entree("Drames", "Film A", "movie/moi/code/1.mkv") +
            entree("Séries", "Ma Série S01E02 Suite", "series/moi/code/12.avi") +
            entree("Séries", "MA SERIE 1x01", "series/moi/code/11.avi") +
            entree("Séries", "Sans numéro", "series/moi/code/13.avi") +
            entree("Drames", "Film B", "movie/moi/code/2.mp4")

    private suspend fun liste(contenu: String): Long {
        reponses["/liste"] = { texte(contenu) }
        return donnees.ajouterListe("Liste", Acces.M3u("http://localhost:${http.port}/liste"))
    }

    private suspend fun categories(
        liste: Long,
        sorte: Sorte,
    ) = donnees.films.categories(liste, sorte)

    private suspend fun noms(categorie: LigneCategorie) = donnees.films.page(categorie.id, 0, 99).map { it.nom }

    /** Épisodes d'une série, tels qu'ils sont en base : clé de série, saison, numéro et nom. */
    private fun episodes(): List<String> {
        val base = ouvrirBase(contexte, "essai.db")
        val lignes = mutableListOf<String>()
        val demande = "SELECT serie, saison, episode, nom FROM titre WHERE serie != '' ORDER BY saison, episode"
        val lecture = base.openHelper.readableDatabase
        lecture.query(demande).use { while (it.moveToNext()) lignes += List(4) { n -> it.getString(n) }.joinToString() }
        base.close()
        return lignes
    }

    @Test
    fun lesFilmsSontRangesParGroupeEtLesEpisodesParSerie() =
        runBlocking {
            val liste = liste(chaine + films)
            verifierReussi(1, importateur.importer(liste), films = 5)
            assertEquals(listOf("Une"), donnees.chaines(liste, 0, 9).map { it.nom })
            val drames = categories(liste, Sorte.FILM).single()
            assertEquals("Drames" to true, drames.nom to drames.complete)
            assertEquals(listOf("Film A", "Film B"), noms(drames))
            val series = categories(liste, Sorte.SERIE).single()
            assertEquals(listOf("Ma Série", "Sans numéro"), noms(series))
            assertEquals(2 to 2, series.titres to donnees.films.nombre(series.id))
            assertEquals(listOf("sm:ma serie, 1, 1, MA SERIE 1x01", "sm:ma serie, 1, 2, Suite"), episodes())
            assertEquals(0, donnees.films.surplus(liste))

            // Une mise à jour remplace tout ; un groupe disparu s'en va.
            reponses["/liste"] = { texte(chaine + entree("Drames", "Film C", "movie/moi/code/3.mkv")) }
            verifierReussi(1, importateur.importer(liste), films = 1)
            assertEquals(listOf("Film C"), noms(categories(liste, Sorte.FILM).single()))
            assertTrue(categories(liste, Sorte.SERIE).isEmpty() && episodes().isEmpty())
        }

    @Test
    fun leSurplusEstCompteEtRienDAutreNEstPerdu() =
        runBlocking {
            val tous = (1..50_010).asSequence().map { entree("Films", "Film $it", "movie/moi/code/$it.mkv") }
            val liste = liste("")
            reponses["/liste"] = { ReponseEssai(corps = FluxFabrique(sequenceOf(chaine) + tous)) }
            verifierReussi(1, importateur.importer(liste), films = 50_010)
            assertEquals(10, donnees.films.surplus(liste))
            val films = categories(liste, Sorte.FILM).single()
            assertEquals(50_000, donnees.films.nombre(films.id))
            val dernier = donnees.films.page(films.id, 49_999, 5).single()
            assertEquals("Film 50000", dernier.nom)
        }

    @Test
    fun lesChainesMarchentMemeSiLesFilmsNeSEcriventPas() =
        runBlocking {
            val liste = liste(chaine + films)
            verifierReussi(1, importateur.importer(liste), films = 5)
            refuserLesEcritures("titre")
            reponses["/liste"] = { texte(chaine + "#EXTINF:-1,Deux\n$S/2.ts\n" + films.replace("Film A", "Film Z")) }
            verifierReussi(2, importateur.importer(liste), films = 5)
            assertEquals(listOf("Une", "Deux"), donnees.chaines(liste, 0, 9).map { it.nom })
            val apres = donnees.listes().single()
            assertNull(apres.historique.echec)
            assertEquals(CauseEchec.ENREGISTREMENT, donnees.films.catalogue(liste, Sorte.FILM)!!.echec)
            assertEquals(listOf("Film A", "Film B"), noms(categories(liste, Sorte.FILM).single()))
            assertTrue(journal.lire().contains("Films : échec ENREGISTREMENT"))
        }

    @Test
    fun testerNeGardeAucunFilm() =
        runBlocking {
            liste(chaine + films)
            val acces = Acces.M3u("http://localhost:${http.port}/liste")
            verifierReussi(1, importateur.tester(acces), films = 5)
            verifierReussi(1, importateur.ajouter("Autre", acces), films = 5)
            val (vide, pleine) = donnees.listes().map { it.id }
            assertTrue(categories(vide, Sorte.FILM).isEmpty())
            assertEquals(1, categories(pleine, Sorte.FILM).size)
        }

    @Test
    fun leVerrouDUnGroupeVautPourSesChainesEtSesFilms() =
        runBlocking {
            val liste = liste(chaine + entree("Info", "Film A", "movie/moi/code/1.mkv") + films)
            importateur.importer(liste)
            val (info, drames) = categories(liste, Sorte.FILM)
            val accord = Parental(donnees).choisir("1234", null)!!
            assertTrue(donnees.verrouillerCategorie(info.id))
            assertEquals(listOf(""), noms(info))
            // Le même film, rangé aussi dans un groupe libre, reste verrouillé.
            assertEquals(listOf("", "Film B"), noms(drames))
            assertEquals(listOf(""), donnees.chaines(liste, 0, 9).map { it.nom })
            donnees.deverrouillerCategorie(info.id, accord)
            assertEquals(listOf("Film A"), noms(info))
            assertEquals(listOf("Film A", "Film B"), noms(drames))
            assertEquals(listOf("Une"), donnees.chaines(liste, 0, 9).map { it.nom })

            // Un groupe qui n'a que des films garde un verrou utile.
            donnees.marquerGroupe(liste, "Drames", Genre.VERROU, true)
            assertEquals(listOf("", ""), noms(drames))
            assertEquals(0, donnees.nombreVerrousSansChaine())
            importateur.importer(liste)
            assertEquals(listOf("", ""), noms(categories(liste, Sorte.FILM)[1]))
        }

    @Test
    fun unFilmVerrouilleLEstDansTousSesGroupes() =
        runBlocking {
            val doubles =
                entree("Nuit", "Film A", "movie/moi/code/1.mkv") + entree("Drames", "Film A", "movie/moi/code/9.mkv") +
                    entree("Drames", "Film B", "movie/moi/code/2.mkv") +
                    entree("Nuit", "Ma Série S01E01", "series/moi/code/3.mkv") +
                    entree("Séries", "Ma Série S01E02", "series/moi/code/4.mkv")
            val liste = liste(chaine + doubles)
            importateur.importer(liste)
            val (nuit, drames) = categories(liste, Sorte.FILM)
            donnees.verrouillerCategorie(nuit.id)
            assertEquals(listOf("", "Film B"), noms(drames))
            assertEquals(listOf(listOf(""), listOf("")), categories(liste, Sorte.SERIE).map { noms(it) })
        }

    @Test
    fun unGroupeRenommeGardeSesFilmsVerrouilles() =
        runBlocking {
            val nuit =
                entree("Nuit", "Film A", "movie/moi/code/1.mkv") + entree("Nuit", "Film B", "movie/moi/code/2.mkv")
            val liste = liste(chaine + nuit + entree("Drames", "Film C", "movie/moi/code/3.mkv"))
            importateur.importer(liste)
            val accord = Parental(donnees).choisir("1234", null)!!
            donnees.verrouillerCategorie(categories(liste, Sorte.FILM).first().id)

            // Autre groupe, autre mot de passe, et un film renommé que seule son adresse reconnaît encore.
            val soir =
                entree("Soir", "Film A", "movie/moi/neuf/1.mkv") + entree("Soir", "Film B VF", "movie/moi/neuf/2.mkv") +
                    entree("Soir", "Film D", "movie/moi/neuf/4.mkv") +
                    entree("Drames", "Film C", "movie/moi/neuf/3.mkv")
            reponses["/liste"] = { texte(chaine + soir) }
            // La seconde fois, il n'y a plus que le report de la première pour s'en souvenir.
            repeat(2) {
                importateur.importer(liste)
                val (apres, drames) = categories(liste, Sorte.FILM)
                assertEquals(listOf("Soir", "Drames"), listOf(apres.nom, drames.nom))
                assertEquals(listOf("", "", "Film D"), noms(apres))
                assertEquals(listOf("Film C"), noms(drames))
            }

            // L'ancien verrou sert toujours ; le retirer libère tout.
            assertEquals(0, donnees.nombreVerrousSansChaine())
            donnees.retirerVerrou(donnees.verrous(accord).single(), accord)
            assertEquals(listOf("Film A", "Film B VF", "Film D"), noms(categories(liste, Sorte.FILM).first()))
        }

    @Test
    fun unNomDeGroupeAvecUneBarreNeSeConfondPas() =
        runBlocking {
            val groupes = listOf("FR", "FR| Action", "|FR| Drames", "").withIndex()
            val films = groupes.joinToString("") { (n, nom) -> entree(nom, "Film $n", "movie/moi/code/$n.mkv") }
            val liste = liste(chaine + films)
            importateur.importer(liste)
            val categories = categories(liste, Sorte.FILM)
            val accord = Parental(donnees).choisir("1234", null)!!
            for ((rang, categorie) in categories.withIndex()) {
                donnees.verrouillerCategorie(categorie.id)
                val vus = categories.flatMap { noms(it) }
                assertEquals(List(4) { if (it == rang) "" else "Film $it" }, vus)
                donnees.deverrouillerCategorie(categorie.id, accord)
            }
        }

    /** Garde-fou large : chaque groupe relisait autrefois tous les autres. */
    @Test
    fun desMilliersDeGroupesNeBloquentPasLesImports() =
        runBlocking {
            val liste = liste(chaine)
            importateur.importer(liste)
            val films = List(10_050) { TitreImporte("m:|Film $it", "Film $it", groupe = "Groupe $it") }
            val debut = SystemClock.elapsedRealtime()
            repeat(2) { assertEquals(57, donnees.films.remplacerM3u(liste, films, 7)) }
            val duree = SystemClock.elapsedRealtime() - debut
            println("ZAPEA deux fois 10 000 groupes de films : $duree ms")
            assertEquals(57, donnees.films.surplus(liste))
            assertEquals(10_000, categories(liste, Sorte.FILM).size)
            assertTrue("$duree ms", duree < 120_000)
        }

    /** Même fichier sous deux noms : verrouiller l'un sans l'autre ne protégerait rien. */
    @Test
    fun laMemeAdresseSousUnAutreNomSuitLeVerrou() =
        runBlocking {
            val memes =
                entree("Nuit", "Film A", "movie/moi/code/1.mkv") +
                    entree("Drames", "Autre nom", "movie/moi/code/1.mkv") +
                    entree("Drames", "Film C", "movie/moi/code/3.mkv")
            val liste = liste(chaine + memes)
            importateur.importer(liste)
            val (nuit, drames) = categories(liste, Sorte.FILM)
            donnees.verrouillerCategorie(nuit.id)
            assertEquals(listOf("", "Film C"), noms(drames))
            val cache = donnees.films.page(drames.id, 0, 1).single()
            assertEquals("", donnees.films.actuel(cache)!!.nom)
            val passage = donnees.films.passage(Video(liste, cache.trace, cache.conteneur))
            assertEquals(Passage.Verrouille, passage)
        }

    /** Garde-fou large : le verrou de chaque titre relit ses semblables. */
    @Test
    fun cinquanteMilleEntreesSemblablesNeFigentRien() =
        runBlocking {
            val liste = liste(chaine)
            importateur.importer(liste)

            fun entrees(faire: (Int) -> TitreImporte) = List(50_000, faire)
            val image = "$S/1.jpg"
            val memeNom = entrees { TitreImporte("m:|Un", "Un", affiche = image, groupe = "A", repere = "r$it") }
            val memeAdresse = entrees { TitreImporte("m:|N$it", "N$it", affiche = image, groupe = "A", repere = "r") }
            val memeSerie =
                entrees {
                    TitreImporte(
                        cle = "m:|E$it",
                        nom = "E$it",
                        groupe = "G$it",
                        sorte = Sorte.SERIE,
                        repere = "e$it",
                        episode = NomEpisode("Série", 1, it, ""),
                    )
                }
            for (films in listOf(memeNom, memeAdresse, memeSerie)) {
                assertEquals(49_900, donnees.films.remplacerM3u(liste, films, 0))
                val sorte = films.first().sorte
                val categorie = categories(liste, sorte).first()
                val debut = SystemClock.elapsedRealtime()
                val page = donnees.films.page(categorie.id, 0, 100)
                page.take(32).forEach { donnees.films.affiche(it) }
                if (sorte == Sorte.SERIE) assertEquals(100, donnees.films.episodes(page.first()).size)
                val duree = SystemClock.elapsedRealtime() - debut
                println("ZAPEA entrées semblables, une page et 32 affiches : $duree ms")
                assertTrue("$duree ms", duree < 5_000)
            }
        }
}
