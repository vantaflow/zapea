package app.zapea.tv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.guide.repere
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.lecture.Vue
import app.zapea.coeur.lecture.Vues
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.tv.donnees.VUES
import app.zapea.tv.donnees.video
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.TimeZone

private const val MINUTE = 60_000L

/** Le premier écran : ce qu'il montre, ce qu'il ne fait jamais, et où va la sélection. */
@RunWith(AndroidJUnit4::class)
class EcranAccueilTest : EssaiGuide() {
    /** Assez d'attente avant un nouvel essai pour voir que l'accueil l'empêche. */
    override val rythme = Rythme(listOf(1_500, 1_500, 1_500), refusMs = 1_500)

    private fun derniereVue(
        liste: Long,
        nom: String,
    ) = runBlocking {
        val chaine = donnees.chaines(liste, 0, 99).first { it.nom == nom }
        donnees.regler(VUES, Vues(Vue(liste, null, chaine.trace)).enTexte())
    }

    /** Films de cette liste, tous à moitié vus ; le dernier est le plus récent. Rend leur catégorie. */
    private fun commencerFilms(
        liste: Long,
        vararg noms: String,
    ): Long =
        runBlocking {
            donnees.films.ranger(liste, Sorte.FILM, mapOf("1" to "Drames"))
            val categorie = donnees.films.categories(liste, Sorte.FILM).single()
            val titres = noms.mapIndexed { i, nom -> TitreImporte("f:$i", nom, "mkv") }
            donnees.films.remplir(categorie.id, titres.asSequence())
            donnees.films.page(categorie.id, 0, 99).forEach {
                donnees.positions.garder(it.video(), 30 * MINUTE, HEURE, false)
                delay(5)
            }
            categorie.id
        }

    private fun choisi(): String? {
        val noeud = regle.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()
        return noeud?.config?.getOrNull(SemanticsProperties.TestTag)
    }

    private fun attendreChoisi(nom: String) =
        try {
            regle.waitUntil(20_000) { choisi() == nom }
        } catch (e: Throwable) {
            throw AssertionError("attendu $nom, choisi ${choisi()}", e)
        }

    /** Tout ce qui est écrit ou dit à l'écran, même caché au lecteur d'écran. */
    private fun toutLu(): String {
        val tous = regle.onAllNodes(SemanticsMatcher("tout") { true }, useUnmergedTree = true)
        return tous.fetchSemanticsNodes().joinToString("\n") { noeud ->
            val textes = noeud.config.getOrNull(SemanticsProperties.Text)
            val dits = noeud.config.getOrNull(SemanticsProperties.ContentDescription)
            (textes.orEmpty().map { it.text } + dits.orEmpty()).joinToString()
        }
    }

    private fun textes(nom: String): List<String> =
        regle.onAllNodesWithTag(nom).fetchSemanticsNodes().map { noeud ->
            val lus = noeud.config.getOrNull(SemanticsProperties.Text)
            lus.orEmpty().joinToString { it.text }
        }

    private fun taper(code: String) = code.forEach { appuyer(KeyEvent.KEYCODE_0 + it.digitToInt()) }

    private fun attendreVerrou() = attendreTexte("message-lecture", phrase(R.string.lecture_verrou))

