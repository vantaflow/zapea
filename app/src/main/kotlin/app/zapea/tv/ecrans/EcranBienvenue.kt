package app.zapea.tv.ecrans

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.zapea.tv.R

@Composable
fun EcranBienvenue(accepter: () -> Unit) {
    val selection = rememberSelection("compris")
    Page(stringResource(R.string.bienvenue), selection) {
        Texte(stringResource(R.string.droits), taille = 22)
        Bouton(stringResource(R.string.compris), selection.de("compris"), action = accepter)
    }
}

@Composable
fun EcranDroits(retour: () -> Unit) {
    val selection = rememberSelection("retour")
    Page(stringResource(R.string.rappel_droits), selection, retour) {
        Texte(stringResource(R.string.droits), taille = 22)
    }
}
