package app.zapea.tv

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.titresFabriques
import app.zapea.coeur.guide.recherche
import app.zapea.coeur.listes.LecteurTitres
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.LigneCategorie
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.TitresTrouves
import app.zapea.tv.donnees.auRepertoire
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val TITRES = 190_000
private const val CATEGORIES = 433

/** Environ 30 000 titres : les premiers que l'index rend. */
private const val VERROUILLEES = 69
private const val LOT = 500
private const val MEMOIRE_MAX = 64L * 1_048_576

/** Garde-fou d'émulateur : les 0,2 s se prouvent sur la box. */
private const val DUREE_MAX_MS = 1_000L

/** La recherche dans un catalogue entier, aussi grand que celui d'un vrai fournisseur. */
@RunWith(AndroidJUnit4::class)
class RechercheDureeTest : EssaiBase() {
    private var depart = 0L
    private var hausse = 0L

    private fun occupee(): Long {
        System.gc()
        return Runtime.getRuntime().run { totalMemory() - freeMemory() }
    }

    private fun relever() {
        hausse = maxOf(hausse, occupee() - depart)
    }

    private suspend fun rangees(): List<LigneCategorie> {
        val liste = donnees.ajouterListe("Grand compte", Acces.Xtream("http://x.invalid", "moi", "code"))
        donnees.importer(liste, sequenceOf(ChaineImportee("Une", "Info", "x:1")))
        donnees.films.ranger(liste, Sorte.FILM, (1..CATEGORIES).associate { "$it" to "Genre $it" })
        return donnees.films.categories(liste, Sorte.FILM)
    }

    /** Le même travail que la préparation, sans serveur : lui aussi garderait sa part de la mémoire. */
    private suspend fun preparer(categories: List<LigneCategorie>) {
        var premier = 1
        categories.forEachIndexed { rang, ligne ->
            val nombre = TITRES / CATEGORIES + if (rang < TITRES % CATEGORIES) 1 else 0
            val flux = titresFabriques(nombre, premier = premier, categorie = ligne.cle.toInt())
            val suivi = donnees.repertoire.suivre(ligne)
            for (lot in LecteurTitres(flux, ligne.sorte, ligne.cle).titres().chunked(LOT)) {
                suivi.recevoir(lot.map { it.auRepertoire(ligne) })
            }
            suivi.finir()
            premier += nombre
            if (rang % 40 == 0) relever()
        }
    }

    private suspend fun chercher(texte: String): Pair<Long, TitresTrouves> {
        val demande = recherche(texte)!!
        val debut = SystemClock.elapsedRealtime()
        val trouves = donnees.repertoire.chercher(demande)
        return SystemClock.elapsedRealtime() - debut to trouves
    }

    @Test
    fun centQuatreVingtDixMilleTitresSeCherchentSansAttendre() =
        runBlocking {
            val categories = rangees()
            assertEquals(CATEGORIES, categories.size)
            depart = occupee()
            val debut = SystemClock.elapsedRealtime()
            preparer(categories)
            val preparation = (SystemClock.elapsedRealtime() - debut) / 1_000
            val avancement = donnees.repertoire.avancement(0)
            assertEquals(listOf(CATEGORIES, TITRES), avancement.run { listOf(connues, titres) })

            // Du plus large, qui convient à tous les titres, au plus précis.
            val textes = listOf("fi", "film", "inv num", "numéro 18", "film 189999")
            val lues = textes.associateWith { chercher(it) }
            relever()
            val durees = lues.mapValues { it.value.first }
            val memoire = "+${hausse / 1_048_576} Mo"
            println("ZAPEA recherche dans $TITRES titres : $durees ms, prêts en $preparation s, $memoire")
            assertTrue(memoire, hausse < MEMOIRE_MAX)
            assertTrue("$durees", durees.values.all { it < DUREE_MAX_MS })
            assertTrue(lues.getValue("fi").second.run { partiel && films.size == 30 })
            val precis = lues.getValue("film 189999").second.films
            assertEquals(listOf("Film inventé numéro 189999"), precis.map { it.nom })

            // Le pire cas : l'index rend d'abord 30 000 titres qu'il faut tous écarter. Relevé, sans borne.
            Parental(donnees).choisir("1234", null)!!
            categories.take(VERROUILLEES).forEach { donnees.verrouillerCategorie(it.id) }
            val (duree, trouves) = chercher("fi")
            println("ZAPEA recherche derrière 30 000 titres verrouillés : $duree ms")
            val ouvertes = categories.drop(VERROUILLEES).map { it.id }.toSet()
            assertEquals(30, trouves.films.size)
            assertTrue(trouves.films.all { it.categorie in ouvertes })
        }
}
