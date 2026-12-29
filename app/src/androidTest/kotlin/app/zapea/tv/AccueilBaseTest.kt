package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.essai.guideXmltv
import app.zapea.coeur.guide.Connues
import app.zapea.coeur.guide.LecteurXmltv
import app.zapea.coeur.lecture.Vue
import app.zapea.coeur.lecture.Vues
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Commence
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.VUES
import app.zapea.tv.donnees.video
import app.zapea.tv.ecrans.EtatAccueil
import app.zapea.tv.lecture.Regard
import app.zapea.tv.listes.Affiches
import app.zapea.tv.listes.Logos
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val MINUTE = 60_000L
private const val HEURE = 60 * MINUTE

/** Ce que l'accueil lit dans la base, sans écran. */
@RunWith(AndroidJUnit4::class)
class AccueilBaseTest : EssaiBase() {
    private val depart = System.currentTimeMillis() / HEURE * HEURE
    private val etat by lazy { EtatAccueil(donnees) { depart + HEURE / 2 } }

    private suspend fun importer(
        liste: Long,
        vararg noms: String,
    ) = donnees.importer(
        liste,
        noms.asSequence().map {
            ChaineImportee(it, "G", "m:|$it", "r$it", "a:$it", tvg = it, logo = "http://x.invalid/$it.png")
        },
    ) { InfosListe() }

    private suspend fun liste(vararg noms: String): Long =
        donnees.ajouterListe("Liste", Acces.Fichier).also { importer(it, *noms) }

    /** Vues dans cet ordre, la dernière en dernier. */
    private suspend fun voir(
        liste: Long,
        vararg noms: String,
    ) {
        val lues = donnees.chaines(liste, 0, 99).associateBy { it.nom }
        val avant = Vues.depuis(donnees.reglage(VUES))
        val vues = noms.fold(avant) { toutes, nom -> toutes.voir(Vue(liste, null, lues.getValue(nom).trace)) }
        donnees.regler(VUES, vues.enTexte())
    }

    private suspend fun marquer(
        liste: Long,
        nom: String,
        genre: Genre,
        oui: Boolean = true,
    ) {
        val lues = donnees.chaines(liste, 0, 99)
        donnees.marquer(lues.first { it.nom == nom }, genre, oui)
    }

    /** Un programme par heure sur chacune de ces chaînes. */
    private suspend fun guide(vararg ids: String) {
        val guide = donnees.guides.ajouter("http://x.invalid/g")
        val flux = FluxFabrique(guideXmltv(ids.toList(), depart - 2 * HEURE, 12))
        val lecteur = LecteurXmltv(flux, Connues(donnees.guides.connues(null), depart))
        donnees.guides.importer(guide, 10_000_000, lecteur.programmes(), lecteur::bilan)
    }

    private suspend fun titreDe(film: Commence) = donnees.films.titre(film.liste, Trace(film.titre, ""))

    private fun grande() = etat.vedette?.chaine?.nom

    private fun rangee(): List<String> {
        val regards = etat.chaines.map { it.regard }
        return regards.map { it.chaine.nom }
    }

    @Test
    fun lesFavoritesPassentAvantLesVuesPuisLesPremieres() =
        runBlocking {
            etat.rafraichir(null)
            assertTrue(etat.pret)
            assertEquals(0 to 0, etat.montrees to etat.listes)
            assertNull(etat.vedette)

            // Jamais regardé : la première, puis les suivantes.
            val une = liste("A", "B", "C", "D")
            etat.rafraichir(null)
            assertEquals("A" to listOf("B", "C", "D"), grande() to rangee())
            assertFalse(etat.vedette!!.favoris)

            voir(une, "D", "C", "B")
            etat.rafraichir(null)
            assertEquals("B" to listOf("C", "D"), grande() to rangee())

            val deux = liste("X", "Y")
            marquer(deux, "Y", Genre.FAVORI)
            marquer(une, "A", Genre.FAVORI)
            etat.rafraichir(null)
            assertEquals("B" to listOf("A", "Y"), grande() to rangee())
            // Depuis une favorite, on zappe dans les favorites.
            assertTrue(etat.chaines.all { it.regard.favoris })

            // Listes désactivées : rien ne reste, et l'écran sait qu'il y en a.
            listOf(une, deux).forEach { donnees.activer(it, false) }
            etat.rafraichir(null)
            assertEquals(0 to 2, etat.montrees to etat.listes)
            assertNull(etat.vedette)
            assertTrue(etat.chaines.isEmpty())
        }

