package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Episode
import app.zapea.coeur.listes.NomEpisode
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Avancement
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Titre
import app.zapea.tv.donnees.Video
import app.zapea.tv.donnees.video
import app.zapea.tv.listes.Catalogues
import app.zapea.tv.listes.Telechargement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections

private const val MINUTE = 60_000L
private const val HEURE = 60 * MINUTE
private const val AFFICHE = "http://serveur-invente.invalid/affiche.jpg"

/** Où en est un film : gardé sur la télé, suivi d'une mise à jour à l'autre, et protégé comme le film lui-même. */
@RunWith(AndroidJUnit4::class)
class PositionTest : EssaiBase() {
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun arreterLesEcritures() = finir(portee)

    private suspend fun compte(serveur: String = "http://x.invalid"): Long {
        val liste = donnees.ajouterListe("Compte", Acces.Xtream(serveur, "moi", "code"))
        donnees.importer(liste, sequenceOf(ChaineImportee("Une", "Info", "x:1")))
        return liste
    }

    private suspend fun fichier(vararg films: TitreImporte): Long {
        val liste = donnees.ajouterListe("Fichier", Acces.Fichier)
        donnees.importer(liste, chaines(1))
        donnees.films.remplacerM3u(liste, films.toList(), 0)
        return liste
    }

    /** Une catégorie par nom, avec ses titres ; rend les titres de la première. */
    private suspend fun remplir(
        liste: Long,
        sorte: Sorte,
        vararg categories: List<TitreImporte>,
    ): List<Titre> {
        donnees.films.ranger(liste, sorte, categories.indices.associate { "${it + 1}" to "Catégorie ${it + 1}" })
        val lignes = donnees.films.categories(liste, sorte)
        lignes.zip(categories.toList()).forEach { (ligne, titres) ->
            donnees.films.remplir(ligne.id, titres.asSequence())
        }
        return titres(lignes.first().id)
    }

    private suspend fun titres(categorie: Long): List<Titre> = donnees.films.page(categorie, 0, 99)

    private suspend fun titresM3u(
        liste: Long,
        sorte: Sorte = Sorte.FILM,
    ): List<Titre> = donnees.films.categories(liste, sorte).flatMap { titres(it.id) }

    private fun film(
        numero: Int,
        adulte: Boolean = false,
    ) = TitreImporte("f:$numero", "Film $numero", "mkv", adulte = adulte, affiche = AFFICHE)

    private fun filmM3u(
        nom: String,
        repere: String,
        groupe: String = "G",
    ) = TitreImporte("m:|$nom", nom, "mkv", groupe = groupe, repere = repere, adresse = "http://x.invalid/$repere.mkv")

    private suspend fun garder(
        video: Video,
        minutes: Long,
        finie: Boolean = false,
    ) = donnees.positions.garder(video, minutes * MINUTE, HEURE, finie)

    private suspend fun minutes(video: Video): Long? {
        val lu = donnees.positions.avancement(video)
        return lu?.let { it.positionMs / MINUTE }
    }

    private suspend fun noms() = donnees.positions.commences(9).map { it.nom }

    private suspend fun code(): Accord = Parental(donnees).choisir("1234", null)!!

    private suspend fun categorie(
        liste: Long,
        rang: Int,
    ) = donnees.films.categories(liste, Sorte.FILM)[rang].id

    @Test
    fun laPositionSurvitAUneNouvelleOuvertureEtALaPurgeDeSaCategorie() =
        runBlocking {
            val liste = compte()
            val film = remplir(liste, Sorte.FILM, listOf(film(1))).single()
            assertNull(donnees.positions.avancement(film.video()))
            garder(film.video(), 42)
            rouvrir()
            val lu = donnees.positions.avancement(film.video())!!
            assertEquals(Avancement(42 * MINUTE, HEURE, vu = false), lu)
            assertTrue(lu.aReprendre)

            // Les numéros de ligne changent à chaque chargement ; la clé, jamais.
            remplir(liste, Sorte.FILM, listOf(film(2), film(1)))
            assertEquals(42L, minutes(film.video()))
            // Catégorie partie avec ses titres : nom et affiche restent.
            donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Neuve"))
            val garde = donnees.positions.commences(9).single()
            assertEquals("Film 1" to film.video(), garde.nom to garde.video)
            assertEquals(AFFICHE, donnees.positions.affiche(garde))
            garder(garde.video, 43)
            assertEquals(listOf("Film 1"), noms())
            assertEquals(43L, minutes(film.video()))
        }

