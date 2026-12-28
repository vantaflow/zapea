package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.tv.R
import app.zapea.tv.donnees.Categorie
import kotlinx.coroutines.launch

private enum class EtapeVerrou { MENU, CHOISIR, DEMANDER }

/** Verrouiller une catégorie de films ou de séries. [protection] : ce que le code seul ne protège pas, ou nul. */
@Composable
internal fun PanneauCategorie(
    categorie: Categorie,
    protection: Int?,
    services: Services,
    fini: () -> Unit,
) {
    val donnees = services.donnees
    val portee = rememberPortee()
    var etape by remember { mutableStateOf(EtapeVerrou.MENU) }
    val verrouiller: () -> Unit = {
        portee.launch {
            donnees.verrouillerCategorie(categorie.id)
            fini()
        }
    }
    Column(
        modifier = Modifier.background(FondVoile).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Montré aussi pendant la saisie : on sait toujours à quoi sert le code.
        val nom = categorie.nom.ifEmpty { stringResource(R.string.groupe_sans_nom) }
        Texte(nom, Modifier.testTag("actions-categorie"), taille = 22)
        when (etape) {
            EtapeVerrou.MENU -> {
                val selection = rememberSelection("action-verrou")
                Column(Modifier.testTag("actions"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!categorie.deCompte) {
                        Texte(stringResource(R.string.verrou_et_chaines), Modifier.testTag("et-chaines"))
                    }
                    if (protection != null) Texte(stringResource(protection), Modifier.testTag("protection"))
                    val texte = if (categorie.verrouillee) R.string.deverrouiller else R.string.verrouiller
                    Bouton(stringResource(texte), selection.de("action-verrou")) {
                        portee.launch {
                            when {
                                categorie.verrouillee -> etape = EtapeVerrou.DEMANDER
                                services.parental.existe() -> verrouiller()
                                else -> etape = EtapeVerrou.CHOISIR
                            }
                        }
                    }
                    Bouton(stringResource(R.string.annuler), selection.de("action-annuler"), action = fini)
                }
            }
            EtapeVerrou.CHOISIR ->
                ChoisirCode(services.parental, null, { etape = EtapeVerrou.MENU }) { verrouiller() }
            EtapeVerrou.DEMANDER ->
                DemanderCode(services.parental, { etape = EtapeVerrou.MENU }) { accord ->
                    portee.launch {
                        donnees.deverrouillerCategorie(categorie.id, accord)
                        fini()
                    }
                }
        }
    }
}
