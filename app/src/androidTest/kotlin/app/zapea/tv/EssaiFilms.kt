package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.LigneCategorie
import app.zapea.tv.essai.ReponseEssai
import kotlinx.coroutines.runBlocking
import org.junit.Before
import java.util.Collections

/** L'écran des films, avec un faux fournisseur : Drames et Comédies, et une série de trois saisons. */
abstract class EssaiFilms : EssaiTele() {
    protected val vus: MutableList<String> = Collections.synchronizedList(mutableListOf())
    protected val appels = Collections.synchronizedMap(mutableMapOf<String, () -> ReponseEssai>())

    @Before
    fun fournisseur() {
        appels["get_vod_categories"] = { texte(categories("5" to "Drames", "6" to "Comédies")) }
        appels["get_series_categories"] = { texte(categories("5" to "Feuilletons")) }
        appels["get_vod_streams&category_id=5"] = { texte(films(1..3)) }
        appels["get_vod_streams&category_id=6"] = { texte(films(11..12)) }
        appels["get_series&category_id=5"] = { texte("[{\"series_id\":7,\"name\":\"Une série\"}]") }
        appels["get_series_info&series_id=7"] = {
            texte("{\"info\":[],\"episodes\":{\"2\":[${episode(21, 1)}],\"0\":[${episode(1, 1)}],\"1\":$premiere}}")
        }
        reponses["/player_api.php"] = { adresse ->
            val action = adresse.substringAfter("&action=")
            vus += action
            val fiche = "{\"info\":{\"plot\":\"Histoire\",\"duration_secs\":5400},\"movie_data\":{}}"
            val parDefaut = if ("get_vod_info" in action) texte(fiche) else ReponseEssai("404 Absent")
            appels[action]?.invoke() ?: parDefaut
        }
    }

    private val premiere get() = "[${episode(12, 2)},${episode(11, 1)}]"

    private fun episode(
        id: Int,
        numero: Int,
    ) = "{\"id\":$id,\"episode_num\":$numero,\"title\":\"E$id\"}"

    protected fun categories(vararg toutes: Pair<String, String>) =
        toutes.joinToString(",", "[", "]") { (id, nom) -> "{\"category_id\":\"$id\",\"category_name\":\"$nom\"}" }

    protected fun films(
        numeros: IntRange,
        champs: String = "",
    ) = numeros.joinToString(",", "[", "]") { "{\"stream_id\":$it,\"name\":\"Film $it\"$champs}" }

    protected fun compte(): Long =
        runBlocking {
            val liste = donnees.ajouterListe("Compte", Acces.Xtream("localhost:${http.port}", "moi", "code"))
            donnees.importer(liste, sequenceOf(ChaineImportee("Une", "Info", "x:1")))
            liste
        }

    protected fun ouvrirFilms() {
        commencer()
        regle.attendre("films").performClick()
        regle.attendre("ecran-films")
    }

    protected fun categorie(
        liste: Long,
        nom: String,
        sorte: Sorte = Sorte.FILM,
    ): LigneCategorie = runBlocking { donnees.films.categories(liste, sorte).first { it.nom == nom } }

    protected fun lire(nom: String): String {
        val noeud = regle.onNodeWithTag(nom).fetchSemanticsNode()
        val textes = noeud.config.getOrNull(SemanticsProperties.Text)
        val dits = noeud.config.getOrNull(SemanticsProperties.ContentDescription)
        return (textes.orEmpty().map { it.text } + dits.orEmpty()).joinToString()
    }

    /** Ce que la grille dit au lecteur d'écran : le titre choisi, puis sa catégorie. */
    protected fun attendreGrille(texte: String) = attendreDit("grille-films", texte)

    protected fun attendreDit(
        nom: String,
        texte: String,
    ) = try {
        regle.waitUntil(20_000) { regle.onAllNodesPresent(nom) && lire(nom).contains(texte) }
    } catch (e: Throwable) {
        throw AssertionError("attendu « $texte » dans $nom, lu « ${runCatching { lire(nom) }.getOrNull()} »", e)
    }

    protected fun textes(nom: String): List<String> =
        regle.onAllNodesWithTag(nom).fetchSemanticsNodes().map { noeud ->
            val lus = noeud.config.getOrNull(SemanticsProperties.Text)
            lus.orEmpty().joinToString { it.text }
        }

    protected fun attendreAbsent(nom: String) = regle.waitUntil(20_000) { !regle.onAllNodesPresent(nom) }

    protected fun taper(code: String) = code.forEach { appuyer(KeyEvent.KEYCODE_0 + it.digitToInt()) }

    protected fun attendreMessageCode(texte: String) =
        regle.waitUntil(20_000) {
            runCatching { regle.onNodeWithTag("code-message").assertTextContains(texte) }.isSuccess
        }
}