    @Test
    fun unFilmVuLeResteMemeRegardeDeNouveau() =
        runBlocking {
            val film = remplir(compte(), Sorte.FILM, listOf(film(1))).single()
            garder(film.video(), 58)
            assertEquals(Avancement(58 * MINUTE, HEURE, vu = true), donnees.positions.avancement(film.video()))
            assertTrue(donnees.positions.commences(9).isEmpty())
            // Revu depuis le début : il se reprend, et garde sa mention.
            garder(film.video(), 10)
            val revu = donnees.positions.avancement(film.video())!!
            assertEquals(true to true, revu.vu to revu.aReprendre)
            assertEquals(listOf("Film 1"), noms())
        }

    /** Un fichier piégé annonce une seconde, l'éternité, ou une fin immédiate. */
    @Test
    fun uneDureeFausseNeMarquePasVu() =
        runBlocking {
            val film = remplir(compte(), Sorte.FILM, listOf(film(1))).single()
            val positions = donnees.positions
            val essais = listOf(1_000L to 1_000L, 900L to 1_000L, 5_000L to Long.MAX_VALUE, 5_000L to -1L)
            essais.forEach { (position, duree) ->
                positions.garder(film.video(), position, duree, finie = true)
                assertFalse("$position sur $duree", positions.avancement(film.video())!!.vu)
            }
            // Reprise à une heure dans un message de dix secondes : sa fin n'est pas celle du film.
            positions.garder(film.video(), HEURE, 10_000, finie = true)
            assertEquals(Avancement(HEURE, 0, vu = false), positions.avancement(film.video()))
            positions.garder(film.video(), Long.MAX_VALUE, 0, finie = false)
            assertEquals(24 * HEURE, positions.avancement(film.video())!!.positionMs)
        }

    /** Compte : l'épisode a sa clé, sa série porte le verrou et le nom. */
    @Test
    fun chaqueEpisodeASaPositionSousLeNomDeSaSerie() =
        runBlocking {
            val serie = TitreImporte("s:7", "Une série", affiche = AFFICHE, sorte = Sorte.SERIE)
            val titre = remplir(compte(), Sorte.SERIE, listOf(serie)).single()
            val episodes = listOf(71, 72, 73).mapIndexed { i, id -> Episode("e:$id", 2, i + 1, "E$id", "avi", 0) }
            garder(titre.video(episodes[1]), 20)
            garder(titre.video(episodes[2]), 59)
            val lus = donnees.positions.avancements(titre, episodes)
            assertEquals(listOf(null, 20 * MINUTE, 59 * MINUTE), lus.map { it?.positionMs })
            assertEquals(listOf(null, false, true), lus.map { it?.vu })
            val commence = donnees.positions.commences(9).single()
            assertEquals(listOf("Une série", 2, 2), listOf(commence.nom, commence.saison, commence.episode))
            assertEquals(titre.video(episodes[1]), commence.video)
        }

    @Test
    fun unFilmM3uRenommeOuDeplaceGardeSaPosition() =
        runBlocking {
            val liste = fichier(filmM3u("Film A", "a"), filmM3u("Film B", "b"))
            val (a, b) = titresM3u(liste)
            garder(a.video(), 10)
            garder(b.video(), 20)
            // A change de nom, B d'adresse, et un autre film arrive.
            val neufs = arrayOf(filmM3u("Film A VF", "a"), filmM3u("Film B", "z"), filmM3u("Film C", "c"))
            donnees.films.remplacerM3u(liste, neufs.toList(), 0)
            val apres = titresM3u(liste).map { it.video() }
            assertEquals(listOf(10L, 20L, null), apres.map { minutes(it) })
            // Une seule position par film, même après une nouvelle écriture sous sa nouvelle identité.
            garder(apres[0], 11)
            garder(apres[1], 21)
            assertEquals(listOf("Film B", "Film A VF"), noms())
        }

