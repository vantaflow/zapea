package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.guide.BilanGuide
import app.zapea.coeur.guide.Canal
import app.zapea.coeur.guide.Periode
import app.zapea.coeur.guide.ProgrammeLu
import app.zapea.coeur.guide.recherche
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Trouvailles
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val HEURE = 3_600_000L

/** Recherche dans la base, sans écran. */
@RunWith(AndroidJUnit4::class)
class RechercheTest : EssaiBase() {
    private val maintenant = System.currentTimeMillis() / HEURE * HEURE

    /** « nom/groupe/identifiant de guide ». */
    private suspend fun liste(vararg chaines: String): Long {
        val liste = donnees.ajouterListe("Liste", Acces.Fichier)
        val lues =
            chaines.asSequence().map {
                val (nom, groupe, tvg) = it.split('/')
                ChaineImportee(nom, groupe, "m:|$nom", "r$nom", "a:$nom", 7, tvg = tvg)
            }
        donnees.importer(liste, lues) { InfosListe() }
        return liste
    }

    /** « titre » à une heure, comptée depuis maintenant, sur la chaîne « a ». */
    private suspend fun guide(vararg programmes: Pair<String, Int>): Long {
        val guide = donnees.guides.ajouter("http://x.invalid/g")
        remplir(guide, *programmes)
        return guide
    }

    private suspend fun remplir(
        guide: Long,
        vararg programmes: Pair<String, Int>,
    ) {
        val canal = Canal(setOf("i:a"), Periode(0, Long.MAX_VALUE))
        val lus =
            programmes.asSequence().map { (titre, heure) ->
                val debut = maintenant + heure * HEURE
                ProgrammeLu(canal, debut, debut + HEURE, titre, null)
            }
        donnees.guides.importer(guide, 10_000_000, lus, { BilanGuide(programmes.size, 0, true) })
    }

    private suspend fun chaines(texte: String) = donnees.chercher(recherche(texte)!!).map { it.nom }

    private suspend fun trouvailles(texte: String): Trouvailles =
        donnees.guides.chercher(recherche(texte)!!, maintenant + 1)

    private suspend fun titres(texte: String) = trouvailles(texte).lus.map { it.programme?.titre }

    @Test
    fun leNomSeTrouveSansAccentNiMajusculeEtAuMilieuDUnMot() =
        runBlocking {
            liste("Télé Été HD/G/", "beINSPORTS 1/G/", "Sport 24/G/", "100% Info/G/")
            assertEquals(listOf("Télé Été HD"), chaines("TELE ete"))
            // Le début d'un mot passe avant le milieu.
            assertEquals(listOf("Sport 24", "beINSPORTS 1"), chaines("sport"))
            assertEquals(listOf("beINSPORTS 1"), chaines("sport 1"))
            assertEquals(listOf("100% Info"), chaines("100%"))
            assertTrue(chaines("rien du tout").isEmpty())
        }

    @Test
    fun lesTitresSeTrouventEnCommencantParMaintenant() =
        runBlocking {
            liste("A/G/a", "A HD/G/a")
            val journaux = arrayOf("Le JOURNAL" to -5, "Journal de nuit" to 0, "Journal télévisé" to 3)
            guide(*journaux, "Cœur à prendre" to 4, "Film" to 1)
            assertEquals(listOf("Journal de nuit", "Journal télévisé", "Le JOURNAL"), titres("jou"))
            assertEquals(listOf("Journal télévisé"), titres("tele journ"))
            assertEquals(listOf("Cœur à prendre"), titres("coeur"))
            assertTrue(titres("journal* OR film").isEmpty())
            // Deux variantes de la chaîne, une seule ligne.
            assertEquals(1, trouvailles("film").lus.size)
        }

    @Test
    fun desMilliersDeChainesAuMemeIdentifiantNEpuisentPasLaMemoire() =
        runBlocking {
            val liste = liste(*Array(30_000) { "C$it/G/a" })
            guide(*Array(300) { "Film $it" to it })
            donnees.marquer(donnees.chaines(liste, 0, 1).single(), Genre.VERROU, true)
            val lus = trouvailles("film").lus
            assertEquals(60, lus.size)
            // La première chaîne libre, pas la verrouillée qui la précède.
            assertEquals(setOf("C1"), lus.map { it.chaine.nom }.toSet())
        }

    @Test
    fun unGuideRemplaceNeLaisseAucunAncienTitre() =
        runBlocking {
            val liste = liste("Alpha/G/a")
            val guide = guide("Ancien titre" to 1)
            remplir(guide, "Nouveau titre" to 1)
            assertTrue(titres("ancien").isEmpty())
            assertEquals(listOf("Nouveau titre"), titres("titre"))
            donnees.activer(liste, false)
            assertTrue(titres("titre").isEmpty() && chaines("alpha").isEmpty())
            donnees.activer(liste, true)
            donnees.guides.retirer(guide)
            assertTrue(titres("titre").isEmpty())
        }