    @Test
    fun lAccueilMontreToutSansOuvrirDeVideo() {
        val liste = ajouter("Une", "A/Info/1/a", "B/Info/2/b/shift", "C/Sport/3")
        guide("a", "b")
        derniereVue(liste, "B")
        commencerFilms(liste, "Film 1", "Film 2")
        val durees =
            List(3) {
                val debut = SystemClock.elapsedRealtime()
                ouvrirAccueil()
                attendreTexte("vedette-titre", "Émission 2 de b")
                SystemClock.elapsedRealtime() - debut
            }
        println("ZAPEA accueil, ouvertures en ms : $durees")
        assertTrue("ouvertures en ms : $durees", durees.min() <= 1_000)

        attendreTexte("vedette-nom", "B")
        attendreTexte("vedette-etat", phrase(R.string.en_direct))
        attendreTexte("vedette-resume", "Un résumé inventé.")
        attendreTexte("vedette-reste", phrase(R.string.reste_minutes, 30))
        assertEquals(listOf("A, Émission 2 de a"), textes("carte-chaine-choisie"))
        assertEquals(listOf("C"), textes("carte-chaine"))
        assertEquals(listOf("Film 2"), textes("carte-film-choisie"))
        assertEquals(listOf("Film 1"), textes("carte-film"))
        // Une télé comme un petit écran montrent tout, sans défiler.
        listOf("regarder", "depuis-debut", "carte-chaine-choisie", "carte-film-choisie", "horloge").forEach {
            regle.onNodeWithTag(it).assertIsDisplayed()
        }
        regle.controlerLesNoms("accueil")
        regle.attendre("regarder").assertIsFocused()
        regle.verifierCadre()

        assertEquals(emptyList<String>(), lecteur.ouvertes)
        assertEquals(0, http.demandes)
    }

    private fun avancements(): List<Float> {
        val barre = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
        val barres = regle.onAllNodes(barre, useUnmergedTree = true).fetchSemanticsNodes()
        return barres.map { it.config[SemanticsProperties.ProgressBarRangeInfo].current }
    }

    private fun attendreHeure(instant: Long) {
        val heure = repere(instant, TimeZone.getDefault())
        val ecrite = hasText(heure) and hasAnyAncestor(hasTestTag("horloge"))
        try {
            regle.waitUntil(20_000) {
                val lues = regle.onAllNodes(ecrite, useUnmergedTree = true)
                lues.fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            throw AssertionError("$heure n'est pas affichée", e)
        }
    }

    /** L'accueil reste ouvert : à la minute suivante, tout ce qui dépend de l'heure avance sans aucune touche. */
    @Test
    fun lHeureLaBarreEtLeTempsRestantAvancentSeuls() {
        ajouter("Une", "A/Info/1/a", "B/Info/2/b")
        guide("a", "b")
        val instant = depart + HEURE / 4
        // L'écran relit l'heure à chaque minute : elle est toute proche.
        heureGuide = instant - 2_000
        ouvrirAccueil()
        attendreTexte("vedette-reste", phrase(R.string.reste_minutes, 46))
        attendreHeure(heureGuide)
        attendreTexte("carte-chaine-choisie", "Émission 2 de b")
        assertEquals(0.25f, avancements().single(), 0.01f)
        heureGuide = instant + HEURE / 2
        attendreTexte("vedette-reste", phrase(R.string.reste_minutes, 15))
        attendreHeure(heureGuide)
        assertEquals(0.75f, avancements().single(), 0.01f)
    }

    /** Une chaîne libre se voit derrière l'accueil ; [verrouiller] arrive pendant que l'on y est. */
    private fun verifierQueLImageDerriereSeFerme(verrouiller: (Long) -> Unit) {
        val liste = ajouter("Une", "Secrète/Info/1", "B/Nuit/2", "C/Info/3")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquerGroupe(liste, "Nuit", Genre.VERROU, true)
        }
        ouvrirAccueil()
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:Secrète")
        regle.attendre("video")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("regarder")
        assertTrue(lecteur.ouvert)
        verrouiller(liste)
        try {
            regle.waitUntil(20_000) { !lecteur.ouvert }
        } catch (e: Throwable) {
            throw AssertionError("la chaîne verrouillée est restée ouverte derrière l'accueil", e)
        }
        attendreTexte("vedette-titre", phrase(R.string.chaine_verrouillee))
        regle.waitUntil(20_000) { "Secrète" !in toutLu() }
        assertEquals(1, lecteur.ouvertes.size)
    }

    @Test
    fun unVerrouPoseSurLAccueilFermeLImageDerriere() =
        verifierQueLImageDerriereSeFerme { liste ->
            runBlocking { donnees.marquer(donnees.chaines(liste, 0, 1).single(), Genre.VERROU, true) }
        }

