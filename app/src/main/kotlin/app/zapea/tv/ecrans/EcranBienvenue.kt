package app.zapea.tv.ecrans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.tv.R

/** Au milieu de la hauteur, contrairement à l'accueil : aucune rangée dessous. */
private const val MILIEU = 0.5f
private val COTE = 124.dp

/** Première ouverture : le même fond, le même grand titre et la même place que l'accueil qui suivra. */
@Composable
fun EcranBienvenue(
    accepter: () -> Unit,
    restaurer: () -> Unit,
) {
    val selection = rememberSelection("compris")
    val mesures = LesMesures
    val nom = stringResource(R.string.nom_application)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        FondVedette(nom, image = false, bas = 1f, centreY = MILIEU)
        if (mesures.large) {
            Tuile(nom, null, COTE, Modifier.offset(maxWidth * CENTRE_X - COTE / 2, maxHeight * MILIEU - COTE / 2))
        }
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(mesures.bordsDePage)
                    .widthIn(max = LARGEUR_DE_FICHE),
            verticalArrangement = Arrangement.Center,
        ) {
            val titre = if (mesures.large) 42 else 32
            val place = Modifier.padding(horizontal = mesures.contour)
            Texte(stringResource(R.string.bienvenue), place, titre, gras = true, interligne = 1.1f)
            Spacer(Modifier.height(10.dp))
            TexteDePage(stringResource(R.string.droits), taille = 18)
            Spacer(Modifier.height(14.dp))
            Bouton(stringResource(R.string.compris), selection.de("compris"), principal = true, action = accepter)
            Spacer(Modifier.height(6.dp))
            Bouton(stringResource(R.string.compris_restaurer), selection.de("compris-restaurer"), action = restaurer)
        }
    }
}

@Composable
fun EcranDroits(retour: () -> Unit) {
    val selection = rememberSelection("retour")
    Page(stringResource(R.string.rappel_droits), selection, retour) {
        TexteDePage(stringResource(R.string.droits), taille = 20)
    }
}
