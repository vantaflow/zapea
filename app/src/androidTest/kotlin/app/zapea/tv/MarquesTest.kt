package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Parental
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Favoris, masquage et verrous dans la base, sans écran. */
@RunWith(AndroidJUnit4::class)
class MarquesTest : EssaiBase() {
    /** « nom/groupe » ou « nom/groupe/adresse ». */
    private suspend fun importer(
        liste: Long,
        vararg chaines: String,
    ) = donnees.importer(
        liste,
        chaines.asSequence().mapIndexed { i, texte ->
            val (nom, groupe) = texte.split('/')
            val adresse = texte.split('/').getOrNull(2) ?: "a:$nom"
            ChaineImportee(nom, groupe, "m:|$nom", "r$adresse", adresse, i + 1)
        },
    ) { InfosListe() }

    private suspend fun nouvelle(vararg chaines: String): Long =
        donnees.ajouterListe("Liste", Acces.Fichier).also { importer(it, *chaines) }

    private suspend fun visibles(
        liste: Long,
        groupe: String? = null,
    ) = donnees.chaines(liste, 0, 99, groupe).map { it.nom }

    private suspend fun chaine(
        liste: Long,
        nom: String,
    ): Chaine = donnees.chaines(liste, 0, 99).first { it.nom == nom }

    /** Numéros des chaînes verrouillées : leur nom, lui, n'est plus lisible. */
    private suspend fun verrouillees(liste: Long): List<Int?> =
        donnees.chaines(liste, 0, 99).filter { it.verrouillee }.map { it.numero }

    private suspend fun accord() = Parental(donnees).choisir("1234", null)!!

    @Test
    fun lesFavorisReunissentLesListesEtSurviventAUneMiseAJour() =
        runBlocking {
            val une = nouvelle("A/Info", "B/Info", "C/Sport")
            val deux = nouvelle("D/Info", "E/Info")
            assertEquals(0, donnees.nombreFavoris())
            donnees.marquer(chaine(deux, "E").id, Genre.FAVORI, true)
            donnees.marquer(chaine(une, "C").id, Genre.FAVORI, true)
            donnees.marquer(chaine(une, "A").id, Genre.FAVORI, true)
            assertEquals(listOf("A", "C", "E"), donnees.pageFavoris(0, 9).map { it.nom })
            assertEquals(listOf("C"), donnees.pageFavoris(1, 1).map { it.nom })
            val e = donnees.pageFavoris(2, 1).single()
            assertEquals(2, donnees.rang(e, null, favoris = true))
            assertEquals("A", donnees.voisine(e, null, suivante = true, favoris = true)!!.nom)
            val a = donnees.pageFavoris(0, 1).single()
            assertEquals("E", donnees.voisine(a, null, suivante = false, favoris = true)!!.nom)
            assertEquals("C", donnees.voisine(a, null, suivante = true, favoris = true)!!.nom)

            importer(une, "C/Sport", "Z/Info", "A/Info")
            assertEquals(listOf("C", "A", "E"), donnees.pageFavoris(0, 9).map { it.nom })
            donnees.activer(deux, false)
            assertEquals(2, donnees.nombreFavoris())
            donnees.marquer(chaine(une, "A").id, Genre.FAVORI, false)
            assertEquals(listOf("C"), donnees.pageFavoris(0, 9).map { it.nom })
        }

    @Test
    fun ceQuiEstMasqueNApparaitNullePart() =
        runBlocking {
            val liste = nouvelle("A/Info", "B/Info", "C/Sport", "D/Sport", "E/Info")
            val b = chaine(liste, "B")
            donnees.marquer(b.id, Genre.FAVORI, true)
            donnees.marquer(b.id, Genre.MASQUE, true)
            donnees.marquerGroupe(liste, "Sport", Genre.MASQUE, true)
            assertEquals(listOf("A", "E"), visibles(liste))
            assertEquals(listOf("Info" to 2), donnees.groupes(liste).map { it.nom to it.chaines })
            assertEquals("E", donnees.voisine(chaine(liste, "A"), null, suivante = true)!!.nom)
            assertEquals(1, donnees.rang(chaine(liste, "E"), null))
            assertTrue(donnees.parNumero(2).isEmpty() && donnees.parNumero(3).isEmpty())
            assertNull(donnees.actuelle(b))
            assertEquals(0, donnees.nombreFavoris())
            assertEquals(2, donnees.auHasard(9).size)

            // Une chaîne ajoutée plus tard dans le groupe est masquée aussi.
            importer(liste, "A/Info", "B/Info", "C/Sport", "N/Sport", "E/Info")
            assertEquals(listOf("A", "E"), visibles(liste))

            val masquees = donnees.masquees(0, 50)
            assertEquals(listOf("Sport", "B"), masquees.map { it.nom })
            assertEquals(listOf(true, false), masquees.map { it.chaine == null })
            donnees.marquer(masquees[1].chaine!!, Genre.MASQUE, false)
            assertEquals(listOf("A", "B", "E"), visibles(liste))
            assertEquals(1, donnees.nombreFavoris())
            donnees.marquerGroupe(liste, "Sport", Genre.MASQUE, false)
            assertEquals(listOf("A", "B", "C", "N", "E"), visibles(liste))
        }

