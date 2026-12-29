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
 * Dès qu'un code ou un verrou existe, ajouter une liste ou en changer le contenu demande le code : les mêmes chaînes
 * et les mêmes films arriveraient ailleurs sans protection.
 */
@Composable
internal fun AvecCode(
    services: Services,
    permis: Boolean,
    permettre: (Accord) -> Unit,
    retour: () -> Unit,
    contenu: @Composable () -> Unit,
) {
    var requis by remember { mutableStateOf<Boolean?>(null) }
    Effet(Unit) { requis = services.donnees.accordRequis() }
    if (permis || requis == false) {
        contenu()
    } else if (requis == true) {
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
        LigneDeReglage(Icone.TELEPHONE, stringResource(R.string.avec_telephone), selection.de("telephone")) {
            ouvrir(Route(Ecran.TELEPHONE))
        }
        val types =
            listOf(
                Triple(TypeListe.M3U, R.string.type_m3u, Icone.LISTE),
                Triple(TypeListe.FICHIER, R.string.type_fichier, Icone.FICHIER),
                Triple(TypeListe.XTREAM, R.string.type_xtream, Icone.COMPTE),
            )
        types.forEach { (type, texte, icone) ->
            LigneDeReglage(icone, stringResource(texte), selection.de("type-$type")) {
                ouvrir(Route(Ecran.SAISIE, type = type))
            }
        }
    }
}