    @Test
    fun laVedetteNEstPasRepetee() =
        runBlocking {
            val liste = liste(*Array(30) { "C$it" })
            etat.rafraichir(null)
            assertEquals("C0" to (1..20).map { "C$it" }, grande() to rangee())

            // Jamais rien regardé, et la première chaîne est aussi favorite.
            marquer(liste, "C0", Genre.FAVORI)
            marquer(liste, "C5", Genre.FAVORI)
            etat.rafraichir(null)
            assertEquals("C0" to listOf("C5"), grande() to rangee())
            marquer(liste, "C0", Genre.FAVORI, false)

            // Seule favorite et déjà en grand : la rangée se remplit autrement.
            voir(liste, "C7", "C5")
            etat.rafraichir(null)
            assertEquals("C5" to listOf("C7"), grande() to rangee())
            assertTrue(etat.vedette!!.chaine.favorite)

            // La chaîne ouverte derrière l'accueil passe devant ce qui a été retenu.
            val ouverte = donnees.chaines(liste, 9, 1).single()
            etat.rafraichir(Regard(ouverte, "G"))
            assertEquals("C9" to listOf("C5"), grande() to rangee())
            assertEquals("G", etat.vedette!!.groupe)
            // Partie de la liste pendant qu'on la regarde, elle garde sa place : son image est derrière.
            importer(liste, "C5", "C7")
            etat.rafraichir(Regard(ouverte, "G"))
            assertEquals("C9" to listOf("C5"), grande() to rangee())
        }

    @Test
    fun uneSeuleChaineNeDonneAucuneRangee() =
        runBlocking {
            val liste = liste("Seule")
            etat.rafraichir(null)
            assertEquals("Seule" to emptyList<String>(), grande() to rangee())
            marquer(liste, "Seule", Genre.FAVORI)
            voir(liste, "Seule")
            etat.rafraichir(null)
            assertEquals("Seule" to emptyList<String>(), grande() to rangee())
        }

    @Test
    fun uneChaineRenommeeSeRetrouveEnUnSeulPassage() =
        runBlocking {
            val liste = liste("A", "B", "C", "D")
            voir(liste, "D", "C", "B", "A")
            etat.rafraichir(null)
            assertEquals("A" to listOf("B", "C", "D"), grande() to rangee())
            etat.viserChaine(1)

            // A change de nom, B d'adresse, D disparaît, et une homonyme de C arrive avant elle.
            fun chaine(
                nom: String,
                repere: String,
            ) = ChaineImportee(nom, "G", "m:|$nom", repere, "a:$repere")
            val neuves = listOf(chaine("A2", "rA"), chaine("C", "autre"), chaine("B", "neuf"), chaine("C", "rC"))
            donnees.importer(liste, neuves.asSequence()) { InfosListe() }
            etat.rafraichir(null)
            assertEquals("A2" to listOf("B", "C"), grande() to rangee())
            val homonyme = etat.chaines[1].regard
            assertEquals(3, homonyme.chaine.ordre)
            // La carte choisie est restée sur C.
            assertEquals("C", rangee()[etat.placeChaines.choisie])
            val vue = Vue(liste, null, Trace("m:|D", "rD"))
            assertEquals(mapOf(vue to null), donnees.retrouver(listOf(vue)))
        }

    @Test
    fun rienNeSortDUneChaineNiDUnFilmVerrouille() =
        runBlocking {
            val liste = liste("Secrète", "Libre", "Cachée")
            guide("Secrète", "Libre", "Cachée")
            donnees.films.ranger(liste, Sorte.FILM, mapOf("1" to "Interdits", "2" to "Permis"))
            val categories = donnees.films.categories(liste, Sorte.FILM)
            categories.forEachIndexed { rang, categorie ->
                val film = TitreImporte("f:$rang", "Film $rang", "mkv", affiche = "http://x.invalid/$rang.jpg")
                donnees.films.remplir(categorie.id, sequenceOf(film))
                val titre = donnees.films.page(categorie.id, 0, 1).single()
                donnees.positions.garder(titre.video(), 30 * MINUTE, HEURE, false)
            }
            voir(liste, "Secrète")
            etat.rafraichir(null)
            assertEquals("Secrète" to listOf("Libre", "Cachée"), grande() to rangee())
            val passe = etat.fiche!!.actuel!!
            assertEquals("Émission 2 de Secrète", passe.programme.titre)
            assertEquals(listOf("Film 1", "Film 0"), etat.films.map { it.nom })
            assertNotNull(titreDe(etat.films.last()))

            Parental(donnees).choisir("0042", null)
            marquer(liste, "Secrète", Genre.VERROU)
            marquer(liste, "Cachée", Genre.VERROU)
            donnees.verrouillerCategorie(categories.first().id)
            etat.rafraichir(null)
            assertEquals("" to listOf("Libre", ""), grande() to rangee())
            assertNull(etat.fiche!!.actuel ?: etat.fiche!!.suivant)
            assertEquals(listOf(true, false), etat.chaines.map { it.enCours != null })
            assertEquals(listOf("Film 1", ""), etat.films.map { it.nom })
            // Ni logo, ni affiche : rien n'est même demandé.
            val verrouillee = etat.vedette!!.chaine
            assertNull(donnees.details(verrouillee.id))
            assertNull(Logos(donnees).charger(verrouillee, grand = true))
            assertNull(donnees.positions.affiche(etat.films.last()))
            assertNull(Affiches(donnees).charger(etat.films.last()))
            assertEquals("", titreDe(etat.films.last())!!.nom)
        }