    @Test
    fun unGroupeVerrouilleGardeSesChainesMemeRenomme() =
        runBlocking {
            val liste = nouvelle("A/Adulte", "B/Adulte", "C/Info")
            donnees.marquerGroupe(liste, "Adulte", Genre.VERROU, true)
            assertEquals(listOf(1, 2), verrouillees(liste))
            assertEquals(listOf(true, false), donnees.groupes(liste).map { it.verrouille })
            assertEquals(listOf("", "", "C"), visibles(liste))
            importer(liste, "A/Adulte", "B/Adulte", "N/Adulte", "C/Info")
            assertEquals(listOf(1, 2, 3), verrouillees(liste))
            assertEquals(0, donnees.nombreVerrousSansChaine())

            importer(liste, "A/Nuit", "B/Nuit", "N/Nuit", "C/Info")
            assertEquals(listOf(1, 2, 3), verrouillees(liste))
            assertEquals(1, donnees.nombreVerrousSansChaine())
            val perdu = donnees.verrous(accord()).single { it.sansChaine }
            assertTrue(perdu.groupe)
            assertEquals("Adulte", perdu.nom)
        }

    @Test
    fun lesDoublonsNeContournentPasUnVerrou() =
        runBlocking {
            // B a la même adresse que le second A : le verrou passe de proche en proche.
            val liste = nouvelle("A/Info/x", "A/Info/y", "B/Info/y", "C/Info")
            donnees.marquer(donnees.chaines(liste, 0, 1).single().id, Genre.VERROU, true)
            assertEquals(listOf(1, 2, 3), verrouillees(liste))
            importer(liste, "A/Info/z", "C/Info", "D/Info/y")
            assertEquals(listOf(1, 3), verrouillees(liste))
            assertEquals(0, donnees.nombreVerrousSansChaine())
        }

    @Test
    fun uneLongueSuiteDeDoublonsSeVerrouilleEnEntierEtVite() =
        runBlocking {
            // Chaque chaîne partage son nom avec la précédente, et son adresse avec la suivante.
            val liste = nouvelle(*Array(6_000) { "N${(it + 1) / 2}/G/x${it / 2}" })
            val debut = System.nanoTime()
            donnees.marquer(donnees.chaines(liste, 0, 1).single().id, Genre.VERROU, true)
            val duree = (System.nanoTime() - debut) / 1_000_000
            assertEquals(0, donnees.auHasard(9).size)
            assertTrue("$duree ms", duree < 10_000)
        }

    @Test
    fun uneMarquePoseeApresUneMiseAJourNEstPasPerdue() =
        runBlocking {
            val liste = nouvelle("A/Info/x", "B/Info")
            val vue = chaine(liste, "A")
            importer(liste, "B/Info", "A/Info/y")
            assertFalse(donnees.marquer(vue.id, Genre.VERROU, true))
            assertTrue(donnees.marquer(vue, Genre.VERROU, true))
            assertEquals(listOf(2), verrouillees(liste))
            importer(liste, "B/Info")
            assertFalse(donnees.marquer(vue, Genre.FAVORI, true))
        }

    @Test
    fun deverrouillerTientApresUneMiseAJour() =
        runBlocking {
            val chaines = arrayOf("A/Info/x", "A/Info/y", "C/Nuit", "D/Nuit")
            val liste = nouvelle(*chaines)
            val accord = accord()
            val a = donnees.chaines(liste, 0, 1).single()
            donnees.marquer(a.id, Genre.VERROU, true)
            assertEquals("A", donnees.actuelle(a, accord)!!.nom)
            assertTrue(donnees.verrous(accord).all { it.nom == "A" && !it.sansChaine })
            assertTrue(donnees.deverrouiller(a.id, accord))
            importer(liste, *chaines)
            assertTrue(verrouillees(liste).isEmpty())

            donnees.marquerGroupe(liste, "Nuit", Genre.VERROU, true)
            val c = donnees.chaines(liste, 2, 1).single()
            assertFalse(donnees.deverrouiller(c.id, accord))
            donnees.deverrouillerGroupe(liste, "Nuit", accord)
            importer(liste, *chaines)
            assertTrue(verrouillees(liste).isEmpty())
            assertEquals(0, donnees.nombreVerrous())
        }

    @Test
    fun soixanteMilleChainesRestentRapides() =
        runBlocking {
            // Un vrai fournisseur en donne 54 909, dans 888 groupes.
            val liste = nouvelle(*Array(60_000) { "C$it/G${it / 67}" })
            donnees.marquerGroupe(liste, "G1", Genre.MASQUE, true)
            donnees.marquerGroupe(liste, "G2", Genre.VERROU, true)
            donnees.marquer(chaine(liste, "C3").id, Genre.FAVORI, true)
            val derniere = donnees.chaines(liste, 59_932, 1).single()
            assertEquals("C59999", derniere.nom)
            val actions =
                mapOf<String, suspend () -> Unit>(
                    "page" to { donnees.chaines(liste, 59_000, 100) },
                    "page du groupe" to { donnees.chaines(liste, 0, 100, "G895") },
                    "voisine" to { donnees.voisine(derniere, null, suivante = true) },
                    "favoris" to { donnees.pageFavoris(0, 100) },
                    "rang" to { donnees.rang(derniere, null) },
                )
            val durees =
                actions.mapValues { (_, action) ->
                    action()
                    val debut = System.nanoTime()
                    action()
                    (System.nanoTime() - debut) / 1_000_000
                }
            assertTrue("en ms : $durees", durees.values.all { it <= 200 })
            val debut = System.nanoTime()
            assertEquals(895, donnees.groupes(liste).size)
            donnees.marquer(derniere.id, Genre.FAVORI, true)
            val actionMs = (System.nanoTime() - debut) / 1_000_000
            assertTrue("groupes et favori : $actionMs ms", actionMs <= 5_000)
        }
}
