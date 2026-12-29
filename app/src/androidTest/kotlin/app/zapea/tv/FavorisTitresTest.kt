package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Titre
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val AFFICHE = "http://serveur-invente.invalid/affiche.jpg"

/** Films et séries favoris : gardés sur la télé avec leurs verrous, même quand le catalogue ne les garde plus. */
@RunWith(AndroidJUnit4::class)
class FavorisTitresTest : EssaiBase() {
    private suspend fun compte(serveur: String = "http://x.invalid"): Long {
        val liste = donnees.ajouterListe("Compte", Acces.Xtream(serveur, "moi", "code"))
        donnees.importer(liste, sequenceOf(ChaineImportee("Une", "Info", "x:1")))
        return liste
    }

    /** Une catégorie par liste de titres ; rend les titres de la première. */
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

    /** Celles des films. */
    private suspend fun categories(liste: Long) = donnees.films.categories(liste, Sorte.FILM).map { it.id }

    private fun film(
        numero: Int,
        adulte: Boolean = false,
    ) = TitreImporte("f:$numero", "Film $numero", "mkv", adulte, affiche = AFFICHE, annee = "2019", note = "7.1")

    private suspend fun noms(serie: Boolean? = null) = donnees.favoris.page(serie, 0, 9).map { it.nom }

    private suspend fun code(): Accord = Parental(donnees).choisir("1234", null)!!

    @Test
    fun unFavoriSurvitAUneMiseAJourEtALaPurge() =
        runBlocking {
            val liste = compte()
            val (un, deux) = remplir(liste, Sorte.FILM, listOf(film(1), film(2)))
            val serie = TitreImporte("s:7", "Une série", affiche = AFFICHE, sorte = Sorte.SERIE)
            val feuilleton = remplir(liste, Sorte.SERIE, listOf(serie)).single()
            assertFalse(donnees.favoris.est(un))
            listOf(un, feuilleton, deux).forEach { assertTrue(donnees.favoris.poser(it)) }
            rouvrir()
            assertEquals(listOf("Film 2", "Une série", "Film 1"), noms())
            assertEquals(listOf("Film 2", "Film 1") to listOf("Une série"), noms(serie = false) to noms(serie = true))
            assertEquals(listOf(3, 2, 1), listOf(null, false, true).map { donnees.favoris.nombre(it) })
            assertEquals(listOf(2, 1, 0), listOf(un, feuilleton, deux).map { donnees.favoris.rang(null, it) })
            assertEquals(1 to 0, donnees.favoris.rang(false, un) to donnees.favoris.rang(true, feuilleton))

            // Rechargée, puis partie avec ses titres : nom, année, note et affiche restent.
            remplir(liste, Sorte.FILM, listOf(film(2), film(1)))
            assertTrue(donnees.favoris.est(un))
            donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Neuve"))
            assertNull(donnees.films.titre(liste, un.trace))
            val garde = donnees.favoris.page(false, 1, 1).single()
            val lus = listOf(garde.nom, garde.annee, garde.note, garde.conteneur, garde.trace, garde.verrouille)
            assertEquals(listOf("Film 1", "2019", "7.1", "mkv", un.trace, false), lus)
            assertEquals(AFFICHE, donnees.films.affiche(garde))
            assertTrue(donnees.favoris.categories(garde.liste, garde.trace).isEmpty())
            // Sa catégorie revient, encore vide : c'est elle qu'il faut recharger.
            donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Neuve", "1" to "Catégorie 1"))
            assertEquals(categories(liste).takeLast(1), donnees.favoris.categories(garde.liste, garde.trace))

            donnees.activer(liste, false)
            assertTrue(noms().isEmpty())
            donnees.activer(liste, true)
            donnees.favoris.retirer(garde)
            assertEquals(listOf("Film 2", "Une série"), noms())
            assertNull(donnees.favoris.rang(false, garde))
        }

