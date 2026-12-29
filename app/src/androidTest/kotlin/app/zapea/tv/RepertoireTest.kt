package app.zapea.tv

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.guide.recherche
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.NomEpisode
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.LigneCategorie
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.TitreTrouve
import app.zapea.tv.donnees.video
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val TOUCHEES = "lignes_touchees"

/** La recherche dans les films et séries, sans écran : ce qu'elle trouve, et ce qu'elle ne laisse jamais deviner. */
@RunWith(AndroidJUnit4::class)
class RepertoireTest : EssaiBase() {
    private suspend fun compte(): Long {
        val liste = donnees.ajouterListe("Compte", Acces.Xtream("http://x.invalid", "moi", "code"))
        donnees.importer(liste, sequenceOf(ChaineImportee("Une", "Info", "x:1")))
        return liste
    }

    /** Catégories du compte, numérotées à partir de 1. */
    private suspend fun rangees(
        liste: Long,
        vararg noms: String,
        sorte: Sorte = Sorte.FILM,
    ): List<LigneCategorie> {
        donnees.films.ranger(liste, sorte, noms.withIndex().associate { "${it.index + 1}" to it.value })
        return donnees.films.categories(liste, sorte)
    }

    /** Films numérotés dans l'ordre, à partir de [premier]. */
    private suspend fun remplir(
        categorie: LigneCategorie,
        vararg noms: String,
        premier: Int = 1,
    ) = donnees.films.remplir(
        categorie.id,
        noms.asSequence().mapIndexed { i, nom -> TitreImporte("f:${premier + i}", nom) },
    )

    private suspend fun chercher(texte: String) = donnees.repertoire.chercher(recherche(texte)!!)

    private suspend fun trouves(texte: String): List<String> = chercher(texte).films.map { it.nom }

    private suspend fun code() = Parental(donnees).choisir("1234", null)!!

    @Test
    fun deuxLettresTrouventFilmsEtSeriesSansAccentNiMajuscule() =
        runBlocking {
            val liste = compte()
            val (drames, comedies) = rangees(liste, "Drames", "Comédies")
            remplir(drames, "L'Été inventé", "ÉTAPE", "Un cœur", "Autre")
            val feuilletons = rangees(liste, "Feuilletons", sorte = Sorte.SERIE).single()
            val serie = TitreImporte("s:7", "Les Étoiles", sorte = Sorte.SERIE)
            donnees.films.remplir(feuilletons.id, sequenceOf(serie))

            val lus = chercher("eT")
            // Celui qui commence par le texte passe devant.
            assertEquals(listOf("ÉTAPE", "L'Été inventé"), lus.films.map { it.nom })
            assertEquals(listOf("Les Étoiles"), lus.series.map { it.nom })
            assertFalse(lus.partiel)
            assertEquals(listOf("L'Été inventé"), trouves("inv ete"))
            assertEquals(listOf("Un cœur"), trouves("coeur"))
            val trouve = lus.films.first()
            assertEquals(listOf("Drames", drames.id, "f:2"), trouve.run { listOf(rayon, categorie, cle) })
            assertFalse(trouve.toString().contains("TAPE"))

            // Rangé aussi ailleurs, il ne paraît qu'une fois.
            remplir(comedies, "ÉTAPE", premier = 2)
            assertEquals(listOf("ÉTAPE"), trouves("etape"))
            donnees.activer(liste, false)
            assertTrue(trouves("etape").isEmpty())
        }

    @Test
    fun uneCategoriePurgeeSeChercheEncore() =
        runBlocking {
            val liste = compte()
            val drames = rangees(liste, "Drames").single()
            remplir(drames, "Un film", "Un autre")
            // Comme au-delà de 50 000 titres.
            executer("DELETE FROM titre")
            val trouve = chercher("un film").films.single()
            assertEquals(drames.id to "Un film", trouve.categorie to trouve.nom)
            assertNull(donnees.films.titre(liste, trouve.trace))
            // La catégorie disparue, ses titres ne se cherchent plus.
            rangees(liste)
            assertTrue(trouves("un film").isEmpty())
            assertEquals(0, donnees.repertoire.avancement(0).titres)
        }

    private suspend fun touchees() = donnees.reglage(TOUCHEES)!!.toInt()

