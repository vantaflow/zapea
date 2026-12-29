package app.zapea.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.essai.heure
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.video
import app.zapea.tv.ecrans.Principal
import app.zapea.tv.essai.ReponseEssai
import app.zapea.tv.essai.ServeurEssai
import app.zapea.tv.listes.Bilan
import app.zapea.tv.listes.BilanFiche
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Photographie la vraie application, sur un abonnement, des chaînes et des films inventés. */
@RunWith(AndroidJUnit4::class)
class CapturesTest {
    @get:Rule
    val regle = createAndroidComposeRule<MainActivity>()

    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val contexte: Context = instrument.targetContext
    private val dossier = File(contexte.filesDir, "captures")
    private val services get() = (contexte.applicationContext as Zapea).services
    private val longue by lazy { instrument.context.assets.open("captures/fond.ts").use { it.readBytes() } }
    private val courte by lazy { contexte.assets.open("essais/aac.ts").use { it.readBytes() } }

    @Volatile
    private var enCourt = false

    /** Plus aucune chaîne ne répond, ni aucun film. */
    @Volatile
    private var coupees = false

    /** Les films sont servis d'un bloc, avec leur taille, mais sans que l'on puisse y avancer. */
    @Volatile
    private var sansSauts = false

    /** Le catalogue se fait attendre : le temps d'une photo pendant que la recherche se prépare. */
    @Volatile
    private var lentes = false
    private val vues = StringBuffer()
    private val serveur = ServeurEssai({ null }, dynamique = ::repondre)
    private val base get() = "http://localhost:${serveur.port}"

    /** Celui-ci accepte les sauts. */
    private val videos = ServeurEssai({ longue }, dureeMaxMs = 300_000)

    private val groupes = listOf("Généralistes", "Cinéma", "Sport", "Enfants", "Découverte", "Musique")
    private val chaines =
        listOf(
            "Horizon 1" to 0, "Horizon Info" to 0, "Boréale" to 0, "Vieux Phare" to 0, "Galerie Douce" to 0,
            "Lumière Ciné" to 1, "Minuit Ciné" to 1, "Stade Vert" to 2, "Petit Lutin" to 3,
            "Terre et Mer" to 4, "Cuisine du Coin" to 4, "Mélodie Bleue" to 5,
        )
    private val programmes =
        listOf(
            "Le journal du soir" to 35, "Horizons lointains" to 55, "La météo des îles" to 10,
            "Les Marées blanches" to 105, "Cuisine de saison" to 50, "Le grand quiz" to 40,
            "Sur la route du nord" to 60, "Concert au jardin" to 80, "Contes du soir" to 25,
            "Le match de la semaine" to 110, "Au fil du fleuve" to 45,
        )

    /** Ce qui passe sur la première chaîne, commencé il y a 55 minutes sur 105 : comme sur la maquette. */
    private val enGrand = "Les Marées blanches"
    private val resumes =
        mapOf(enGrand to "Une gardienne de phare, un village coupé du monde et une marée qui ne redescend pas.")
    private val rayons = listOf("Drames", "Comédies", "Aventure", "Animation", "Documentaires", "Policiers")
    private val films =
        listOf(
            "Le Phare de novembre", "Trois jours à Valmer", "La Dernière Comète", "Un thé avec le renard",
            "Les Marées blanches", "Rue des Tanneurs", "L’Horloger du Nord", "Sous la neige, la mer",
            "La Cabane aux étoiles", "Route 12", "Le Jardin de Rose", "Bons baisers du lac",
            "Capitaine Bise", "Le Dernier Tramway", "Une valise bleue", "Les Oiseaux d’avril",
        )
    private val series =
        listOf("Les Gardiens du lac", "Quai 9", "Famille Brugnon", "Station Boréale", "Les Cousins", "Nuit de garde")

