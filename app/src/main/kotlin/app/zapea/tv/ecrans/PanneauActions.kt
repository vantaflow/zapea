package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.listes.Genre
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Donnees
import kotlinx.coroutines.launch

/** Ce sur quoi portent les actions : une chaîne, ou un groupe entier. */
sealed interface Cible {
    data class UneChaine(
        val chaine: Chaine,
    ) : Cible

    data class UnGroupe(
        val liste: Long,
        val nom: String,
        val verrouille: Boolean,
    ) : Cible
}

private enum class Etape { MENU, CHOISIR, DEMANDER }

/** Favori, masquer, verrouiller. [fini] reçoit la marque changée, ou nul. */
@Composable
internal fun PanneauActions(
    cible: Cible,
    services: Services,
    voirGuide: () -> Unit,
    fini: (Genre?) -> Unit,
) {
    val donnees = services.donnees
    val portee = rememberCoroutineScope()
    var etape by remember { mutableStateOf(Etape.MENU) }
    // Nul tant que la base n'a pas répondu.
    var parSonGroupe by remember { mutableStateOf<Boolean?>(null) }
    // La liste a changé juste avant l'action : rien n'a été fait, et il faut le dire.
    var perdue by remember { mutableStateOf(false) }
    LaunchedEffect(cible) {
        val chaine = (cible as? Cible.UneChaine)?.chaine?.let { donnees.actuelle(it) }
        parSonGroupe = chaine != null && chaine.verrouillee && !donnees.porte(chaine.id, Genre.VERROU)
    }
    val verrouiller: () -> Unit = {
        portee.launch {
            if (donnees.poser(cible, Genre.VERROU)) fini(Genre.VERROU) else perdue = true
            etape = Etape.MENU
        }
    }
    Box(Modifier.background(FondVoile).padding(24.dp)) {
        when (etape) {
            Etape.MENU ->
                parSonGroupe?.let { groupe ->
                    Menu(cible, groupe, perdue, donnees, voirGuide, fini) { pose ->
                        portee.launch {
                            when {
                                !pose -> etape = Etape.DEMANDER
                                services.parental.existe() -> verrouiller()
                                else -> etape = Etape.CHOISIR
                            }
                        }
                    }
                }
            Etape.CHOISIR -> ChoisirCode(services.parental, null, { etape = Etape.MENU }) { verrouiller() }
            Etape.DEMANDER ->
                DemanderCode(services.parental, { etape = Etape.MENU }) { accord ->
                    portee.launch {
                        donnees.liberer(cible, accord)
                        fini(Genre.VERROU)
                    }
                }
        }
    }
}

/** Faux si la chaîne n'est plus dans la liste. */
private suspend fun Donnees.poser(
    cible: Cible,
    genre: Genre,
): Boolean =
    when (cible) {
        is Cible.UneChaine -> marquer(cible.chaine, genre, true)
        is Cible.UnGroupe -> true.also { marquerGroupe(cible.liste, cible.nom, genre, true) }
    }

private suspend fun Donnees.liberer(
    cible: Cible,
    accord: Accord,
) {
    when (cible) {
        is Cible.UneChaine -> actuelle(cible.chaine)?.let { deverrouiller(it.id, accord) }
        is Cible.UnGroupe -> deverrouillerGroupe(cible.liste, cible.nom, accord)
    }
}

/** [verrou] reçoit vrai pour verrouiller, faux pour déverrouiller. */
@Composable
private fun Menu(
    cible: Cible,
    parSonGroupe: Boolean,
    perdue: Boolean,
    donnees: Donnees,
    voirGuide: () -> Unit,
    fini: (Genre?) -> Unit,
    verrou: (Boolean) -> Unit,
) {
    val portee = rememberCoroutineScope()
    val chaine = (cible as? Cible.UneChaine)?.chaine
    val verrouille = chaine?.verrouillee ?: (cible as Cible.UnGroupe).verrouille
    val selection = rememberSelection(if (chaine != null) "action-favori" else "action-masquer")
    Column(Modifier.testTag("actions"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val nomGroupe = (cible as? Cible.UnGroupe)?.nom.orEmpty()
        Texte(chaine?.titre() ?: nomGroupe.ifEmpty { stringResource(R.string.groupe_sans_nom) }, taille = 22)
        if (perdue) Texte(stringResource(R.string.arret_absente), Modifier.testTag("action-perdue"))
        if (chaine != null) {
            val texte = if (chaine.favorite) R.string.favori_retirer else R.string.favori_ajouter
            Bouton(stringResource(texte), selection.de("action-favori")) {
                portee.launch {
                    donnees.marquer(chaine, Genre.FAVORI, !chaine.favorite)
                    fini(Genre.FAVORI)
                }
            }
        }
        Bouton(stringResource(R.string.masquer), selection.de("action-masquer")) {
            portee.launch {
                donnees.poser(cible, Genre.MASQUE)
                fini(Genre.MASQUE)
            }
        }
        if (parSonGroupe) {
            Texte(stringResource(R.string.verrou_du_groupe), Modifier.testTag("verrou-du-groupe"))
        } else {
            val texte = if (verrouille) R.string.deverrouiller else R.string.verrouiller
            Bouton(stringResource(texte), selection.de("action-verrou")) { verrou(!verrouille) }
        }
        Bouton(stringResource(R.string.guide_voir), selection.de("action-guide"), action = voirGuide)
        Bouton(stringResource(R.string.annuler), selection.de("action-annuler")) { fini(null) }
    }
}
