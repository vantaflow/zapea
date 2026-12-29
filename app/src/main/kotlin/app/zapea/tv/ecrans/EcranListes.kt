package app.zapea.tv.ecrans

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.tv.R
import app.zapea.tv.donnees.Liste
import kotlinx.coroutines.launch

/** Listes enregistrées, à jour à chaque changement ; nul tant qu'elles ne sont pas lues. */
@Composable
internal fun listes(services: Services): List<Liste>? {
    val changement by services.donnees.changements.observer()
    var listes by remember { mutableStateOf<List<Liste>?>(null) }
    Effet(changement) { listes = services.donnees.listes().filter { it.prete } }
    return listes
}

@Composable
fun EcranListes(
    services: Services,
    ouvrir: (Route) -> Unit,
    retour: () -> Unit,
) {
    val listes = listes(services) ?: return
    val lues by services.misesAJour.enCours.observer()
    val portee = rememberPortee()
    val selection = rememberSelection(listes.firstOrNull()?.let { "liste-${it.id}" } ?: "ajouter")
    var delai by remember { mutableIntStateOf(0) }
    Effet(Unit) { delai = services.misesAJour.delaiHeures() }
    Page(stringResource(R.string.vos_listes), selection, retour) {
        if (listes.isEmpty()) MessageDePage(stringResource(R.string.aucune_liste))
        listes.forEach { liste ->
            Ligne(liste.nom, selection.de("liste-${liste.id}"), detail = liste.enClair(lues[liste.id])) {
                ouvrir(Route(Ecran.LISTE, liste.id))
            }
        }
        Ligne(stringResource(R.string.delai, delai), selection.de("delai")) {
            portee.launch { delai = services.misesAJour.changerDelai() }
        }
        Spacer(Modifier.height(4.dp))
        Bouton(stringResource(R.string.ajouter_liste), selection.de("ajouter"), principal = true) {
            ouvrir(Route(Ecran.AJOUTER))
        }
    }
}
