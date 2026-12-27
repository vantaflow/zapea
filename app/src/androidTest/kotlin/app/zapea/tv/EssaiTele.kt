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
    ): Long =
        runBlocking {
            val liste = donnees.ajouterListe(nom, Acces.Fichier)
            val lues =
                chaines.asSequence().map {
                    val (titre, groupe, numero) = it.split('/')
                    ChaineImportee(titre, groupe, "m:|$titre", "r$titre", "a:$titre", numero.toIntOrNull())
                }
            donnees.importer(liste, lues) { InfosListe() }
            liste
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
            regle.waitUntil(20_000) { annonce().contains(texte) }
        } catch (e: Throwable) {
            throw AssertionError("attendu « $texte », lu « ${annonce()} »", e)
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