    @Test
    fun uneRelectureNeTouchePasLesLignesIdentiques() =
        runBlocking {
            val drames = rangees(compte(), "Drames").single()
            remplir(drames, "Premier", "Deuxième", "Troisième")
            val avant = chercher("deuxieme").films.single()
            donnees.regler(TOUCHEES, "0")
            for (quoi in listOf("INSERT", "UPDATE", "DELETE")) {
                executer(
                    "CREATE TRIGGER compte_$quoi AFTER $quoi ON repertoire " +
                        "BEGIN UPDATE reglage SET valeur = valeur + 1 WHERE cle = '$TOUCHEES'; END",
                )
            }
            remplir(drames, "Premier", "Deuxième", "Troisième")
            assertEquals(0, touchees())
            remplir(drames, "Premier", "Renommé", "Troisième")
            assertEquals(1, touchees())
            assertEquals(avant.id, chercher("renomme").films.single().id)
            assertTrue(trouves("deuxieme").isEmpty())
        }

    @Test
    fun unTitreRetireParLeFournisseurNeSeTrouvePlus() =
        runBlocking {
            val drames = rangees(compte(), "Drames").single()
            remplir(drames, "Film resté", "Film parti")
            remplir(drames, "Film resté")
            assertEquals(listOf("Film resté"), trouves("film"))
            // Une réponse vide est une panne, pas un catalogue vide.
            assertThrows(EchecLecture::class.java) { runBlocking { remplir(drames) } }
            assertEquals(listOf("Film resté"), trouves("film"))
        }

    @Test
    fun uneCoupureNEffaceRien() =
        runBlocking {
            val drames = rangees(compte(), "Drames").single()
            remplir(drames, "Film un", "Film deux")
            val coupee =
                sequence {
                    yieldAll(List(150) { TitreImporte("f:${it + 10}", "Neuf ${it + 10}") })
                    throw EchecLecture(CauseEchec.COUPEE)
                }
            assertThrows(EchecLecture::class.java) { runBlocking { donnees.films.remplir(drames.id, coupee) } }
            assertEquals(listOf("Film deux", "Film un"), trouves("film"))
            // Ce qui a été lu avant la coupure se cherche déjà.
            assertEquals(listOf("Neuf 99"), trouves("neuf 99"))
        }

    @Test
    fun unTitreVerrouilleEtUnTitreInexistantDonnentLaMemeReponse() =
        runBlocking {
            val liste = compte()
            val (nuit, drames) = rangees(liste, "Nuit", "Drames")
            remplir(nuit, "Zébulon premier", "Zébulon second")
            val ailleurs = listOf("f:1" to "Zébulon premier", "f:3" to "Zébulon troisième", "f:4" to "Libre")
            donnees.films.remplir(drames.id, ailleurs.asSequence().map { (cle, nom) -> TitreImporte(cle, nom) })
            // « second » n'est rangé que dans la catégorie verrouillée, « premier » aussi dans une libre.
            assertEquals(3, trouves("zebulon").size)
            val (premier, second) = donnees.films.page(nuit.id, 0, 9)
            val troisieme = donnees.films.page(drames.id, 1, 1).single()
            // Le troisième n'est plus rangé que dans une catégorie libre, mais il a été commencé sous un verrou.
            donnees.positions.garder(troisieme.video(), 60_000, 3_600_000, finie = false)
            executer("UPDATE position SET verrous = char(31) || 'cf:1' || char(31)")
            code()
            donnees.verrouillerCategorie(nuit.id)
            listOf("ze", "zebulon", "zebulon premier", "zebulon second", "zebulon troisieme").forEach {
                val lus = chercher(it)
                val absent = chercher("introuvable")
                assertEquals(it, emptyList<TitreTrouve>(), lus.films + lus.series)
                assertEquals(it, absent.partiel, lus.partiel)
            }
            assertEquals(listOf("Libre"), trouves("li"))

            // Catégorie purgée, puis verrou gardé par le seul favori : toujours rien.
            donnees.favoris.poser(premier)
            executer("DELETE FROM titre WHERE categorie = ${nuit.id}")
            assertTrue(trouves("zebulon").isEmpty())
            donnees.films.ranger(liste, Sorte.FILM, mapOf("2" to "Drames"))
            assertTrue(trouves("zebulon").isEmpty())
            assertNull(donnees.films.titre(liste, second.trace))
        }

