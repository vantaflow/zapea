package app.zapea.tv.ecrans

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.R

@Composable
fun EcranAjouter(
    ouvrir: (Route) -> Unit,
    retour: () -> Unit,
) {
    val selection = rememberSelection("type-M3U")
    Page(stringResource(R.string.ajouter_liste), selection, retour) {
        val types =
            listOf(
                TypeListe.M3U to R.string.type_m3u,
                TypeListe.FICHIER to R.string.type_fichier,
                TypeListe.XTREAM to R.string.type_xtream,
            )
        types.forEach { (type, texte) ->
            Bouton(stringResource(texte), selection.de("type-$type")) { ouvrir(Route(Ecran.SAISIE, type = type)) }
        }
    }
}
