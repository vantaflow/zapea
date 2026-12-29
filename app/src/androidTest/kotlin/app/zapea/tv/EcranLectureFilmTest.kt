package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.video
import app.zapea.tv.ecrans.ModeFilms
import app.zapea.tv.ecrans.PorteFilms
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Un film, de sa fiche ou de l'accueil jusqu'à l'écran, et retour. */
@RunWith(AndroidJUnit4::class)
class EcranLectureFilmTest : EssaiLecture() {
    /** Assez d'attente entre deux essais pour voir que l'ouverture d'un film les arrête. */
    override val rythme = Rythme(listOf(1_500, 1_500, 1_500), refusMs = 1_500)

    @Test
    fun leFilmReprendOuIlEtait() {
        val film = charger(compte())
        garder(film.video(), 42)
        ouvrirFiche()
        attendreDit("film-lire", reprendreA(42))
        regle.controlerLesNoms("fiche d'un film commencé")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        assertEquals(listOf(42 * MINUTE), lecteur.departs)
        assertTrue("${lecteur.ouvertes}", "/movie/moi/code/1." in lecteur.ouvertes.single())
        attendreDit("film-titre", "Film 1")
        attendreDit("film-position", "42:00")
        attendreDit("film-duree", "1:30:00")

        // Retour : la connexion se ferme, et la fiche dit déjà le nouvel endroit.
        avancerA(50)
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreDit("film-lire", reprendreA(50))
        assertFalse(lecteur.ouvert)

        // Comme après un redémarrage : aucun état d'écran n'est gardé.
        ouvrirFiche()
        attendreDit("film-lire", reprendreA(50))
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(2)
        assertEquals(50 * MINUTE, lecteur.departs.last())
    }

    @Test
    fun depuisLeDebutPartDuDebutEtUnFilmVuLeDit() {
        val film = charger(compte())
        garder(film.video(), 42)
        ouvrirFiche()
        attendreDit("film-lire", reprendreA(42))
        // À côté sur une télé, dessous sur un petit écran.
        regle.versLa("film-debut") { appuyer(it) }
        attendreChoisi("film-debut")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        assertEquals(listOf(0L), lecteur.departs)

        // Vu à 95 % : il se regarde de nouveau, sans rien à reprendre.
        avancerA(86)
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreDit("film-lire", phrase(R.string.regarder))
        attendreChoisi("film-lire")
        attendreDit("film-infos", phrase(R.string.vu))
        regle.onNodeWithTag("film-debut").assertDoesNotExist()

        // Au bout, un film revient à sa fiche.
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(2)
        avancerA(90, fin = true)
        attendreDit("film-nom", "Film 1")
        assertFalse(lecteur.ouvert)
    }

    @Test
    fun pauseAvanceEtBarre() {
        compte()
        ouvrirFiche()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        attendreChoisi("video")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT, fois = 3)
        attendreDit("film-position", "0:30")
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        attendreDit("film-position", "0:20")
        regle.waitUntil(5_000) { lecteur.constat().positionMs == 20_000L }

        // Une touche met en pause et montre où l'on en est ; la même fait repartir.
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("film-en-pause", phrase(R.string.en_pause))
        assertTrue(lecteur.enPause)
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreAbsent("film-en-pause")
        assertFalse(lecteur.enPause)

        // Bas ouvre les boutons, sur la pause ; Retour les range sans quitter le film.
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("film-pause")
        regle.controlerLesNoms("bandeau d'un film")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("video")
        assertTrue(lecteur.ouvert)

