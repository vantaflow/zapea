package app.zapea.tv.ecrans

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Verrou
import kotlinx.coroutines.launch

private const val VERROUS_MAX = 100

/** Verrous et code parental. Rien n'y est montré avant une bonne saisie. */
@Composable
fun EcranParental(
    services: Services,
    retour: () -> Unit,
) {
    val selection = rememberSelection("retour")
    var existe by remember { mutableStateOf<Boolean?>(null) }
    var accord by remember { mutableStateOf<Accord?>(null) }
    var nouveau by remember { mutableStateOf(false) }
    Effet(Unit) { existe = services.parental.existe() }
    EnArrierePlan {
        accord = null
        nouveau = false
    }
    Page(stringResource(R.string.controle_parental), selection, retour) {
        val donne = accord
        when {
            existe == false -> Texte(stringResource(R.string.parental_sans_code), Modifier.testTag("sans-code"))
            existe == true && donne == null -> DemanderCode(services.parental, retour) { accord = it }
            donne != null && nouveau ->
                ChoisirCode(services.parental, donne, { nouveau = false }) {
                    nouveau = false
                    selection.viser("changer-code")
                }
            donne != null -> Verrous(services, donne, selection) { nouveau = true }
        }
    }
}

@Composable
private fun ColumnScope.Verrous(
    services: Services,
    accord: Accord,
    selection: Selection,
    changerCode: () -> Unit,
) {
    val donnees = services.donnees
    val portee = rememberPortee()
    val changement by donnees.marquages.collectAsState()
    var verrous by remember { mutableStateOf<List<Verrou>?>(null) }
    var aRevoir by remember { mutableStateOf(false) }
    Effet(changement) { aRevoir = donnees.verrousARevoir() }
    Effet(changement) { verrous = donnees.verrous(accord).sortedByDescending { it.sansChaine } }
    Effet(Unit) { selection.viser("changer-code") }
    Bouton(stringResource(R.string.code_changer), selection.de("changer-code"), action = changerCode)
    Texte(stringResource(R.string.code_aide), Modifier.testTag("code-aide"))
    if (aRevoir) {
        Texte(stringResource(R.string.verrous_a_revoir), Modifier.testTag("verrous-a-revoir"))
        Bouton(stringResource(R.string.verrous_revus), selection.de("verrous-revus")) {
            portee.launch {
                donnees.verrousRevus(accord)
                selection.viser("changer-code")
            }
        }
    }
    if (verrous?.isEmpty() == true) Texte(stringResource(R.string.aucun_verrou), Modifier.testTag("aucun-verrou"))
    verrous.orEmpty().take(VERROUS_MAX).forEachIndexed { i, verrou ->
        val nom = if (verrou.groupe) stringResource(R.string.groupe_entier, verrou.nom) else verrou.nom
        if (verrou.sansChaine) Texte(stringResource(R.string.verrou_sans_chaine, nom))
        val texte = if (verrou.sansChaine) R.string.verrou_retirer else R.string.verrou_ouvrir
        Bouton(stringResource(texte, nom, verrou.nomListe), selection.de("verrou-$i")) {
            portee.launch { donnees.retirerVerrou(verrou, accord) }
        }
    }
}