    /** La limite s'applique aux titres libres : sinon les verrouillés, plus nombreux, prendraient toute la place. */
    @Test
    fun desCentainesDeVerrouillesNeCachentPasUnTitreLibre() =
        runBlocking {
            val (nuit, mixte, drames) = rangees(compte(), "Nuit", "Mixte", "Drames")
            remplir(nuit, *Array(600) { "Rêve $it" })
            val aussiLaNuit = listOf("1", "2")
            val caches = (601..1_200).map { TitreImporte("f:$it", "Rêve $it", categories = aussiLaNuit) }
            donnees.films.remplir(mixte.id, caches.asSequence())
            remplir(drames, "Rêve libre", premier = 2_000)
            code()
            donnees.verrouillerCategorie(nuit.id)
            val lus = chercher("re")
            assertEquals(listOf("Rêve libre"), lus.films.map { it.nom })
            assertFalse(lus.partiel)
        }

    @Test
    fun tropDeReponsesSeDisent() =
        runBlocking {
            val drames = rangees(compte(), "Drames").single()
            remplir(drames, *Array(500) { "Film ${it + 100}" })
            val lus = chercher("film")
            assertEquals(30 to true, lus.films.size to lus.partiel)
            assertEquals(listOf("Film 237"), trouves("film 237"))
        }

    /** Le tri vient après la limite : sans le chiffre dans la demande, « Rocky 2 » n'aurait pas été lu. */
    @Test
    fun unChiffreSeulCompteMemeDerriereDesCentainesDeTitres() =
        runBlocking {
            val drames = rangees(compte(), "Drames").single()
            remplir(drames, *Array(600) { "Rocky ${it + 100}" }, "Rocky 2", "Matrix", "Matrix 1999")
            assertTrue(chercher("rocky").partiel)
            val lus = chercher("rocky 2")
            assertEquals(listOf("Rocky 2"), lus.films.map { it.nom })
            assertFalse(lus.partiel)
            // Une lettre seule reste écartée, et une frappe en cours ne vide pas la liste.
            assertTrue(chercher("rocky b").partiel)
            assertEquals(listOf("Matrix 1999", "Matrix"), trouves("matrix 1"))
            assertEquals(listOf("Matrix 1999"), trouves("matrix 19"))
        }

    /** Un titre verrouillé qui porte le chiffre laisse la même liste qu'un titre qui n'existe pas. */
    @Test
    fun leChiffreDUnTitreVerrouilleNeSeDevinePas() =
        runBlocking {
            val (nuit, drames) = rangees(compte(), "Nuit", "Drames")
            remplir(nuit, "Zébulon 2")
            remplir(drames, "Zébulon 5", "Zébulon rit", premier = 10)
            code()
            assertEquals(listOf("Zébulon 2"), trouves("zebulon 2"))
            donnees.verrouillerCategorie(nuit.id)
            assertEquals(listOf("Zébulon 5", "Zébulon rit"), trouves("zebulon 2"))
            assertEquals(trouves("zebulon 9"), trouves("zebulon 2"))
        }

    @Test
    fun unAdulteDisparaitDesQueLeCodeExiste() =
        runBlocking {
            val drames = rangees(compte(), "Drames").single()
            val titres = listOf(TitreImporte("f:1", "Film sage"), TitreImporte("f:2", "Film adulte", adulte = true))
            donnees.films.remplir(drames.id, titres.asSequence())
            assertEquals(listOf("Film adulte", "Film sage"), trouves("film"))
            code()
            assertEquals(listOf("Film sage"), trouves("film"))
        }

    @Test
    fun sansVerrouConnuLeDouteFerme() =
        runBlocking {
            val drames = rangees(compte(), "Drames").single()
            remplir(drames, "Film un", "Film deux")
            executer("UPDATE repertoire SET verrous = '' WHERE cle = 'f:1'")
            assertEquals(2, trouves("film").size)
            code()
            assertEquals(listOf("Film deux"), trouves("film"))
            // Relu depuis le fournisseur, on sait de nouveau.
            remplir(drames, "Film un", "Film deux")
            assertEquals(2, trouves("film").size)
        }

    private fun filmM3u(
        nom: String,
        groupe: String,
    ) = TitreImporte("m:|$nom", nom, "mkv", groupe = groupe, repere = nom, adresse = "http://x.invalid/$nom")

    private fun episodeM3u(numero: Int) =
        TitreImporte(
            cle = "m:|Feuilleton S01E0$numero",
            nom = "Feuilleton S01E0$numero",
            groupe = "Séries",
            sorte = Sorte.SERIE,
            repere = "e$numero",
            adresse = "http://x.invalid/e$numero",
            episode = NomEpisode("Feuilleton", 1, numero, "Épisode secret"),
        )

    private suspend fun fichier(vararg films: TitreImporte): Long {
        val liste = donnees.ajouterListe("Fichier", Acces.Fichier)
        donnees.importer(liste, chaines(1))
        donnees.films.remplacerM3u(liste, films.toList(), 0)
        return liste
    }

