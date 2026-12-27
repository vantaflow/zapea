package app.zapea.tv.ecrans

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.zapea.coeur.listes.Genre
import app.zapea.tv.R
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Masquee
import kotlinx.coroutines.launch

private const val PAR_PAGE = 50

/** Groupes et chaînes masqués, à rétablir un par un. */
@Composable
fun EcranMasquees(
    services: Services,
    retour: () -> Unit,
) {
    val donnees = services.donnees
    val portee = rememberCoroutineScope()
    val selection = rememberSelection("retour")
    val changement by donnees.marquages.collectAsState()
    var page by remember { mutableIntStateOf(0) }
    var lues by remember { mutableStateOf<List<Masquee>?>(null) }
    LaunchedEffect(changement, page) {
        val suivantes = donnees.masquees(page * PAR_PAGE, PAR_PAGE + 1)
        // La dernière ligne de la page vient d'être rétablie.
        if (suivantes.isEmpty() && page > 0) page-- else lues = suivantes
    }
    Page(stringResource(R.string.chaines_masquees), selection, retour) {
        val masquees = lues.orEmpty()
        if (lues?.isEmpty() == true) Texte(stringResource(R.string.rien_de_masque), Modifier.testTag("rien-de-masque"))
        masquees.take(PAR_PAGE).forEachIndexed { i, masquee ->
            val texte = stringResource(R.string.retablir, masquee.titre(), masquee.nomListe)
            Bouton(texte, selection.de("retablir-$i")) { portee.launch { donnees.retablir(masquee) } }
        }
        if (page > 0) Bouton(stringResource(R.string.page_avant), selection.de("page-avant")) { page-- }
        if (masquees.size > PAR_PAGE) Bouton(stringResource(R.string.page_apres), selection.de("page-apres")) { page++ }
    }
}

private suspend fun Donnees.retablir(masquee: Masquee) =
    if (masquee.chaine == null) {
        marquerGroupe(masquee.liste, masquee.nom, Genre.MASQUE, false)
    } else {
        marquer(masquee.chaine, Genre.MASQUE, false)
    }

@Composable
private fun Masquee.titre(): String =
    when {
        verrouillee -> stringResource(R.string.chaine_verrouillee)
        chaine != null -> nom
        nom.isEmpty() -> stringResource(R.string.groupe_sans_nom)
        else -> stringResource(R.string.groupe_entier, nom)
    }