    @Test
    fun unVerrouVenuDUneMiseAJourFermeLImageDerriereLAccueil() =
        verifierQueLImageDerriereSeFerme { remplir(it, "Secrète/Nuit/1", "B/Nuit/2", "C/Info/3") }

    @Test
    fun lImageDejaOuverteResteSansSeRouvrir() {
        ajouter("Une", "A/Info/1", "B/Info/2")
        ouvrirAccueil()
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:A")
        regle.attendre("video")
        repeat(2) {
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.attendre("accueil")
            attendreChoisi("regarder")
            assertTrue(lecteur.ouvert)
            // L'image se voit derrière : aucun voile ne la cache, et son logo n'a plus à la remplacer.
            regle.onNodeWithTag("voile").assertDoesNotExist()
            appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
            regle.attendre("video")
        }
        // De la liste ouverte par-dessus la vidéo, puis par le menu, rien ne se rouvre non plus.
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        regle.attendre("chaines")
        regle.attendre("ouvrir-accueil").performClick()
        regle.attendre("accueil")
        assertEquals(listOf("a:A"), lecteur.ouvertes)
        assertEquals(0, lecteur.fermetures)
    }

    @Test
    fun depuisLeDebutRevoitLeProgrammeEnCours() {
        val liste = ajouter("Une", "A/Info/1/a/shift", "B/Info/2/b")
        guide("a", "b")
        derniereVue(liste, "A")
        ouvrirAccueil()
        attendreTexte("vedette-titre", "Émission 2 de a")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreChoisi("depuis-debut")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.waitUntil(20_000) { lecteur.ouvertes.lastOrNull()?.contains("?utc=${depart / 1_000}&") == true }
        attendreTexte("revue-titre", "Émission 2 de a")
        // Sur l'accueil, la relecture continue derrière et se dit.
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreTexte("vedette-etat", phrase(R.string.revoir_marque))
        attendreTexte("vedette-titre", "Émission 2 de a")
        regle.onNodeWithTag("depuis-debut").assertDoesNotExist()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("video")
        assertEquals(1, lecteur.ouvertes.size)

        // La chaîne voisine ne se revoit pas : le bouton n'existe pas.
        derniereVue(liste, "B")
        ouvrirAccueil()
        attendreTexte("vedette-titre", "Émission 2 de b")
        regle.onNodeWithTag("depuis-debut").assertDoesNotExist()
    }

    @Test
    fun sansGuideLeNomPrendLaPlaceDuProgramme() {
        ajouter("Une", "A/Info/1", "B/Info/2")
        ouvrirAccueil()
        attendreTexte("vedette-titre", "A")
        listOf("vedette-nom", "vedette-resume", "vedette-reste", "depuis-debut").forEach {
            regle.onNodeWithTag(it).assertDoesNotExist()
        }
        assertEquals(listOf("B"), textes("carte-chaine-choisie"))
    }

    @Test
    fun sansFilmNiReseauRienNeManque() {
        val liste = ajouter("Une", "A/Info/1", "B/Info/2")
        reseau.value = false
        ouvrirAccueil()
        attendreTexte("hors-ligne", phrase(R.string.hors_ligne))
        regle.onNodeWithTag("accueil-films").assertDoesNotExist()
        regle.onNodeWithTag("vedette-etat").assertDoesNotExist()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("accueil-chaines")
        // Plus bas, il n'y a rien : la sélection ne saute pas dans le menu.
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("accueil-chaines")

        // Une seule chaîne : la rangée part, et la sélection qui y était revient au bouton.
        remplir(liste, "A/Info/1")
        attendreChoisi("regarder")
        regle.onNodeWithTag("accueil-chaines").assertDoesNotExist()
    }

    @Test
    fun sansListeLAccueilProposeDAjouter() {
        ouvrirAccueil()
        attendreTexte("aucune-liste", phrase(R.string.aucune_liste))
        attendreChoisi("ajouter")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("type-M3U")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("ajouter")

        // Une liste arrive pendant que l'accueil est affiché.
        val liste = ajouter("Une", "A/Info/1", "B/Info/2")
        attendreTexte("vedette-titre", "A")
        attendreChoisi("regarder")
        runBlocking { donnees.activer(liste, false) }
        attendreTexte("listes-desactivees", phrase(R.string.listes_desactivees))
        attendreChoisi("vos-listes")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("liste-$liste")
    }