    @Test
    fun unFilmM3uRenommeResteFavori() =
        runBlocking {
            fun film(
                nom: String,
                repere: String,
            ) = TitreImporte("m:|$nom", nom, "mkv", groupe = "G", repere = repere, adresse = "http://x.invalid/$repere")

            val liste = donnees.ajouterListe("Fichier", Acces.Fichier)
            donnees.importer(liste, chaines(1))
            donnees.films.remplacerM3u(liste, listOf(film("A", "a"), film("B", "b"), film("B", "autre")), 0)
            val (a, b, autre) = titres(categories(liste).single())
            listOf(a, b).forEach { assertTrue(donnees.favoris.poser(it)) }
            // Même nom, autre adresse, et les deux sont là : ce n'est pas le même film.
            assertFalse(donnees.favoris.est(autre))

            // A change de nom, B d'adresse.
            donnees.films.remplacerM3u(liste, listOf(film("A VF", "a"), film("B", "z"), film("C", "c")), 0)
            val neufs = titres(categories(liste).single())
            assertEquals(listOf(true, true, false), neufs.map { donnees.favoris.est(it) })
            val favoris = donnees.favoris.page(false, 0, 9)
            assertEquals(listOf("B", "A"), favoris.map { it.nom })
            assertEquals(listOf("B", "A VF"), favoris.map { donnees.films.titre(liste, it.trace)!!.nom })
            // Posé de nouveau, il n'y est pas deux fois ; retiré, il ne laisse rien.
            donnees.favoris.poser(neufs[0])
            assertEquals(listOf("A VF", "B"), noms().sorted())
            neufs.forEach { donnees.favoris.retirer(it) }
            assertEquals(0, donnees.favoris.nombre())
        }

    /** La catégorie verrouillée disparaît ensuite : le verrou ne tient plus qu'à ce que le favori a retenu. */
    @Test
    fun leVerrouTientApresLaPurge() =
        runBlocking {
            val liste = compte()
            val (un, adulte) =
                remplir(liste, Sorte.FILM, listOf(film(1), film(2, adulte = true)), listOf(film(1), film(3)))
            listOf(un, adulte).forEach { donnees.favoris.poser(it) }
            assertEquals(listOf("Film 2", "Film 1"), noms())
            val accord = code()
            assertEquals(listOf("", "Film 1"), noms())
            donnees.verrouillerCategorie(categories(liste)[1])
            donnees.films.ranger(liste, Sorte.FILM, mapOf("1" to "Catégorie 1"))
            val cache = donnees.favoris.page(null, 1, 1).single()
            assertEquals(listOf("", null, null, true), listOf(cache.nom, cache.annee, cache.note, cache.verrouille))
            assertFalse(cache.toString().contains("f:1"))
            assertTrue(donnees.films.ferme(liste, cache.trace))
            // Posé de nouveau depuis la catégorie restante, il ne l'oublie pas.
            assertTrue(donnees.favoris.poser(un))
            assertEquals(listOf("", ""), noms())
            donnees.retirerVerrou(donnees.verrous(accord).single(), accord)
            assertEquals(listOf("", "Film 1"), noms().sorted())
        }

    @Test
    fun lAfficheEstChiffreeEtMasquee() =
        runBlocking {
            val liste = compte()
            val film = remplir(liste, Sorte.FILM, listOf(film(1))).single()
            donnees.favoris.poser(film)
            verifierAucuneTrace(contexte, "serveur-invente", "affiche.jpg")
            val accord = code()
            donnees.verrouillerCategorie(categories(liste).single())
            donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Neuve"))
            assertNull(donnees.films.affiche(film))
            assertEquals(AFFICHE, donnees.films.affiche(film, accord))
        }

    /** Chez un autre fournisseur, « f:1 » est un autre film. */
    @Test
    fun changerDeCompteLesOublie() =
        runBlocking {
            val liste = compte()
            val film = remplir(liste, Sorte.FILM, listOf(film(1))).single()
            donnees.favoris.poser(film)
            donnees.remplacerAcces(liste, Acces.Xtream("http://x.invalid", "moi", "neuf"))
            assertEquals(listOf("Film 1"), noms())
            donnees.remplacerAcces(liste, Acces.Xtream("http://y.invalid", "moi", "neuf"))
            assertTrue(noms().isEmpty())
            // Le catalogue ne connaît plus ce titre : un appui en retard ne le fait pas revenir.
            assertFalse(donnees.favoris.poser(film))
            assertEquals(0, donnees.favoris.nombre())
        }

    @Test
    fun supprimerLaListeLesEfface() =
        runBlocking {
            val liste = compte()
            val film = remplir(liste, Sorte.FILM, listOf(film(1))).single()
            donnees.favoris.poser(film)
            donnees.supprimer(liste)
            assertEquals(0, donnees.favoris.nombre())
            assertFalse(donnees.favoris.est(film))
        }
}