        commander("film-avancer")
        regle.waitUntil(5_000) { lecteur.constat().positionMs == 30_000L }
        commander("film-reculer")
        regle.waitUntil(5_000) { lecteur.constat().positionMs == 20_000L }
        // Au milieu de la barre : le milieu du film, à la largeur d'un doigt près.
        regle.attendre("video").performClick()
        regle.souris("barre")
        regle.waitUntil(5_000) { lecteur.constat().positionMs in 43 * MINUTE..47 * MINUTE }
        commander("reglages")
        regle.attendre("son-et-image")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("video")
        attendreOuvertures(1)
    }

    /** OK maintenu ouvre les boutons, et n'en choisit aucun. */
    @Test
    fun okMaintenuOuvreLesBoutonsSansMettreEnPause() {
        compte()
        ouvrirFiche()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        attendreChoisi("video")
        appuyerLong(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreChoisi("film-pause")
        assertFalse(lecteur.enPause)
    }

    @Test
    fun lAccueilReprendDirectementSansRienDemander() {
        val film = charger(compte())
        garder(film.video(), 42)
        vus.clear()
        reprendreDepuisLAccueil()
        attendreOuvertures(1)
        assertEquals(listOf(42 * MINUTE), lecteur.departs)
        assertTrue("$vus", vus.isEmpty())
        // Le réseau change pendant le film : ni catégorie ni fiche n'est demandée pour autant.
        regle.attendre("video")
        reseau.value = false
        regle.waitForIdle()
        reseau.value = true
        Thread.sleep(1_500)
        regle.waitForIdle()
        assertTrue("$vus", vus.isEmpty())
        attendreOuvertures(1)

        // La fiche d'abord, puis l'accueil d'où il est parti.
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreDit("film-nom", "Film 1")
        assertFalse(lecteur.ouvert)
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("accueil")
    }

    @Test
    fun unFilmVerrouilleDemandeLeCodePuisLOublie() {
        val liste = compte()
        val film = charger(liste)
        garder(film.video(), 42)
        choisirLeCode()
        verrouiller(liste, "Drames")
        reprendreDepuisLAccueil()
        attendreChoisi("code-1")
        assertFalse("Film 1" in toutLu())
        assertEquals(emptyList<String>(), lecteur.ouvertes)
        taper("0042")
        attendreOuvertures(1)
        assertEquals(listOf(42 * MINUTE), lecteur.departs)
        attendreDit("film-titre", "Film 1")

        // Une autre application passe devant : au retour, ni image, ni nom, et le code est redemandé.
        val scenario = regle.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse(lecteur.ouvert)
        scenario.moveToState(Lifecycle.State.RESUMED)
        regle.attendre("accueil")
        assertFalse("Film 1" in toutLu())
        reprendreDepuisLAccueil()
        regle.attendre("code-1")
        attendreOuvertures(1)
    }

    /** L'accueil cachait ce film par une règle plus stricte que sa catégorie : le code reste demandé. */
    @Test
    fun leCodeDUnePositionVerrouilleeEstDemandeMemeSiLeTitreEstLibre() {
        val film = charger(compte())
        garder(film.video(), 42)
        val accord = choisirLeCode()
        runBlocking {
            val commence = donnees.positions.commences(1).single()
            val porte = PorteFilms(donnees.films)
            porte.ouvrir(film, verrouille = true, commence = commence)
            assertEquals(listOf(ModeFilms.CODE, null), listOf(porte.mode, porte.demande))
            porte.autoriser(porte.titre!!, accord)
            val demande = porte.demande!!
            assertEquals(listOf(ModeFilms.LECTURE, accord), listOf(porte.mode, demande.accord))
            assertEquals(42 * MINUTE, demande.departMs)
            // La quitter ramène à sa fiche ; fermer la fiche oublie tout, accord compris.
            porte.quitterLaVideo()
            assertEquals(listOf(ModeFilms.FICHE, null), listOf(porte.mode, porte.demande))
            porte.revenir()
            assertEquals(listOf(ModeFilms.GRILLE, null, null), listOf(porte.mode, porte.titre, porte.accord))
        }
    }

    /**
     * Commencé dans une catégorie verrouillée, puis rangé ailleurs par le fournisseur : libre dans la grille, il ne se
     * lit qu'avec le code. Donné une fois, il vaut tant que la fiche reste ouverte, et pas au-delà.
     */
    @Test
    fun leCodeDonnePourUnFilmVautLeTempsDeSaFiche() {
        val liste = compte()
        garder(charger(liste).video(), 42)
        choisirLeCode()
        verrouiller(liste, "Drames")
        appels[DRAMES] = { texte(films(2..3)) }
        appels["get_vod_streams&category_id=6"] = { texte(films(1..1)) }
        runBlocking {
            listOf("Drames", "Comédies").forEach { nom ->
                services.films.ouvrir(categorie(liste, nom).id, forcer = true).join()
            }
        }
        ouvrirFilms()
        attendreGrille(phrase(R.string.groupe_verrouille, "Drames (2)"))
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreGrille("Comédies (1)")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film 1")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreChoisi("film-lire")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreChoisi("code-1")
        // Rien ne s'est ouvert, et l'écran ne dit plus de quel film il s'agit.
        regle.attendre("voile-film")
        assertFalse("Film 1" in toutLu())
        assertEquals(emptyList<String>(), lecteur.ouvertes)
        taper("0042")
        attendreOuvertures(1)
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("film-lire")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(2)

        // La fiche fermée, il est redemandé.
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreChoisi("film-lire")
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreGrille("Film 1")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreChoisi("film-lire")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreChoisi("code-1")
        taper("0042")
        attendreOuvertures(3)

        // Une autre application passe devant : ni le film, ni la fiche ouverte avec le code ne sont là au retour.
        derriere(pendant = 0)
        attendreGrille("Film 1")
        regle.onNodeWithTag("ecran-fiche").assertDoesNotExist()
    }

    @Test
    fun unVerrouPosePendantLeFilmLArrete() {
        val liste = compte()
        choisirLeCode()
        ouvrirFiche()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        verrouiller(liste, "Drames")
        attendreGrille(phrase(R.string.titre_verrouille))
        assertFalse(lecteur.ouvert)
        assertFalse("Film 1" in toutLu())
    }

    /** Liste M3U d'un film libre et d'un groupe verrouillé, « Nuit », où [ranger] le fait passer. Rend cette liste. */
    private fun listeAvecNuit(): Long {
        ranger("Drames")
        choisirLeCode()
        return runBlocking {
            importateur.ajouter("Liste", Acces.M3u("http://localhost:${http.port}/liste"))
            val liste = donnees.listes().single().id
            donnees.marquerGroupe(liste, "Nuit", Genre.VERROU, true)
            liste
        }
    }

    private fun ranger(groupe: String) {
        val film = "#EXTINF:-1 group-title=\"$groupe\",Film A\nhttp://x.invalid/movie/moi/code/1.mkv\n"
        val autre = "#EXTINF:-1 group-title=\"Nuit\",Film B\nhttp://x.invalid/movie/moi/code/2.mkv\n"
        reponses["/liste"] = { texte("#EXTM3U\n#EXTINF:-1,Une\nhttp://x.invalid/1\n$film$autre") }
    }

    /** Le fournisseur range le film ailleurs pendant qu'il se regarde, ou que sa fiche est ouverte. */
    @Test
    fun uneMiseAJourQuiVerrouilleLeTitreFermeSaFiche() {
        val liste = ouvrirLaFicheDeFilmA()
        verrouillerParUneMiseAJour(liste)
        assertTrue(lecteur.ouvertes.isEmpty())
    }

    @Test
    fun uneMiseAJourQuiVerrouilleLeTitreFermeSaLecture() {
        val liste = ouvrirLaFicheDeFilmA()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        // Une mise à jour qui ne change rien pour lui ne le coupe pas.
        runBlocking { importateur.importer(liste) }
        regle.waitForIdle()
        assertTrue(lecteur.ouvert)
        verrouillerParUneMiseAJour(liste)
        assertEquals(1, lecteur.ouvertes.size)
    }

    private fun ouvrirLaFicheDeFilmA(): Long {
        val liste = listeAvecNuit()
        ouvrirFilms()
        attendreGrille("Drames (1)")
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        attendreGrille("Film A")
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreChoisi("film-lire")
        return liste
    }

    /** Un titre passé une fois sous un verrou le garde : chaque essai part donc d'une liste neuve. */
    private fun verrouillerParUneMiseAJour(liste: Long) {
        ranger("Nuit")
        runBlocking { importateur.importer(liste) }
        regle.attendre("grille-films")
        assertFalse(lecteur.ouvert)
        regle.waitUntil(20_000) { "Film A" !in toutLu() }
    }

    @Test
    fun auRetourDUneAutreApplicationRienNeRepart() {
        compte()
        ouvrirFiche()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        avancerA(50)
        val scenario = regle.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse(lecteur.ouvert)
        scenario.moveToState(Lifecycle.State.RESUMED)
        attendreDit("film-lire", reprendreA(50))
        attendreChoisi("film-lire")
        Thread.sleep(1_000)
        attendreOuvertures(1)

        // Fermée par Android pendant un film : ce qu'il rend ne dit ni le film, ni l'endroit.
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(2)
        revenirApresFermetureParAndroid()
        attendreGrille("Drames (3)")
        assertFalse(lecteur.ouvert)
        attendreOuvertures(2)
    }

    /** « Regarder » attend la fiche ; elle est coupée derrière une autre application, et ne doit pas lancer le film. */
    @Test
    fun uneFicheLenteNeLancePasLeFilmDerriereUneAutreApplication() {
        appels["get_vod_info&vod_id=1"] = { ReponseEssai(corps = Lent()) }
        compte()
        ouvrirFiche()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        derriere(pendant = 4_000)
        attendreDit("film-nom", "Film 1")
    }

    @Test
    fun unePanneDitSaCauseEtGardeLaPlace() {
        val film = charger(compte())
        garder(film.video(), 42)
        lecteur.panne = { Panne.FORMAT }
        ouvrirFiche()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("message-film", phrase(R.string.lecture_format))
        attendreDit("message-film", phrase(R.string.place_gardee, "42:00"))
        attendreChoisi("film-reessayer")
        regle.controlerLesNoms("panne d'un film")

        // Le serveur ne répond plus : trois essais, puis la cause. Il revient : le film repart où il en était.
        lecteur.panne = { Panne.RESEAU }
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreDit("message-film", phrase(R.string.film_muet))
        lecteur.panne = { null }
        attendreChoisi("film-reessayer")
        val avant = lecteur.ouvertes.size
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(avant + 1)
        assertEquals(42 * MINUTE, lecteur.departs.last())
        attendreChoisi("video")

        // Coupé en route, puis fermé : la fiche propose encore le bon endroit.
        avancerA(50)
        lecteur.panne = { Panne.FORMAT }
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreDit("film-lire", reprendreA(50))
        regle.attendre("film-lire").performClick()
        attendreDit("message-film", phrase(R.string.place_gardee, "50:00"))
        regle.souris("fermer")
        attendreDit("film-lire", reprendreA(50))
        assertFalse(lecteur.ouvert)
    }

    @Test
    fun unServeurSansSautsLeDitUneFoisEtNePerdPasLaPlace() {
        val film = charger(compte())
        garder(film.video(), 42)
        lecteur.deplacable = false
        ouvrirFiche()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(1)
        attendreDit("film-sans-sauts", phrase(R.string.film_sans_sauts))
        attendreAbsent("film-sans-sauts")
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        attendreChoisi("film-pause")
        listOf("film-reculer", "film-avancer", "film-sans-sauts").forEach {
            regle.onNodeWithTag(it).assertDoesNotExist()
        }
        assertTrue(phrase(R.string.sans_sauts) in toutLu())
        appuyer(KeyEvent.KEYCODE_BACK)
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        Thread.sleep(700)
        assertEquals(0L, lecteur.constat().positionMs)
        avancerA(2)
        appuyer(KeyEvent.KEYCODE_BACK)
        attendreDit("film-lire", reprendreA(42))
    }

    /** GAR-2 : la chaîne attend son prochain essai, sans connexion ouverte, quand le film est choisi. */
    @Test
    fun uneChaineEntreDeuxEssaisNeRevientPasPendantLeFilm() {
        charger(compte())
        lecteur.panne = { if ("/movie/" in it) null else Panne.RESEAU }
        ouvrirAccueil()
        regle.attendre("regarder").performClick()
        regle.waitUntil(20_000) { lecteur.ouvertes.isNotEmpty() }
        // Par le menu, comme une personne : les écrans ne sont pas reconstruits.
        attendreChoisi("video")
        appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
        regle.attendre("chaines")
        regle.attendre("films").performClick()
        ouvrirPremierFilm()
        val avant = lecteur.ouvertes.size
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        attendreOuvertures(avant + 1)
        Thread.sleep(3_500)
        attendreOuvertures(avant + 1)
        assertTrue("/movie/" in lecteur.ouvertes.last())
        assertTrue(lecteur.ouvert)
    }

    /** Comme la place rendue par une catégorie ouverte il y a longtemps : ses titres partent, elle reste. */
    private fun purger(categorie: Long) {
        val vide = "titres = 0, complete = 0, importee = NULL, tentative = NULL, echec = NULL"
        executer("UPDATE categorie SET generation = generation + 1, $vide WHERE id = $categorie")
        executer("DELETE FROM titre WHERE categorie = $categorie")
    }

    /** Le catalogue a été vidé : la catégorie est redemandée, elle seule, puis le film part. */
    @Test
    fun unFilmDontLeCatalogueEstPartiEstRetrouve() {
        val liste = compte()
        val film = charger(liste)
        garder(film.video(), 42)
        purger(categorie(liste, "Drames").id)
        vus.clear()
        reprendreDepuisLAccueil()
        attendreOuvertures(1)
        assertEquals(listOf(42 * MINUTE), lecteur.departs)
        assertEquals(listOf(DRAMES), vus.toList())

        // Retiré par le fournisseur entre-temps : c'est dit, et rien ne s'ouvre.
        appels[DRAMES] = { texte(films(2..3)) }
        purger(categorie(liste, "Drames").id)
        reprendreDepuisLAccueil()
        attendreDit("film-absent", phrase(R.string.film_absent))
        attendreOuvertures(1)
    }
}