    @Test
    fun lesFavorisSuiventLesFilmsCommences() =
        runBlocking {
            val liste = liste("A")
            donnees.films.ranger(liste, Sorte.FILM, mapOf("1" to "Drames"))
            val drames = donnees.films.categories(liste, Sorte.FILM).single()
            val lus = (0..24).asSequence().map { TitreImporte("f:$it", "Film $it", "mkv") }
            donnees.films.remplir(drames.id, lus)
            val titres = donnees.films.page(drames.id, 0, 25)
            titres.take(3).forEach { donnees.favoris.poser(it) }
            donnees.positions.garder(titres[1].video(), 30 * MINUTE, HEURE, false)
            etat.rafraichir(null)
            // Commencé, il n'est pas une seconde fois parmi les favoris.
            assertEquals(listOf("Film 1") to listOf("Film 2", "Film 0"), etat.films.map { it.nom } to nomsFavoris())
            assertEquals("Film 1" to null, etat.film?.nom to etat.favori)
            etat.viserFilm(2)
            assertEquals(null to "Film 0", etat.film to etat.favori?.nom)

            // La carte choisie le reste, même déplacée ; un favori que l'on vient de commencer aussi.
            donnees.positions.garder(titres[4].video(), 30 * MINUTE, HEURE, false)
            etat.rafraichir(null)
            assertEquals("Film 0", etat.favori?.nom)
            donnees.positions.garder(titres[0].video(), 30 * MINUTE, HEURE, false)
            etat.rafraichir(null)
            assertEquals("Film 0" to listOf("Film 2"), etat.film?.nom to nomsFavoris())

            // Verrouillé, il garde sa place, sans son nom.
            Parental(donnees).choisir("0042", null)
            donnees.verrouillerCategorie(drames.id)
            etat.rafraichir(null)
            assertEquals(listOf("") to true, nomsFavoris() to etat.favoris.single().verrouille)

            // Vingt cartes au plus, les commencés d'abord.
            titres.drop(4).forEach { donnees.positions.garder(it.video(), 30 * MINUTE, HEURE, false) }
            etat.rafraichir(null)
            assertEquals(20 to 0, etat.films.size to etat.favoris.size)
        }

    private fun nomsFavoris() = etat.favoris.map { it.nom }

    @Test
    fun filmsEtSeriesNeSontRetiresQueSiLOnSaitQuIlNYEnAPas() =
        runBlocking {
            val films = donnees.films
            assertTrue(films.possibles())
            val une = liste("A")
            assertTrue(films.possibles())
            films.remplacerM3u(une, emptyList(), 0)
            assertFalse(films.possibles())
            // Un compte dont on n'a encore rien lu, puis seulement les films.
            val deux = liste("B")
            assertTrue(films.possibles())
            films.ranger(deux, Sorte.FILM, emptyMap())
            assertTrue(films.possibles())
            films.ranger(deux, Sorte.SERIE, emptyMap())
            assertFalse(films.possibles())
            films.ranger(deux, Sorte.SERIE, mapOf("1" to "Feuilletons"))
            assertTrue(films.possibles())
            donnees.activer(deux, false)
            assertFalse(films.possibles())
        }

    @Test
    fun cinquanteMilleChainesSeLisentEnUneSeconde() =
        runBlocking {
            val liste = donnees.ajouterListe("Grande", Acces.Fichier)
            val chaines =
                (0 until 50_000).asSequence().map {
                    ChaineImportee("C$it", "G${it / 67}", "m:|C$it", "r$it", "a", it, tvg = "t${it % 1_000}")
                }
            donnees.importer(liste, chaines) { InfosListe() }
            guide(*Array(1_000) { "t$it" })
            // Pire cas : aucune favorite, et vingt et une chaînes vues d'un bout à l'autre de la liste.
            val vues = (0..20).fold(Vues()) { lues, i -> lues.voir(Vue(liste, null, Trace("m:|C${i * 2_400}", "r"))) }
            donnees.regler(VUES, vues.enTexte())
            val premiere = duree { etat.rafraichir(null) }
            assertEquals("C48000", grande())
            assertEquals(20, etat.chaines.size)
            assertTrue(etat.chaines.all { it.enCours != null })
            val retour = duree { etat.rafraichir(etat.chaines.first().regard) }
            println("ZAPEA accueil, 50 000 chaînes : $premiere ms, puis $retour ms au retour")
            assertTrue("première lecture : $premiere ms", premiere <= 1_000)
            assertTrue("au retour : $retour ms", retour <= 500)
        }

    private suspend fun duree(action: suspend () -> Unit): Long {
        val debut = System.nanoTime()
        action()
        return (System.nanoTime() - debut) / 1_000_000
    }
}
