package app.zapea.tv

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.essai.guideXmltv
import app.zapea.coeur.guide.Connues
import app.zapea.coeur.guide.LecteurXmltv
import kotlinx.coroutines.runBlocking

/** L'écran de télévision avec un guide fabriqué. */
abstract class EssaiGuide : EssaiTele() {
    protected companion object {
        const val HEURE = 3_600_000L
    }

    protected val depart = System.currentTimeMillis() / HEURE * HEURE

    /** Guide ajouté par l'utilisateur, déjà chargé : un programme par heure, à partir de deux heures avant. */
    protected fun guide(vararg ids: String): Long =
        runBlocking {
            heureGuide = depart + HEURE / 2
            val guide = donnees.guides.ajouter("http://x.invalid/guide.xml")
            remplirGuide(guide, *ids)
            guide
        }

    private suspend fun remplirGuide(
        guide: Long,
        vararg ids: String,
    ) {
        val flux = FluxFabrique(guideXmltv(ids.toList(), depart - 2 * HEURE, 12))
        val lecteur = LecteurXmltv(flux, Connues(donnees.guides.connues(null), depart))
        donnees.guides.importer(guide, 10_000_000, lecteur.programmes(), lecteur::bilan)
    }

    /** Par son bouton : sur Android TV, la touche « Guide » appartient au système. */
    protected fun ouvrirGuide() {
        regle.attendre("guide").performClick()
        regle.attendre("grille")
    }

    protected fun lue(nom: String): String {
        val noeud = regle.onNodeWithTag(nom).fetchSemanticsNode()
        val textes = noeud.config.getOrNull(SemanticsProperties.Text)
        val dits = noeud.config.getOrNull(SemanticsProperties.ContentDescription)
        return (textes.orEmpty().map { it.text } + dits.orEmpty()).joinToString()
    }

    protected fun attendreTexte(
        nom: String,
        texte: String,
    ) = try {
        regle.waitUntil(20_000) { regle.onAllNodesPresent(nom) && lue(nom).contains(texte) }
    } catch (e: Throwable) {
        throw AssertionError("attendu « $texte » dans $nom, lu « ${runCatching { lue(nom) }.getOrNull()} »", e)
    }
}
