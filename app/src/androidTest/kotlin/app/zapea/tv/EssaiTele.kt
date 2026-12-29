package app.zapea.tv

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithTag
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.coeur.secrets.Relecture
import kotlinx.coroutines.runBlocking

/** L'écran de télévision, avec des listes fabriquées et une fausse vidéo. */
abstract class EssaiTele : EssaiEcrans() {
    /** « nom/groupe/numéro », ou avec l'identifiant de guide, puis la façon de revoir. */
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
                val morceaux = it.split('/')
                val (titre, groupe, numero) = morceaux
                val guide = morceaux.getOrNull(3).orEmpty()
                ChaineImportee(
                    nom = titre,
                    groupe = groupe,
                    cle = "m:|$titre",
                    repere = "r$titre",
                    // Une relecture se construit seulement sur une vraie adresse web.
                    adresse = if (morceaux.size > 4) "http://x.invalid/$titre" else "a:$titre",
                    numero = numero.toIntOrNull(),
                    tvg = guide,
                    relecture = morceaux.getOrNull(4)?.let { Relecture(it, 3) },
                )
            }
        runBlocking { donnees.importer(liste, lues) { InfosListe() } }
    }

    /** Droits déjà acceptés : l'accueil, puis la liste des chaînes. */
    protected fun commencer() {
        ouvrirAccueil()
        ouvrirChaines()
    }

    protected fun ouvrirAccueil() {
        runBlocking { donnees.regler("droits_acceptes", "oui") }
        rouvrirEcrans()
        regle.attendre("accueil")
    }

    /** Vide si la liste n'est pas là à cet instant : dans une attente, une erreur arrêterait l'essai. */
    protected fun annonce(): String {
        val noeud = regle.onAllNodesWithTag("chaines").fetchSemanticsNodes().singleOrNull()
        val textes = noeud?.config?.getOrNull(SemanticsProperties.ContentDescription)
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