    /** VF et VO portent souvent le même nom : la reprise de l'une ne doit pas s'afficher sur l'autre. */
    @Test
    fun deuxVersionsDuMemeNomNeSeMelangentPas() =
        runBlocking {
            val liste = fichier(filmM3u("Film", "vf"), filmM3u("Film", "vo"))
            val (vf, vo) = titresM3u(liste).map { it.video() }
            garder(vf, 42)
            assertEquals(42L to null, minutes(vf) to minutes(vo))
            garder(vo, 5)
            assertEquals(42L to 5L, minutes(vf) to minutes(vo))
        }

    @Test
    fun unEpisodeM3uSuitSaSerie() =
        runBlocking {
            fun episode(
                numero: Int,
                repere: String,
            ) = TitreImporte(
                cle = "m:|Série S01E0$numero",
                nom = "Série S01E0$numero",
                conteneur = "mkv",
                affiche = AFFICHE,
                groupe = "Séries",
                sorte = Sorte.SERIE,
                repere = repere,
                adresse = "http://x.invalid/$repere",
                episode = NomEpisode("Série", 1, numero, ""),
            )
            val liste = fichier(episode(1, "un"), episode(2, "deux"))
            val titre = titresM3u(liste, Sorte.SERIE).single()
            val episodes = donnees.films.episodes(titre)
            garder(titre.video(episodes[1]), 15)
            val commence = donnees.positions.commences(9).single()
            assertEquals(listOf("Série", 1, 2), listOf(commence.nom, commence.saison, commence.episode))
            assertEquals(titre.video(episodes[1]), commence.video)
            assertEquals(AFFICHE, donnees.positions.affiche(commence))
            // L'adresse change à la mise à jour : l'avancement suit le nom.
            donnees.films.remplacerM3u(liste, listOf(episode(1, "un"), episode(2, "ailleurs")), 0)
            val neufs = donnees.films.episodes(titre)
            assertEquals(listOf(null, 15 * MINUTE), donnees.positions.avancements(titre, neufs).map { it?.positionMs })
        }

    /** Le film n'est plus au catalogue, mais on sait encore où le redemander, sans rien dire de son nom. */
    @Test
    fun laCategorieDUnFilmCommenceSeRetrouve() =
        runBlocking {
            val liste = compte()
            val film = remplir(liste, Sorte.FILM, listOf(film(1)), listOf(film(1), film(2))).single()
            garder(film.video(), 42)
            val deux = listOf(0, 1).map { categorie(liste, it) }
            val commence = donnees.positions.commences(9).single()
            assertEquals(deux, donnees.positions.categories(commence))
            donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Neuve"))
            assertEquals(emptyList<Long>(), donnees.positions.categories(commence))
            // Revenue vide, elle est de nouveau connue : c'est elle qu'il faut recharger.
            donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Neuve", "2" to "Catégorie 2"))
            val revenue = donnees.films.categories(liste, Sorte.FILM).last()
            assertEquals(0, revenue.titres)
            assertEquals(listOf(revenue.id), donnees.positions.categories(commence))
        }

    /** La catégorie verrouillée est purgée ensuite : le verrou ne tient plus qu'à ce que la position a retenu. */
    @Test
    fun leVerrouResteCalculableApresLaPurgeDeLaCategorie() =
        runBlocking {
            val liste = compte()
            val film = remplir(liste, Sorte.FILM, listOf(film(1)), listOf(film(1), film(2))).single()
            garder(film.video(), 42)
            val accord = code()
            assertEquals(listOf("Film 1"), noms())
            donnees.verrouillerCategorie(categorie(liste, 1))
            // Seule la seconde catégorie est verrouillée ; elle disparaît, et la première reste sans verrou.
            donnees.films.ranger(liste, Sorte.FILM, mapOf("1" to "Catégorie 1"))
            val cache = donnees.positions.commences(9).single()
            assertEquals("" to true, cache.nom to cache.verrouille)
            assertNull(donnees.positions.affiche(cache))
            assertEquals(AFFICHE, donnees.positions.affiche(cache, accord))
            assertFalse(cache.toString().contains("f:1"))
            // Une nouvelle écriture ne l'oublie pas.
            garder(film.video(), 43)
            assertEquals(listOf(""), noms())
            // Retirer le verrou libère aussi la position.
            donnees.retirerVerrou(donnees.verrous(accord).single(), accord)
            assertEquals(listOf("Film 1"), noms())
        }