    /** Pour les chaînes, chaque mot comptait déjà. Un programme verrouillé répond comme s'il n'existait pas. */
    @Test
    fun unChiffreSeulCompteAussi() =
        runBlocking {
            val liste = liste("TF 1/Jour/a", "TF 2/Jour/b", "Nuit/Nuit/c")
            assertEquals(listOf("TF 1"), chaines("tf 1"))
            val guide = guide("Top 5" to 1, "Top 7" to 2, "Top des tops" to 3)
            assertEquals(listOf("Top 7"), titres("top 7"))
            assertEquals(listOf("Top 5", "Top 7", "Top des tops"), titres("top 1"))
            donnees.marquerGroupe(liste, "Jour", Genre.VERROU, true)
            assertTrue(titres("top 7").isEmpty() && chaines("tf 1").isEmpty())

            // Le 7 ne passe plus que sur une chaîne verrouillée : même réponse que pour un chiffre inventé.
            val debut = maintenant + HEURE
            val lus =
                sequenceOf("i:a" to "Top 7", "i:c" to "Top 5").map { (cle, titre) ->
                    ProgrammeLu(Canal(setOf(cle), Periode(0, Long.MAX_VALUE)), debut, debut + HEURE, titre, null)
                }
            donnees.guides.importer(guide, 10_000_000, lus, { BilanGuide(2, 0, true) })
            assertEquals(listOf("Top 5"), titres("top 7"))
            assertEquals(titres("top 9"), titres("top 7"))
        }

    /** Une ligne « Chaîne verrouillée » qui vient et part au fil des lettres livrerait le nom (DC-28). */
    @Test
    fun masqueeOuVerrouilleeElleNExistePasPourLaRecherche() =
        runBlocking {
            val liste = liste("Alpha/G/a", "Alpha deux/H/a")
            guide("Secret" to 1)
            val une = donnees.chaines(liste, 0, 1).single()
            donnees.marquer(une, Genre.MASQUE, true)
            assertEquals(listOf("Alpha deux"), chaines("alpha"))
            // Un doublon visible reste trouvé.
            val visible = trouvailles("secret").lus.single()
            assertEquals("Alpha deux", visible.chaine.nom)

            donnees.marquerGroupe(liste, "H", Genre.VERROU, true)
            listOf("al", "alpha", "alpha deux", "introuvable").forEach { assertTrue(it, chaines(it).isEmpty()) }
            listOf("se", "secret", "introuvable").forEach {
                val lues = trouvailles(it)
                assertTrue(it, lues.lus.isEmpty() && !lues.partiel)
            }
        }

    /** La limite s'applique aux chaînes libres : les verrouillées, plus nombreuses, prendraient toute la place. */
    @Test
    fun desCentainesDeVerrouilleesNeCachentPasUneChaineLibre() =
        runBlocking {
            val liste = liste(*Array(200) { "Sport $it/Nuit/a" }, "Sport libre/Jour/b")
            guide("Match" to 1)
            donnees.marquerGroupe(liste, "Nuit", Genre.VERROU, true)
            assertEquals(listOf("Sport libre"), chaines("sport"))
            assertTrue(titres("match").isEmpty())
        }

    @Test
    fun uneTresGrandeListeSeChercheVite() =
        runBlocking {
            val liste = donnees.ajouterListe("Grande", Acces.Fichier)
            val chaines =
                (0 until 60_000).asSequence().map {
                    val nom = if (it % 500 == 0) "Sport $it" else "Chaîne $it"
                    ChaineImportee(nom, "G${it / 67}", "m:|$it", "r$it", "a", it, tvg = "t$it")
                }
            val debut = System.nanoTime()
            donnees.importer(liste, chaines) { InfosListe() }
            val importMs = (System.nanoTime() - debut) / 1_000_000
            val guide = donnees.guides.ajouter("http://x.invalid/g")
            val mots = listOf("Journal", "Film", "Match", "Série", "Magazine")
            val lus =
                (0 until 2_000).asSequence().flatMap { c ->
                    val canal = Canal(setOf("i:t$c"), Periode(0, Long.MAX_VALUE))
                    (0 until 100).asSequence().map { n ->
                        val de = maintenant + (n - 24) * HEURE
                        ProgrammeLu(canal, de, de + HEURE, "Le ${mots[(c + n) % 5]} numéro ${c * 100 + n}", null)
                    }
                }
            val debutGuide = System.nanoTime()
            donnees.guides.importer(guide, 100_000_000, lus, { BilanGuide(200_000, 0, true) })
            val guideMs = (System.nanoTime() - debutGuide) / 1_000_000
            val durees =
                listOf("sport", "le", "journal", "film 12345", "absent").associateWith {
                    val depart = System.nanoTime()
                    chaines(it)
                    trouvailles(it)
                    (System.nanoTime() - depart) / 1_000_000
                }
            val releve = "liste $importMs ms, guide $guideMs ms, recherches $durees"
            assertTrue(releve, durees.values.all { it <= 1_500 })
            assertTrue(trouvailles("le").partiel)
            assertFalse(trouvailles("12345").partiel)
        }
}