    @Test
    fun unGroupeM3uRenommeResteFerme() =
        runBlocking {
            val liste = fichier(filmM3u("Film A", "Nuit"), filmM3u("Film B", "Drames"), episodeM3u(1), episodeM3u(2))
            assertEquals(listOf("Film A", "Film B"), trouves("film"))
            // La série se trouve une fois ; ses épisodes ne se cherchent pas.
            assertEquals(listOf("Feuilleton"), chercher("feuilleton").series.map { it.nom })
            assertTrue(chercher("secret").series.isEmpty())
            code()
            val nuit = donnees.films.categories(liste, Sorte.FILM).first()
            donnees.verrouillerCategorie(nuit.id)
            assertEquals(listOf("Film B"), trouves("film"))
            donnees.films.remplacerM3u(liste, listOf(filmM3u("Film A", "Soir"), filmM3u("Film C", "Drames")), 0)
            assertEquals(listOf("Film C"), trouves("film"))
            assertTrue(chercher("feuilleton").series.isEmpty())
        }

    /** Une liste donnée en fichier ne sera jamais reprise seule : ses films manqueraient pour toujours. */
    @Test
    fun uneCopieM3uCoupeeSeFinitPlusTard() =
        runBlocking {
            fichier(filmM3u("Film A", "Drames"), filmM3u("Film B", "Drames"))
            executer("DELETE FROM repertoire WHERE cle LIKE '%Film B'")
            executer("UPDATE categorie SET indexee = NULL")
            assertEquals(listOf("Film A"), trouves("film"))
            donnees.repertoire.rattraper()
            assertEquals(listOf("Film A", "Film B"), trouves("film"))
        }

    @Test
    fun lesSignesDeLIndexNeSontPasDesOrdres() =
        runBlocking {
            val drames = rangees(compte(), "Drames").single()
            remplir(drames, "Avatar inventé", "Nuit")
            listOf("-avatar", "(avatar", "avatar\"", "'avatar'", "avatar*", "^avatar").forEach {
                assertEquals(it, listOf("Avatar inventé"), trouves(it))
            }
            // Chaque mot compte comme un mot : rien n'est ni un « ou », ni un nom de colonne.
            listOf("avatar OR nuit", "nom:avatar", "avatar NEAR/2 nuit", "avatar NOT nuit").forEach {
                assertTrue(it, trouves(it).isEmpty())
            }
            assertNull(recherche("\" * ( : -"))
        }

    /** La recherche passe après le catalogue : en panne, elle ne l'empêche pas de se remplir. */
    @Test
    fun uneRechercheEnPanneLaisseLaCategorieSeRemplir() =
        runBlocking {
            val drames = rangees(compte(), "Drames").single()
            refuserLesEcritures("repertoire")
            assertEquals(2, remplir(drames, "Film un", "Film deux"))
            assertTrue(trouves("film").isEmpty())
            assertNull(donnees.films.categorie(drames.id)!!.indexee)
            executer("DROP TRIGGER plein")
            remplir(drames, "Film un", "Film deux")
            assertEquals(2, trouves("film").size)
        }

    @Test
    fun supprimerLaListeVideLeRepertoire() =
        runBlocking {
            val liste = compte()
            remplir(rangees(liste, "Drames").single(), *Array(1_200) { "Film $it" })
            assertEquals(1_200, donnees.repertoire.avancement(0).titres)
            donnees.supprimer(liste)
            assertEquals(0, donnees.repertoire.avancement(0).titres)
            assertTrue(trouves("film").isEmpty())
        }

    /** Garde-fou large : un émulateur ne prouve pas les 0,2 s, réservées à la box. */
    @Test
    fun deuxLettresParmiVingtMilleTitresSeTrouventVite() =
        runBlocking {
            val (nuit, drames) = rangees(compte(), "Nuit", "Drames")
            remplir(nuit, *Array(10_000) { "Rêve $it" })
            remplir(drames, *Array(10_000) { "Rêve libre $it" }, premier = 20_000)
            code()
            donnees.verrouillerCategorie(nuit.id)
            val debut = SystemClock.elapsedRealtime()
            val lus = chercher("re")
            val duree = SystemClock.elapsedRealtime() - debut
            println("ZAPEA deux lettres parmi 20 000 titres, 10 000 verrouillés : $duree ms")
            assertEquals(30 to true, lus.films.size to lus.partiel)
            assertTrue("$duree ms", duree < 2_000)
        }
}