    @Test
    fun verrouilleRienNeSeVoitEtLeCodeEstDemande() {
        val liste = ajouter("Une", "Secrète/Info/1/a", "Libre/Info/2/b", "Cachée/Info/3/a")
        guide("a", "b")
        derniereVue(liste, "Secrète")
        val categorie = commencerFilms(liste, "Interdit")
        ouvrirAccueil()
        attendreTexte("vedette-titre", "Émission 2 de a")
        runBlocking {
            services.parental.choisir("0042", null)
            val chaines = donnees.chaines(liste, 0, 9)
            chaines.filter { it.nom != "Libre" }.forEach { donnees.marquer(it, Genre.VERROU, true) }
            donnees.verrouillerCategorie(categorie)
        }
        // Le verrou se pose pendant que l'accueil est affiché.
        attendreTexte("vedette-titre", phrase(R.string.chaine_verrouillee))
        regle.waitUntil(20_000) { textes("carte-film-choisie") == listOf(phrase(R.string.titre_verrouille)) }
        regle.waitUntil(20_000) { textes("carte-chaine") == listOf(phrase(R.string.chaine_verrouillee)) }
        assertEquals(listOf("Libre, Émission 2 de b"), textes("carte-chaine-choisie"))
        val lu = toutLu()
        listOf("Secrète", "Cachée", "Interdit", "de a", "Un résumé").forEach { assertFalse("$it dans $lu", it in lu) }
        regle.onNodeWithTag("depuis-debut").assertDoesNotExist()

        // Le film, puis la chaîne : le code, et rien avant.
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN, fois = 2)
        attendreChoisi("accueil-films")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1")
        assertFalse("Interdit" in toutLu())
        taper("0042")
        // Une liste en fichier n'a pas de vidéo à ouvrir pour ce film : l'écran le dit, puis rend sa fiche.
        regle.attendre("film-reessayer")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreTexte("film-nom", "Interdit")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("accueil-films")

