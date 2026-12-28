package app.zapea.tv.ecrans

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord

/**
 * Tant qu'un verrou existe, ajouter une liste ou en changer le contenu demande le code : les mêmes chaînes
 * arriveraient ailleurs sans aucun verrou.
 */
@Composable
internal fun AvecCode(
    services: Services,
    permis: Boolean,
    permettre: (Accord) -> Unit,
    retour: () -> Unit,
    contenu: @Composable () -> Unit,
) {
    var verrous by remember { mutableStateOf<Boolean?>(null) }
    Effet(Unit) { verrous = services.donnees.nombreVerrous() > 0 }
    if (permis || verrous == false) {
        contenu()
    } else if (verrous == true) {
        val selection = rememberSelection("code-1")
        Page(stringResource(R.string.ajouter_liste), selection) {
            DemanderCode(services.parental, retour, permettre)
        }
    }
}

@Composable
fun EcranAjouter(
    ouvrir: (Route) -> Unit,
    retour: () -> Unit,
) {
    val selection = rememberSelection("telephone")
    Page(stringResource(R.string.ajouter_liste), selection, retour) {
        Bouton(stringResource(R.string.avec_telephone), selection.de("telephone")) { ouvrir(Route(Ecran.TELEPHONE)) }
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
