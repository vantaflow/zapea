package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.LigneCategorie
import app.zapea.tv.donnees.Parental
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
            assertEquals(listOf("Film A", "Film B"), noms(drames))
            assertEquals(listOf(""), donnees.chaines(liste, 0, 9).map { it.nom })
            donnees.deverrouillerCategorie(info.id, accord)
            assertEquals(listOf("Film A"), noms(info))
            assertEquals(listOf("Une"), donnees.chaines(liste, 0, 9).map { it.nom })

            // Un groupe qui n'a que des films garde un verrou utile.
            donnees.marquerGroupe(liste, "Drames", Genre.VERROU, true)
            assertEquals(listOf("", ""), noms(drames))
            assertEquals(0, donnees.nombreVerrousSansChaine())
            importateur.importer(liste)
            assertEquals(listOf("", ""), noms(categories(liste, Sorte.FILM)[1]))
        }
}