    @Test
    fun unFilmAdulteOuDontOnNeSaitRienSeFermeAvecLeCode() =
        runBlocking {
            val liste = compte()
            val (adulte, autre) = remplir(liste, Sorte.FILM, listOf(film(1, adulte = true), film(2)))
            garder(adulte.video(), 10)
            garder(autre.video(), 20)
            donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Neuve"))
            assertEquals(listOf("Film 2", "Film 1"), noms())
            executer("UPDATE position SET verrous = '' WHERE cle = 'f:2'")
            assertEquals(listOf("Film 2", "Film 1"), noms())
            code()
            assertEquals(listOf("", ""), noms())
        }

    /** Chez un autre fournisseur, « f:1 » est un autre film. */
    @Test
    fun changerDeCompteOublieLesPositionsPasUnNouveauMotDePasse() =
        runBlocking {
            val liste = compte()
            val film = remplir(liste, Sorte.FILM, listOf(film(1))).single()
            garder(film.video(), 42)
            donnees.remplacerAcces(liste, Acces.Xtream("http://x.invalid", "moi", "neuf"))
            assertEquals(42L, minutes(film.video()))
            donnees.remplacerAcces(liste, Acces.Xtream("http://y.invalid", "moi", "neuf"))
            assertNull(minutes(film.video()))
            // Une écriture en retard ne la fait pas revenir : ce titre n'est plus connu.
            garder(film.video(), 43)
            assertNull(minutes(film.video()))
        }

    @Test
    fun supprimerLaListeEffaceSesPositionsEtAucuneAdresseNEstEnClair() =
        runBlocking {
            val liste = compte()
            val film = remplir(liste, Sorte.FILM, listOf(film(1))).single()
            garder(film.video(), 42)
            verifierAucuneTrace(contexte, "serveur-invente", "affiche.jpg")
            donnees.supprimer(liste)
            assertTrue(donnees.positions.commences(9).isEmpty())
            assertNull(minutes(film.video()))
        }

    /** L'écran se ferme juste après une rafale d'écritures : la dernière gagne, et une panne ne casse rien. */
    @Test
    fun lesEcrituresGardentLeurOrdreEtUneMemoirePleineNArreteRien() =
        runBlocking {
            val notes = Collections.synchronizedList(mutableListOf<String>())
            val noter: (String, Throwable?) -> Unit = { quoi, _ -> notes += quoi }
            val catalogues = Catalogues(donnees, Telechargement(noter), noter, { true }, portee)
            val film = remplir(compte(), Sorte.FILM, listOf(film(1))).single()
            (1L..40).forEach { catalogues.garder(film.video(), it * MINUTE, HEURE, false) }
            repeat(100) { if (minutes(film.video()) != 40L) delay(50) }
            delay(300)
            assertEquals(40L, minutes(film.video()))

            refuserLesEcritures("position")
            catalogues.garder(film.video(), 50 * MINUTE, HEURE, false)
            repeat(100) { if (notes.isEmpty()) delay(50) }
            assertEquals(listOf("Position non gardée"), notes.toList())
            assertEquals(40L, minutes(film.video()))
        }

    @Test
    fun laSuiteRelitLeVerrouDeLaSerie() =
        runBlocking {
            val liste = compte()
            val series = listOf(TitreImporte("s:7", "Une série", sorte = Sorte.SERIE))
            val titre = remplir(liste, Sorte.SERIE, series).single()
            val episodes = listOf(Episode("e:71", 1, 1, "", "mkv", 0), Episode("e:72", 1, 2, "", "mkv", 0))
            val films = donnees.films
            assertEquals("e:72", films.suivant(titre, episodes, episodes[0])!!.cle)
            assertNull(films.suivant(titre, episodes, episodes[1]))
            val accord = code()
            donnees.verrouillerCategorie(films.categories(liste, Sorte.SERIE).single().id)
            // Le titre lu avant le verrou se croit encore libre.
            assertFalse(titre.verrouille)
            assertNull(films.suivant(titre, episodes, episodes[0]))
            assertEquals("e:72", films.suivant(titre, episodes, episodes[0], accord)!!.cle)
            donnees.activer(liste, false)
            assertNull(films.suivant(titre, episodes, episodes[0], accord))
        }
}
