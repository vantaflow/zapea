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
    fini: (Genre?) -> Unit,
) {
    val donnees = services.donnees
    val portee = rememberCoroutineScope()
    var etape by remember { mutableStateOf(Etape.MENU) }
    // Nul tant que la base n'a pas répondu.
    var parSonGroupe by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(cible) {
        val chaine = (cible as? Cible.UneChaine)?.chaine
        parSonGroupe = chaine != null && chaine.verrouillee && !donnees.porte(chaine.id, Genre.VERROU)
    }
    val verrouiller: () -> Unit = {
        portee.launch {
            donnees.verrouiller(cible)
            fini(Genre.VERROU)
        }
    }
    Box(Modifier.background(FondVoile).padding(24.dp)) {
        when (etape) {
            Etape.MENU ->
                parSonGroupe?.let { groupe ->
                    Menu(cible, groupe, donnees, fini) { pose ->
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

private suspend fun Donnees.verrouiller(cible: Cible) =
    when (cible) {
        is Cible.UneChaine -> marquer(cible.chaine.id, Genre.VERROU, true)
        is Cible.UnGroupe -> marquerGroupe(cible.liste, cible.nom, Genre.VERROU, true)
    }

private suspend fun Donnees.liberer(
    cible: Cible,
    accord: Accord,
) {
    when (cible) {
        is Cible.UneChaine -> deverrouiller(cible.chaine.id, accord)
        is Cible.UnGroupe -> deverrouillerGroupe(cible.liste, cible.nom, accord)
    }
}

private suspend fun Donnees.masquer(cible: Cible) =
    when (cible) {
        is Cible.UneChaine -> marquer(cible.chaine.id, Genre.MASQUE, true)
        is Cible.UnGroupe -> marquerGroupe(cible.liste, cible.nom, Genre.MASQUE, true)
    }

/** [verrou] reçoit vrai pour verrouiller, faux pour déverrouiller. */
@Composable
private fun Menu(
    cible: Cible,
    parSonGroupe: Boolean,
    donnees: Donnees,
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
        if (chaine != null) {
            val texte = if (chaine.favorite) R.string.favori_retirer else R.string.favori_ajouter
            Bouton(stringResource(texte), selection.de("action-favori")) {
                portee.launch {
                    donnees.marquer(chaine.id, Genre.FAVORI, !chaine.favorite)
                    fini(Genre.FAVORI)
                }
            }
        }
        Bouton(stringResource(R.string.masquer), selection.de("action-masquer")) {
            portee.launch {
                donnees.masquer(cible)
                fini(Genre.MASQUE)
            }
        }
        if (parSonGroupe) {
            Texte(stringResource(R.string.verrou_du_groupe), Modifier.testTag("verrou-du-groupe"))
        } else {
            val texte = if (verrouille) R.string.deverrouiller else R.string.verrouiller
            Bouton(stringResource(texte), selection.de("action-verrou")) { verrou(!verrouille) }
        }
        Bouton(stringResource(R.string.annuler), selection.de("action-annuler")) { fini(null) }
    }
}
