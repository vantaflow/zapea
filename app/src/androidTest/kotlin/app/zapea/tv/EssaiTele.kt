package app.zapea.tv

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import kotlinx.coroutines.runBlocking

/** L'écran de télévision, avec des listes fabriquées et une fausse vidéo. */
abstract class EssaiTele : EssaiEcrans() {
    /** « nom/groupe/numéro ». */
    protected fun ajouter(
        nom: String,
        vararg chaines: String,
    ): Long = runBlocking { donnees.ajouterListe(nom, Acces.Fichier) }.also { remplir(it, *chaines) }

    /** Comme une mise à jour de la liste. */
    protected fun remplir(
        liste: Long,
        vararg chaines: String,
    ) {
        val lues =
            chaines.asSequence().map {
                val (titre, groupe, numero) = it.split('/')
                ChaineImportee(titre, groupe, "m:|$titre", "r$titre", "a:$titre", numero.toIntOrNull())
            }
        runBlocking { donnees.importer(liste, lues) { InfosListe() } }
    }

    protected fun commencer() {
        runBlocking { donnees.regler("droits_acceptes", "oui") }
        rouvrirEcrans()
    }

    protected fun annonce(): String {
        val noeud = regle.onNodeWithTag("chaines").fetchSemanticsNode()
        val textes = noeud.config.getOrNull(SemanticsProperties.ContentDescription)
        return textes.orEmpty().joinToString()
    }

    protected fun attendreAnnonce(texte: String) =
        try {
            regle.waitUntil(20_000) { regle.onAllNodesPresent("chaines") && annonce().contains(texte) }
        } catch (e: Throwable) {
            throw AssertionError("attendu « $texte », lu « ${runCatching { annonce() }.getOrNull()} »", e)
        }

    protected fun attendreOuverte(adresse: String) =
        try {
            regle.waitUntil(20_000) { lecteur.ouvertes.lastOrNull() == adresse }
        } catch (e: Throwable) {
            throw AssertionError("attendu $adresse, ouvertes ${lecteur.ouvertes}", e)
        }

    protected fun phrase(
        texte: Int,
        vararg valeurs: Any,
    ): String = regle.activity.getString(texte, *valeurs)
}
