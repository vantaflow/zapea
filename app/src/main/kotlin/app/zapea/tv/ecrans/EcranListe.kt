package app.zapea.tv.ecrans

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.zapea.coeur.secrets.Acces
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
        LaunchedEffect(Unit) { retour() }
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
    val portee = rememberCoroutineScope()
    val lues by services.misesAJour.enCours.collectAsState()
    val selection = rememberSelection("mettre-a-jour")
    var nom by remember(liste.nom) { mutableStateOf(liste.nom) }
    Page(liste.nom, selection, retour) {
        Texte(liste.enClair(lues[liste.id]))
        val echec = liste.historique.echec
        if (echec != null && liste.id !in lues) Texte(stringResource(R.string.cause, stringResource(texteEchec(echec))))
        if (liste.ignorees > 0) Texte(stringResource(R.string.ignorees, liste.ignorees))
        MiseAJour(liste, liste.id in lues, services, selection)
        val renommer: () -> Unit = { portee.launch { services.donnees.renommer(liste.id, nom) } }
        Champ(ReglageChamp("nom", R.string.renommer, "active"), nom, selection, renommer) { nom = it }
        val bascule = if (liste.active) R.string.desactiver else R.string.activer
        Bouton(stringResource(bascule), selection.de("active")) {
            portee.launch {
                if (liste.active) services.guides.annulerListe(liste.id)
                services.donnees.activer(liste.id, !liste.active)
            }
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
) {
    val contexte = LocalContext.current
    val portee = rememberCoroutineScope()
    var message by remember { mutableStateOf<Int?>(null) }
    message?.let { Texte(stringResource(it), Modifier.testTag("message")) }
    when {
        enCours ->
            Bouton(stringResource(R.string.arreter), selection.de("mettre-a-jour")) {
                portee.launch { services.misesAJour.annuler(liste.id) }
            }
        // Un fichier n'a pas d'adresse où retourner : il est redemandé.
        liste.type == TypeListe.FICHIER ->
            ChoixFichier(choisi = false, selection) { uri: Uri? ->
                message = R.string.sans_fichier.takeIf { uri == null }
                if (uri != null) {
                    // Répare aussi une liste dont la clé a été perdue.
                    portee.launch {
                        val contenu = { ouvrirFichier(contexte, uri) }
                        val gardee = services.misesAJour.ressaisir(liste.id, Acces.Fichier, contenu)
                        if (!gardee) message = R.string.echec_enregistrement
                    }
                }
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
    val portee = rememberCoroutineScope()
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
