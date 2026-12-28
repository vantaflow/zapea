package app.zapea.tv.ecrans

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Liste
import kotlinx.coroutines.launch

@Composable
fun EcranListe(
    id: Long,
    services: Services,
    ouvrir: (Route) -> Unit,
    retour: () -> Unit,
) {
    val listes = listes(services) ?: return
    val liste = listes.firstOrNull { it.id == id }
    if (liste == null) {
        Effet(Unit) { retour() }
        return
    }
    var suppression by remember { mutableStateOf(false) }
    if (suppression) {
        Suppression(liste, services) { suppression = false }
    } else {
        Actions(liste, services, ouvrir, retour) { suppression = true }
    }
}

@Composable
private fun Actions(
    liste: Liste,
    services: Services,
    ouvrir: (Route) -> Unit,
    retour: () -> Unit,
    supprimer: () -> Unit,
) {
    val portee = rememberPortee()
    val lues by services.misesAJour.enCours.collectAsState()
    val selection = rememberSelection("mettre-a-jour")
    var nom by remember(liste.nom) { mutableStateOf(liste.nom) }
    val films = services.donnees.films
    val changement by films.changements.collectAsState()
    var surplus by remember { mutableIntStateOf(0) }
    Effet(changement) { surplus = films.surplus(liste.id) }
    Page(liste.nom, selection, retour) {
        Texte(liste.enClair(lues[liste.id]))
        val echec = liste.historique.echec
        if (echec != null && liste.id !in lues) Texte(stringResource(R.string.cause, stringResource(texteEchec(echec))))
        if (liste.ignorees > 0) Texte(stringResource(R.string.ignorees, liste.ignorees))
        if (surplus > 0) Texte(stringResource(R.string.films_surplus, surplus), Modifier.testTag("films-surplus"))
        MiseAJour(liste, liste.id in lues, services, selection, ouvrir)
        val renommer: () -> Unit = { portee.launch { services.donnees.renommer(liste.id, nom) } }
        Champ(ReglageChamp("nom", R.string.renommer, "active"), nom, selection, renommer) { nom = it }
        val bascule = if (liste.active) R.string.desactiver else R.string.activer
        Bouton(stringResource(bascule), selection.de("active")) {
            portee.launch { services.misesAJour.activer(liste.id, !liste.active) }
        }
        if (liste.type != TypeListe.FICHIER) {
            Bouton(stringResource(R.string.ressaisir), selection.de("ressaisir")) {
                ouvrir(Route(Ecran.SAISIE, liste.id, liste.type))
            }
        }
        Bouton(stringResource(R.string.supprimer), selection.de("supprimer"), action = supprimer)
    }
}

@Composable
private fun MiseAJour(
    liste: Liste,
    enCours: Boolean,
    services: Services,
    selection: Selection,
    ouvrir: (Route) -> Unit,
) {
    val portee = rememberPortee()
    when {
        enCours ->
            Bouton(stringResource(R.string.arreter), selection.de("mettre-a-jour")) {
                portee.launch { services.misesAJour.annuler(liste.id) }
            }
        // Un fichier n'a pas d'adresse où retourner : il est redemandé, ce qui répare aussi une clé perdue.
        liste.type == TypeListe.FICHIER ->
            Bouton(stringResource(R.string.choisir_fichier), selection.de("mettre-a-jour")) {
                ouvrir(Route(Ecran.SAISIE, liste.id, TypeListe.FICHIER))
            }
        else -> {
            // Le bouton reste choisi hors ligne : le retirer ferait sauter la sélection.
            val enLigne by services.enLigne.collectAsState()
            val texte = if (enLigne) R.string.mettre_a_jour else R.string.mise_a_jour_hors_ligne
            Bouton(stringResource(texte), selection.de("mettre-a-jour")) {
                if (enLigne) services.misesAJour.lancer(liste.id)
            }
        }
    }
}

@Composable
private fun Suppression(
    liste: Liste,
    services: Services,
    annuler: () -> Unit,
) {
    val portee = rememberPortee()
    val selection = rememberSelection("annuler")
    var demande by remember { mutableStateOf(false) }
    val supprimer: (Accord?) -> Unit = { accord ->
        // Refusé s'il reste un verrou quelque part : le code est alors demandé.
        portee.launch { demande = !services.misesAJour.supprimer(liste.id, accord) }
    }
    EnArrierePlan { demande = false }
    Page(stringResource(R.string.confirmer_suppression, liste.nom), selection) {
        if (demande) {
            DemanderCode(services.parental, annuler, supprimer)
        } else {
            Bouton(stringResource(R.string.annuler), selection.de("annuler"), action = annuler)
            Bouton(stringResource(R.string.supprimer), selection.de("confirmer")) { supprimer(null) }
        }
    }
}