        appuyer(KeyEvent.KEYCODE_DPAD_UP, fois = 2)
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreVerrou()
        assertEquals(emptyList<String>(), lecteur.ouvertes)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1")
        taper("0042")
        attendreOuverte("a:Secrète")
    }

    @Test
    fun uneChaineOuverteAvecLeCodeSeFermeEnRevenantALAccueil() {
        val liste = ajouter("Une", "Secrète/Info/1", "Libre/Info/2")
        runBlocking {
            services.parental.choisir("0042", null)
            donnees.marquer(donnees.chaines(liste, 0, 1).single(), Genre.VERROU, true)
        }
        ouvrirAccueil()
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreVerrou()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("code-1")
        taper("0042")
        attendreOuverte("a:Secrète")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreTexte("vedette-titre", phrase(R.string.chaine_verrouillee))
        assertFalse(lecteur.ouvert)
        assertFalse("Secrète" in toutLu())
        // Le code ne vaut plus : il est redemandé.
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreVerrou()
        assertEquals(1, lecteur.ouvertes.size)
    }

    @Test
    fun aucunEssaiNePartDeLAccueil() {
        ajouter("Une", "A/Info/1", "B/Info/2")
        ouvrirAccueil()
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:A")
        regle.attendre("video")
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("accueil")
        regle.runOnUiThread { lecteur.emettre(Constat(panne = Panne.RESEAU)) }
        regle.waitForIdle()
        Thread.sleep(2_500)
        regle.waitForIdle()
        assertEquals(listOf("a:A"), lecteur.ouvertes)
        assertFalse(lecteur.ouvert)
        // La chaîne reste en grand, sans son image : la regarder la rouvre.
        attendreTexte("vedette-titre", "A")
        regle.attendre("regarder").performClick()
        regle.waitUntil(20_000) { lecteur.ouvertes.size == 2 }
    }

    @Test
    fun laSelectionSeRetrouve() {
        val liste = ajouter("Une", "A/Info/1", "B/Info/2", "C/Info/3", "D/Info/4")
        commencerFilms(liste, "Film 1", "Film 2", "Film 3")
        ouvrirAccueil()
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("accueil-chaines")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreTexte("accueil-chaines", "C")

        // Actions de la carte : la touche maintenue n'en choisit aucune, et Retour rend la carte.
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("action-favori").assertIsFocused()
        assertEquals(emptyList<String>(), lecteur.ouvertes)
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("accueil-chaines")
        attendreTexte("accueil-chaines", "C")

        // Une mise à jour change les places, pas la carte choisie.
        remplir(liste, "A/Info/1", "D/Info/4", "Z/Info/5", "C/Info/3")
        // Devant elle sur une télé ; sur un petit écran, elle est seule à se voir.
        val autres = listOf(listOf("D", "Z"), emptyList())
        regle.waitUntil(20_000) { textes("carte-chaine") in autres }
        attendreTexte("accueil-chaines", "C")

        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("accueil-films")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreTexte("accueil-films", "Film 2")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("film-reessayer")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreTexte("film-nom", "Film 2")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("accueil-films")
        attendreTexte("accueil-films", "Film 2")

        appuyer(KeyEvent.KEYCODE_DPAD_UP, fois = 2)
        attendreChoisi("regarder")
        // Une carte lance sa chaîne ; au retour, elle est en grand.
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuverte("a:D")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreTexte("vedette-titre", "D")
        attendreChoisi("regarder")
    }

    /** Sa position reste, avec son nom, mais il n'y a plus rien à ouvrir : l'écran des films le dit. */
    @Test
    fun unFilmDontLaCategorieEstPartieLeDit() {
        val liste = ajouter("Une", "A/Info/1", "B/Info/2")
        commencerFilms(liste, "Film 1")
        runBlocking { donnees.films.ranger(liste, Sorte.FILM, mapOf("9" to "Neuve")) }
        ouvrirAccueil()
        attendreChoisi("regarder")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN, fois = 2)
        attendreTexte("accueil-films", "Film 1")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreTexte("film-absent", phrase(R.string.film_absent))
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("accueil-films")
    }

    @Test
    fun laSourisSuffit() {
        val liste = ajouter("Une", "A/Info/1", "B/Info/2")
        commencerFilms(liste, "Film 1")
        ouvrirAccueil()
        regle.souris("carte-film-choisie")
        regle.attendre("film-reessayer")
        regle.souris("fermer")
        attendreTexte("film-nom", "Film 1")
        regle.souris("fermer")
        regle.attendre("accueil")
        regle.souris("carte-chaine-choisie")
        attendreOuverte("a:B")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreTexte("vedette-titre", "B")
        regle.souris("regarder")
        regle.attendre("video")
        assertEquals(1, lecteur.ouvertes.size)
    }

    /** Même règle que pour les films : deux déplacements sur quarante, au plus, dépassent 0,2 seconde. */
    @Test
    fun quaranteDeplacementsTiennentEnDeuxDixiemes() {
        ajouter("Une", *Array(30) { "C$it/Info/$it/c$it" })
        guide(*Array(30) { "c$it" })
        ouvrirAccueil()
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("accueil-chaines")
        val clavier = InstrumentationRegistry.getInstrumentation()
        val durees =
            (0 until 44).map {
                val debut = System.nanoTime()
                clavier.sendKeyDownUpSync(if (it % 4 == 3) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT)
                regle.waitForIdle()
                (System.nanoTime() - debut) / 1_000_000
            }
        // Les premiers préparent le code et les dessins.
        val mesurees = durees.drop(4)
        println("ZAPEA accueil, déplacements les plus longs : ${mesurees.sortedDescending().take(5)} ms")
        assertTrue("${mesurees.sortedDescending().take(5)} ms", mesurees.count { it > 200 } <= 2)
        regle.onNodeWithTag("carte-chaine-choisie").assertTextContains("C", substring = true)
    }
}
