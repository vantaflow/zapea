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
import androidx.compose.ui.res.stringResource
import app.zapea.tv.R
import app.zapea.tv.donnees.Liste
import app.zapea.tv.lecture.NON
import app.zapea.tv.lecture.REPRISE
import kotlinx.coroutines.launch

/** Listes enregistrées, à jour à chaque changement ; nul tant qu'elles ne sont pas lues. */
@Composable
internal fun listes(services: Services): List<Liste>? {
    val changement by services.donnees.changements.collectAsState()
    var listes by remember { mutableStateOf<List<Liste>?>(null) }
    LaunchedEffect(changement) { listes = services.donnees.listes().filter { it.prete } }
    return listes
}

@Composable
fun EcranListes(
    services: Services,
    ouvrir: (Route) -> Unit,
    retour: () -> Unit,
) {
    val listes = listes(services) ?: return
    val lues by services.misesAJour.enCours.collectAsState()
    val portee = rememberCoroutineScope()
    val selection = rememberSelection(listes.firstOrNull()?.let { "liste-${it.id}" } ?: "ajouter")
    var delai by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { delai = services.misesAJour.delaiHeures() }
    var reprise by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { reprise = services.donnees.reglage(REPRISE) != NON }
    var perdus by remember { mutableIntStateOf(0) }
    LaunchedEffect(listes) { perdus = services.donnees.nombreVerrousSansChaine() }
    Page(stringResource(R.string.vos_listes), selection, retour) {
        if (listes.isEmpty()) Texte(stringResource(R.string.aucune_liste), taille = 22)
        listes.forEach { liste ->
            val etat = liste.enClair(lues[liste.id])
            Bouton(stringResource(R.string.liste_etat, liste.nom, etat), selection.de("liste-${liste.id}")) {
                ouvrir(Route(Ecran.LISTE, liste.id))
            }
        }
        Bouton(stringResource(R.string.ajouter_liste), selection.de("ajouter")) { ouvrir(Route(Ecran.AJOUTER)) }
        Bouton(stringResource(R.string.delai, delai), selection.de("delai")) {
            portee.launch { delai = services.misesAJour.changerDelai() }
        }
        val texteReprise = if (reprise) R.string.reprise_oui else R.string.reprise_non
        Bouton(stringResource(texteReprise), selection.de("reprise")) {
            reprise = !reprise
            portee.launch { services.donnees.regler(REPRISE, if (reprise) null else NON) }
        }
        Bouton(stringResource(R.string.chaines_masquees), selection.de("masquees")) { ouvrir(Route(Ecran.MASQUEES)) }
        val parental =
            if (perdus > 0) {
                stringResource(R.string.controle_a_revoir, perdus)
            } else {
                stringResource(R.string.controle_parental)
            }
        Bouton(parental, selection.de("parental")) { ouvrir(Route(Ecran.PARENTAL)) }
        Bouton(stringResource(R.string.rappel_droits), selection.de("droits")) { ouvrir(Route(Ecran.DROITS)) }
        Bouton(stringResource(R.string.ouvrir_essais), selection.de("essais")) { ouvrir(Route(Ecran.ESSAIS)) }
    }
}