    @Test
    fun photographier() {
        dossier.mkdirs()
        runBlocking { services.donnees.regler("langue", "fr") }
        regle.activityRule.scenario.recreate()
        etape("01-bienvenue") { regle.attendre("compris") }
        etape("02-ajouter-une-liste") {
            regle.cliquer("compris")
            regle.attendre("telephone")
        }
        etape("03-avec-mon-telephone") {
            regle.cliquer("telephone")
            regle.attendre("qr")
        }
        revenirA("accueil")
        etape("14-accueil-sans-liste") { regle.attendre("aucune-liste") }
        val liste = remplir()
        photographierLAccueil()
        photographierLesChaines()
        revenirA("accueil")
        photographierLeGuide()
        revenirA("accueil")
        etape("07-recherche", attente = 2_500) {
            regle.attendre("chercher").performClick()
            regle.attendre("recherche").performClick()
            regle.attendre("recherche-saisie").performTextInput("hori")
            regle.attendre("trouvee-0")
        }
        etape("07b-recherche", attente = 1_500) { appuyer(KeyEvent.KEYCODE_BACK) }
        revenirA("accueil")
        photographierLaPreparation()
        revenirA("accueil")
        etape("08-films", attente = 6_000) {
            regle.attendre("films").performClick()
            regle.attendre("titre-choisi")
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        etape("08b-films-categories") {
            appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
            regle.attendre("ligne-options")
        }
        etape("08c-films-onglet") {
            appuyer(KeyEvent.KEYCODE_DPAD_UP)
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        etape("09-fiche-film", attente = 3_000) {
            appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
            regle.attendre("film-resume")
        }
        photographierUnFilm()
        photographierLesFavoris(liste)
        revenirA("grille-films")
        etape("10-series", attente = 5_000) {
            regle.cliquer("sorte-series")
            regle.attendre("titre-choisi")
        }
        etape("11-saisons", attente = 3_000) {
            commencerSerie(liste)
            regle.attendre("titre-choisi").performClick()
            regle.attendre("saisons")
        }
        etape("11b-episodes") { appuyer(KeyEvent.KEYCODE_DPAD_DOWN) }
        etape("11c-episode-suivant", attente = 2_000) {
            regle.attendre("episode-choisi").performClick()
            attendreLeFilm()
            // Une minute de vraie lecture : sans elle, la suite ne partirait pas seule.
            patienter(62_000)
            repeat(2) { appuyer(KeyEvent.KEYCODE_DPAD_RIGHT) }
            regle.waitUntil(40_000) { regle.onAllNodesPresent("suite") }
        }
        revenirA("accueil")
        photographierLesReglages(liste)
        revenirA("accueil")
        etape("17c-accueil-vos-films", attente = 3_000) {
            versLeContenu()
            repeat(2) { appuyer(KeyEvent.KEYCODE_DPAD_DOWN) }
            // Les films commencés d'abord, puis les favoris.
            repeat(7) { appuyer(KeyEvent.KEYCODE_DPAD_RIGHT) }
        }
        photographierUneRestauration()
        revenirA("accueil")
        runBlocking {
            services.parental.choisir("0042", null)
            val rayon = services.donnees.films.categories(liste, Sorte.FILM).first()
            assertTrue(services.donnees.verrouillerCategorie(rayon.id))
        }
        etape("13-categorie-verrouillee", attente = 4_000) {
            regle.attendre("films").performClick()
            regle.attendre("titre-choisi")
        }
        etape("13b-panneau-categorie") {
            appuyer(KeyEvent.KEYCODE_MENU)
            regle.attendre("actions-categorie")
        }
        etape("13c-code-d-un-film") {
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.attendre("titre-choisi").performClick()
            regle.attendre("code-1")
        }
        revenirA("accueil")
        etape("13d-recherche-avec-un-code") {
            // Un titre du rayon verrouillé : la réponse est la même que pour un titre qui n'existe pas.
            chercher("horloger")
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.attendre("recherche-verrous")
        }
        revenirA("accueil")
        photographierCeQuiManque(liste)
        serveur.close()
        videos.close()
        File(dossier, "zz-journal-zapea.txt").writeText(services.journal() + "\n---\n" + vues)
    }

    private fun chercher(texte: String) {
        regle.attendre("chercher").performClick()
        regle.attendre("recherche").performClick()
        regle.attendre("recherche-saisie").performTextInput(texte)
    }

    /** Trois colonnes et la limite dite, puis tout le catalogue préparé, une vidéo ouverte au milieu. */
    private fun photographierLaPreparation() {
        etape("07c-recherche-films", attente = 2_500) {
            chercher("co")
            regle.attendre("titre-0")
            appuyer(KeyEvent.KEYCODE_BACK)
        }
        etape("07d-preparer") {
            regle.versLa("index-preparer") { appuyer(it) }
            appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
            regle.attendre("index-commencer")
        }
        lentes = true
        etape("07e-preparation-en-cours", attente = 4_000) {
            appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
            regle.attendre("index-arreter")
        }
        revenirA("accueil")
        etape("07f-preparation-en-pause", attente = 2_500) {
            regle.attendre("ouvrir-chaines").performClick()
            regle.attendre("chaine-choisi").performClick()
            regle.waitUntil(30_000) { !regle.onAllNodesPresent("voile") }
            appuyer(KeyEvent.KEYCODE_SEARCH)
            regle.attendre("index-arreter")
        }
        lentes = false
        revenirA("accueil")
        // Un autre écran ferme la vidéo : la préparation reprend.
        regle.attendre("films").performClick()
        regle.attendre("ecran-films")
        revenirA("accueil")
        etape("07g-recherche-complete", attente = 2_500) {
            chercher("co")
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.waitUntil(90_000) { services.indexeur.etat.value.complet }
            regle.attendre("titre-1")
        }
    }

    /** Depuis la fiche d'un film : son cœur, le rayon qui apparaît en tête, et le panneau d'un titre. */
    private fun photographierLesFavoris(liste: Long) {
        etape("09g-fiche-favorite") {
            regle.versLa("film-favori") { appuyer(it) }
            appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        }
        runBlocking {
            val catalogue = services.donnees.films
            for (rayon in catalogue.categories(liste, Sorte.FILM).take(2)) {
                services.films.ouvrir(rayon.id).join()
                catalogue.page(rayon.id, 8, 2).forEach { assertTrue(services.donnees.favoris.poser(it)) }
            }
        }
        revenirA("grille-films")
        etape("09h-rayon-favoris", attente = 3_000) {
            appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
            appuyer(KeyEvent.KEYCODE_DPAD_UP)
            patienter(1_000)
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        etape("09i-panneau-titre") {
            appuyer(KeyEvent.KEYCODE_MENU)
            regle.attendre("actions-titre")
        }
        appuyer(KeyEvent.KEYCODE_BACK)
    }

    /** Une sauvegarde rendue comme par un téléphone : l'écran annonce aussi les films. Rien n'est remplacé. */
    private fun photographierUneRestauration() {
        etape("12p-restaurer") {
            val copie = ByteArrayOutputStream()
            runBlocking { services.sauvegardes.sauvegarder(PHRASE, null, { copie }, null) }
            regle.attendre("ouvrir-reglages").performClick()
            listOf("sauvegarde", "restaurer", "voie-telephone", "mot").forEach { regle.cliquer(it) }
            regle.attendre("mot-saisie").performTextInput(PHRASE)
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.cliquer("continuer")
            regle.attendre("qr")
            val adresse = regle.luSiPresent("adresse-telephone")!!.removeSuffix("/")
            val code = regle.luSiPresent("code-telephone")!!.filter { it.isDigit() }
            thread { envoyer("$adresse/restaurer", code, copie.toByteArray()) }
            regle.waitUntil(90_000) { regle.onAllNodesPresent("remplacer") }
            montrerQuandMeme()
        }
    }

    private fun envoyer(
        adresse: String,
        code: String,
        corps: ByteArray,
    ) {
        val envoi = URL(adresse).openConnection() as HttpURLConnection
        envoi.doOutput = true
        envoi.setRequestProperty("Content-Type", "application/octet-stream")
        envoi.setRequestProperty("X-Code", code)
        envoi.outputStream.use { it.write(corps) }
        vues.append("restauration ${envoi.responseCode}\n")
    }

    /** Depuis la fiche d'un film commencé : le film, ses boutons, la pause, un serveur sans sauts et une panne. */
    private fun photographierUnFilm() {
        etape("09b-film", attente = 500) {
            regle.cliquer("film-debut")
            attendreLeFilm()
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        etape("09c-film-boutons") {
            appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
            regle.attendre("film-pause")
        }
        etape("09d-film-pause") {
            // Les boutons s'effacent seuls : un Retour de trop quitterait le film.
            regle.attendre("video")
            appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
            regle.attendre("film-en-pause")
        }
        revenirA("film-lire")
        sansSauts = true
        etape("09e-film-sans-sauts") {
            regle.cliquer("film-debut")
            attendreLeFilm()
            regle.attendre("film-sans-sauts")
        }
        revenirA("film-lire")
        sansSauts = false
        coupees = true
        etape("09f-film-panne") {
            regle.cliquer("film-lire")
            regle.attendre("film-reessayer")
        }
        coupees = false
        revenirA("film-lire")
    }

    private fun attendreLeFilm() =
        regle.waitUntil(30_000) { regle.onAllNodesPresent("ecran-film") && !regle.onAllNodesPresent("voile-film") }

    private fun photographierLAccueil() {
        etape("15-accueil", attente = 5_000) {
            regle.attendre("vedette-resume")
            regle.attendre("carte-film-choisie")
        }
        etape("16-accueil-menu") {
            appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
            // Une icône plus bas : le nom à côté, et le rond blanc resté sur l'écran affiché.
            appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
            regle.attendre("menu-nom")
        }
        etape("17-accueil-carte") {
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
            appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        etape("17b-accueil-film") {
            appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
    }

    /** Maintenant, sur un programme passé à revoir, un autre jour, puis le menu ouvert depuis la grille. */
    private fun photographierLeGuide() {
        etape("06-guide", attente = 3_000) {
            regle.attendre("guide").performClick()
            regle.attendre("grille")
        }
        etape("06b-guide-programme-passe", attente = 2_000) {
            repeat(2) { appuyer(KeyEvent.KEYCODE_DPAD_DOWN) }
            appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
            appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
            regle.attendre("programme-revoir")
        }
        etape("06c-guide-menu") {
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.cliquer("guide-maintenant")
            appuyer(KeyEvent.KEYCODE_MENU)
            regle.attendre("menu-voile")
        }
        etape("06d-guide-boutons") {
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
            repeat(3) { appuyer(KeyEvent.KEYCODE_DPAD_UP) }
            appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
    }

    /** Chaque page, l'une après l'autre. Android en protège certaines : la protection est levée pour la photo. */
    private fun photographierLesReglages(liste: Long) {
        etape("12-reglages") {
            regle.attendre("ouvrir-reglages").performClick()
            regle.attendre("a-propos")
        }
        page("12b-vos-listes", "vos-listes")
        page("12c-une-liste", "vos-listes", "liste-$liste")
        page("12d-supprimer", "vos-listes", "liste-$liste", "supprimer")
        page("12e-vos-guides", "guides")
        page("12f-lecture", "lecture")
        page("12g-chaines-masquees", "masquees")
        page("12h-parental", "parental")
        page("12i-sauvegarde", "sauvegarde")
        page("12j-mot-de-passe", "sauvegarde", "sauvegarder", "voie-telephone")
        page("12k-langue", "langue")
        page("12l-a-propos", "a-propos")
        page("12m-licences", "a-propos", "licences")
        page("12n-compte", "vos-listes", "ajouter", "type-XTREAM")
        etape("12o-saisie-ouverte") {
            regle.cliquer("vos-listes")
            regle.cliquer("ajouter")
            regle.cliquer("type-M3U")
            regle.cliquer("adresse")
            regle.attendre("adresse-saisie").performTextInput("exemple.fr/liste.m3u")
            montrerQuandMeme()
        }
        revenirA("a-propos")
    }

    private fun page(
        nom: String,
        vararg boutons: String,
    ) {
        etape(nom) {
            boutons.forEach { regle.cliquer(it) }
            regle.waitForIdle()
            montrerQuandMeme()
        }
        revenirA("a-propos")
    }

    /** Rien de vrai n'est à l'écran : tout est inventé pour ces images. */
    private fun montrerQuandMeme() =
        regle.runOnUiThread { regle.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }

    /** La liste sans vidéo, puis par-dessus l'image, le bandeau et « Plus », une relecture et une panne. */
    private fun photographierLesChaines() {
        etape("04-chaines", attente = 5_000) {
            regle.attendre("ouvrir-chaines").performClick()
            regle.attendre("chaine-choisi")
        }
        etape("05-lecture", attente = 1_500) {
            regle.attendre("chaine-choisi").performClick()
            montrerBandeau()
        }
        if (File(dossier, "05-lecture.txt").exists()) {
            enCourt = true
            etape("05b-lecture", attente = 1_500) {
                regle.attendre("reessayer").performClick()
                montrerBandeau()
            }
        }
        etape("05c-plus") {
            appuyer(KeyEvent.KEYCODE_MENU)
            regle.attendre("panneau-plus")
        }
        etape("05d-liste-sur-l-image", attente = 4_000) {
            appuyer(KeyEvent.KEYCODE_BACK)
            regle.attendre("video")
            appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
            regle.attendre("vous-regardez")
            // Une autre ligne : celle que l'on regarde garde sa marque.
            appuyer(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        etape("05e-onglets", attente = 3_000) {
            repeat(2) { appuyer(KeyEvent.KEYCODE_DPAD_UP) }
            repeat(2) { appuyer(KeyEvent.KEYCODE_DPAD_RIGHT) }
        }
        revenirA("accueil")
        etape("18-accueil-image-en-direct", attente = 2_500) { regle.attendre("vedette-titre") }
        etape("05f-relecture", attente = 1_500) {
            regle.attendre("ouvrir-chaines").performClick()
            regle.attendre("chaine-choisi").performClick()
            montrerBandeau()
            regle.attendre("depuis-debut").performClick()
            patienter(1_000)
            regle.waitUntil(30_000) { !regle.onAllNodesPresent("voile") }
            appuyer(KeyEvent.KEYCODE_DPAD_UP)
            regle.attendre("revue-pause")
        }
        etape("05g-panne", attente = 2_500) {
            // Le bandeau s'efface seul : un Retour de trop quitterait la vidéo.
            regle.attendre("video")
            appuyer(KeyEvent.KEYCODE_0 + ABSENTE)
            regle.attendre("reessayer")
        }
    }

    /** Verrouillée, puis sans réseau : l'émulateur coupe le sien, le faux fournisseur reste joignable. */
    private fun photographierSansImage() {
        etape("05h-verrou", attente = 2_500) {
            regle.attendre("ouvrir-chaines").performClick()
            regle.attendre("chaine-choisi")
            appuyer(KeyEvent.KEYCODE_1)
            regle.attendre("message-lecture")
        }
        coupees = true
        reseau("disable")
        etape("05i-hors-ligne", attente = 2_500) {
            regle.waitUntil(30_000) { !services.enLigne.value }
            appuyer(KeyEvent.KEYCODE_2)
            regle.attendre("message-lecture")
        }
        etape("05j-liste-hors-ligne", attente = 3_000) {
            appuyer(KeyEvent.KEYCODE_DPAD_LEFT)
            regle.attendre("hors-ligne")
        }
        reseau("enable")
        coupees = false
        revenirA("accueil")
    }

    /** La dernière commande n'existe pas avant Android 11 ; là, les deux premières suffisent. */
    private fun reseau(etat: String) {
        val avion = if (etat == "disable") "enable" else "disable"
        listOf("svc wifi $etat", "svc data $etat", "cmd connectivity airplane-mode $avion").forEach { commande ->
            val lu = instrument.uiAutomation.executeShellCommand(commande)
            ParcelFileDescriptor.AutoCloseInputStream(lu).use { it.readBytes() }
        }
    }

    /** Au retour d'un écran du menu, la sélection reste sur son icône. */
    private fun versLeContenu() {
        val choisi = regle.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()
        val nom = choisi?.config?.getOrNull(SemanticsProperties.TestTag)
        if (Principal.entries.any { it.nom == nom }) appuyer(KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    /** Chaîne et film verrouillés, puis une liste sans guide ni film. */
    private fun photographierCeQuiManque(liste: Long) {
        runBlocking {
            val chaines = services.donnees.chaines(liste, 0, 3)
            listOf(chaines[0], chaines[2]).forEach { services.donnees.marquer(it, Genre.VERROU, true) }
        }
        etape("19-accueil-verrous", attente = 3_000) {
            regle.attendre("accueil")
            versLeContenu()
        }
        photographierSansImage()
        runBlocking {
            services.donnees.activer(liste, false)
            val autre = services.donnees.ajouterListe("Autre liste", Acces.Fichier)
            val sansGuide = chaines.asSequence().map { (nom, _) -> ChaineImportee("$nom bis", "Toutes", "m:|$nom bis") }
            services.donnees.importer(autre, sansGuide)
        }
        etape("20-accueil-sans-guide-ni-film", attente = 3_000) {
            regle.attendre("vedette-titre")
            versLeContenu()
        }
    }

    private fun montrerBandeau() {
        regle.waitUntil(30_000) { !regle.onAllNodesPresent("voile") }
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        regle.attendre("bandeau")
    }

    /** Une étape ratée est notée et photographiée, puis la suite continue. */
    private fun etape(
        nom: String,
        attente: Long = 1_500,
        action: () -> Unit,
    ) {
        var suffixe = ""
        try {
            action()
        } catch (e: Throwable) {
            suffixe = "-rate"
            File(dossier, "$nom.txt").writeText(e.stackTraceToString().take(3_000))
        }
        patienter(attente)
        val choisis = regle.onAllNodes(isFocused()).fetchSemanticsNodes()
        vues.append("[$nom] choisi : ${choisis.map { it.config.getOrNull(SemanticsProperties.TestTag) }}\n")
        val image = instrument.uiAutomation.takeScreenshot() ?: return
        File(dossier, "$nom$suffixe.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Le temps que les images arrivent. Sous l'outil d'essai, l'horloge de l'écran n'avance que si on la pousse. */
    private fun patienter(duree: Long) {
        val fin = SystemClock.elapsedRealtime() + duree
        while (SystemClock.elapsedRealtime() < fin) {
            regle.mainClock.advanceTimeBy(100)
            Thread.sleep(100)
        }
    }

    private fun appuyer(touche: Int) {
        instrument.sendKeyDownUpSync(touche)
        regle.waitForIdle()
    }

    /** Retour, jusqu'à l'accueil et jamais plus loin : l'application se fermerait. */
    private fun revenirA(nom: String) {
        repeat(6) {
            patienter(ACCUEIL_MS)
            if (regle.onAllNodesPresent(nom) || regle.onAllNodesPresent("accueil")) return
            appuyer(KeyEvent.KEYCODE_BACK)
        }
    }

    private fun remplir(): Long =
        runBlocking {
            val acces = Acces.Xtream("localhost:${serveur.port}", "moi", "code")
            val bilan = services.importateur.ajouter("Ma liste", acces)
            assertTrue("$bilan", bilan is Bilan.Reussi)
            val liste = services.donnees.listes().single().id
            services.donnees.chaines(liste, 0, 8).forEach { services.donnees.marquerFavori(it.id, true) }
            services.guides.rattraper()
            commencerFilms(liste)
            liste
        }

    /** Sept films commencés, du premier rayon, plus ou moins avancés : une rangée pleine sur une télé. */
    private suspend fun commencerFilms(liste: Long) {
        services.films.rafraichir()
        val catalogue = services.donnees.films
        val rayon = catalogue.categories(liste, Sorte.FILM).first()
        services.films.ouvrir(rayon.id).join()
        val parts = listOf(10, 30, 86, 55, 15, 72, 40)
        catalogue.page(rayon.id, 0, parts.size).zip(parts).forEach { (titre, part) ->
            services.donnees.positions.garder(titre.video(), part * MINUTE, 100 * MINUTE, false)
            delay(5)
        }
    }

    /** Deux épisodes vus et un commencé, dans la première série du premier rayon. */
    private fun commencerSerie(liste: Long) =
        runBlocking {
            val catalogue = services.donnees.films
            val rayon = catalogue.categories(liste, Sorte.SERIE).first()
            val serie = catalogue.page(rayon.id, 0, 1).single()
            val lue = services.films.fiche(serie) as BilanFiche.Serie
            listOf(46L, 47L, 20L).zip(lue.fiche.episodes).forEach { (minutes, episode) ->
                services.donnees.positions.garder(serie.video(episode), minutes * MINUTE, 48 * MINUTE, false)
            }
        }

    private fun repondre(adresse: String): ReponseEssai? =
        try {
            choisir(adresse).also { vues.append("${adresse.substringBefore('?')} ${it?.etat}\n") }
        } catch (e: Throwable) {
            vues.append("${adresse.substringBefore('?')} $e\n")
            throw e
        }

    private fun choisir(adresse: String): ReponseEssai? {
        val chemin = adresse.substringBefore('?')
        val numero = chemin.substringAfterLast('/').substringBefore('.').toIntOrNull() ?: 0
        return when {
            chemin == "/player_api.php" -> texte(compte(adresse.substringAfter("&action=", "")))
            chemin == "/xmltv.php" -> texte(guide())
            chemin.startsWith("/live/") && (coupees || numero == ABSENTE) -> null
            chemin.startsWith("/live/") || chemin.startsWith("/timeshift/") -> direct(if (enCourt) courte else longue)
            chemin.startsWith("/movie/") || chemin.startsWith("/series/") -> film()
            chemin.startsWith("/logo/") -> ReponseEssai(corps = logo(numero).inputStream())
            chemin.startsWith("/affiche/") -> ReponseEssai(corps = affiche(films[numero], numero).inputStream())
            chemin.startsWith("/serie/") -> ReponseEssai(corps = affiche(series[numero], numero + 5).inputStream())
            else -> null
        }
    }

    /** Sans longueur annoncée, comme une vraie chaîne. */
    private fun direct(video: ByteArray) = ReponseEssai(corps = video.inputStream())

    private fun film(): ReponseEssai? =
        when {
            coupees -> null
            sansSauts -> ReponseEssai(corps = longue.inputStream(), longueur = longue.size.toLong())
            else -> ReponseEssai("302 Found", vers = "http://localhost:${videos.port}/essais/fond.ts")
        }

    private fun texte(contenu: String) = ReponseEssai(corps = contenu.toByteArray().inputStream())

    private fun rangees(noms: List<String>) =
        noms.withIndex().joinToString(",", "[", "]") { (i, nom) ->
            "{\"category_id\":\"${i + 1}\",\"category_name\":\"$nom\"}"
        }

    private fun compte(action: String): String {
        if (lentes && "category_id=" in action) Thread.sleep(3_000)
        val rayon = action.substringAfter("category_id=", "1").toInt()
        return when {
            action.isEmpty() ->
                "{\"user_info\":{\"auth\":1,\"status\":\"Active\",\"max_connections\":\"1\"}," +
                    "\"server_info\":{\"timezone\":\"Europe/Paris\"}}"
            action == "get_live_categories" -> rangees(groupes)
            action == "get_vod_categories" -> rangees(rayons)
            action == "get_series_categories" -> rangees(listOf("Feuilletons", "Policières", "Pour enfants"))
            action == "get_live_streams" -> direct()
            action.startsWith("get_vod_streams") -> titres(films, "stream_id", "stream_icon", "affiche", rayon)
            action.startsWith("get_series&") -> titres(series, "series_id", "cover", "serie", rayon)
            action.startsWith("get_vod_info") -> ficheFilm()
            action.startsWith("get_series_info") -> ficheSerie()
            else -> "[]"
        }
    }

    private fun direct() =
        chaines.withIndex().joinToString(",", "[", "]") { (i, chaine) ->
            "{\"num\":${i + 1},\"stream_id\":${i + 1},\"name\":\"${chaine.first}\"," +
                "\"stream_icon\":\"$base/logo/$i.png\",\"category_id\":\"${chaine.second + 1}\"," +
                "\"tv_archive\":1,\"tv_archive_duration\":\"3\",\"epg_channel_id\":\"c$i\"}"
        }

    /** Les mêmes affiches dans chaque catégorie, à partir d'une autre. */
    private fun titres(
        noms: List<String>,
        numero: String,
        image: String,
        chemin: String,
        rayon: Int,
    ) = noms.indices.joinToString(",", "[", "]") { rang ->
        val i = (rang + (rayon - 1) * 3) % noms.size
        "{\"$numero\":${rayon * 100 + i},\"name\":\"${noms[i]}\",\"$image\":\"$base/$chemin/$i.jpg\"," +
            "\"rating\":\"${6 + i % 3}.${i % 10}\",\"category_id\":\"$rayon\",\"container_extension\":\"mkv\"," +
            "\"releaseDate\":\"${2015 + i % 11}-03-01\"}"
    }

    private fun ficheFilm() =
        "{\"info\":{\"plot\":\"Un gardien de phare recueille une inconnue arrivée par la tempête. Pendant sept " +
            "jours, coupés du monde, ils se racontent des vies qu’ils n’ont peut-être pas vécues.\"," +
            "\"genre\":\"Drame\",\"releasedate\":\"2024-11-06\",\"rating\":\"7.4\",\"duration_secs\":6720}," +
            "\"movie_data\":{\"container_extension\":\"mkv\"}}"

    private fun ficheSerie(): String {
        val noms = listOf("La crue", "Le bateau vert", "Un hôte de trop", "Brouillard", "Le pari", "Dernière ronde")
        val saisons =
            (1..3).joinToString(",") { saison ->
                val episodes =
                    noms.withIndex().joinToString(",") { (i, nom) ->
                        // Sans durée : la vidéo de ces images, bien plus courte, passerait pour un message d'erreur.
                        "{\"id\":\"${saison * 10 + i}\",\"episode_num\":${i + 1},\"title\":\"$nom\"," +
                            "\"container_extension\":\"mkv\",\"info\":{}}"
                    }
                "\"$saison\":[$episodes]"
            }
        return "{\"info\":{\"plot\":\"Autour d’un lac de montagne, trois familles veillent sur un secret.\"," +
            "\"genre\":\"Mystère\",\"releaseDate\":\"2022-01-10\"},\"episodes\":{$saisons}}"
    }

    private fun guide(): String {
        val texte = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n")
        chaines.forEachIndexed { i, chaine ->
            texte.append("<channel id=\"c$i\"><display-name>${chaine.first}</display-name></channel>\n")
        }
        val depart = System.currentTimeMillis() / HEURE * HEURE - 2 * HEURE
        chaines.indices.forEach { i ->
            var debut = if (i == 0) System.currentTimeMillis() - 55 * MINUTE else depart - i * 7 * MINUTE
            var rang = if (i == 0) programmes.indexOfFirst { it.first == enGrand } else i * 3
            while (debut < depart + 12 * HEURE) {
                val (titre, minutes) = programmes[rang++ % programmes.size]
                val fin = debut + minutes * MINUTE
                texte.append("<programme start=\"${heure(debut)}\" stop=\"${heure(fin)}\" channel=\"c$i\">")
                val resume = resumes[titre] ?: "Un rendez-vous inventé pour ces images."
                texte.append("<title>$titre</title><desc>$resume</desc></programme>\n")
                debut = fin
            }
        }
        return texte.append("</tv>\n").toString()
    }

    private fun teintes(numero: Int): Pair<Int, Int> {
        val depart = numero * 47f % 360
        return Color.HSVToColor(floatArrayOf(depart, 0.55f, 0.75f)) to
            Color.HSVToColor(floatArrayOf((depart + 40) % 360, 0.7f, 0.25f))
    }

    private fun logo(numero: Int): ByteArray {
        val image = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val toile = Canvas(image)
        val pinceau = Paint(Paint.ANTI_ALIAS_FLAG)
        pinceau.color = teintes(numero).first
        toile.drawRoundRect(RectF(10f, 10f, 190f, 190f), 44f, 44f, pinceau)
        pinceau.color = Color.WHITE
        pinceau.textSize = 84f
        pinceau.typeface = Typeface.DEFAULT_BOLD
        pinceau.textAlign = Paint.Align.CENTER
        val initiales = chaines[numero].first.split(' ').take(2).joinToString("") { it.take(1) }
        toile.drawText(initiales, 100f, 130f, pinceau)
        return octets(image, Bitmap.CompressFormat.PNG)
    }

    /** Un ciel, un astre, des collines et le titre. */
    private fun affiche(
        titre: String,
        numero: Int,
    ): ByteArray {
        val image = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
        val toile = Canvas(image)
        val pinceau = Paint(Paint.ANTI_ALIAS_FLAG)
        val (haut, bas) = teintes(numero)
        pinceau.shader = LinearGradient(0f, 0f, 0f, 600f, haut, bas, Shader.TileMode.CLAMP)
        toile.drawRect(0f, 0f, 400f, 600f, pinceau)
        pinceau.shader = null
        pinceau.color = Color.argb(220, 255, 236, 200)
        toile.drawCircle(90f + numero * 53 % 230, 140f + numero * 31 % 90, 34f + numero % 4 * 10, pinceau)
        for (couche in 0..2) {
            pinceau.color = Color.argb(90 + couche * 50, 10, 16, 26)
            val sommet = 330f + couche * 55
            val colline = Path()
            colline.moveTo(0f, 600f)
            colline.lineTo(0f, sommet + numero * 17 % 40)
            colline.quadTo(110f + couche * 40, sommet - 90 + numero * 23 % 60, 230f, sommet)
            colline.quadTo(320f, sommet + 50, 400f, sommet - numero * 29 % 50)
            colline.lineTo(400f, 600f)
            colline.close()
            toile.drawPath(colline, pinceau)
        }
        pinceau.color = Color.WHITE
        pinceau.textSize = 46f
        pinceau.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        var ligne = ""
        var y = 480f
        for (mot in titre.split(' ')) {
            if (pinceau.measureText("$ligne $mot") > 350f) {
                toile.drawText(ligne, 26f, y, pinceau)
                ligne = mot
                y += 50f
            } else {
                ligne = "$ligne $mot".trim()
            }
        }
        toile.drawText(ligne, 26f, y, pinceau)
        return octets(image, Bitmap.CompressFormat.JPEG)
    }

    private fun octets(
        image: Bitmap,
        format: Bitmap.CompressFormat,
    ): ByteArray = ByteArrayOutputStream().also { image.compress(format, 90, it) }.toByteArray()

    private companion object {
        const val MINUTE = 60_000L
        const val HEURE = 60 * MINUTE

        /** Numéro d'une chaîne que le faux fournisseur n'a plus. */
        const val ABSENTE = 4

        /** Temps que l'accueil peut prendre à lire la base sur un émulateur. */
        const val ACCUEIL_MS = 1_500L

        /** Mot de passe inventé de la sauvegarde photographiée. */
        const val PHRASE = "phrase inventee"
    }
}
