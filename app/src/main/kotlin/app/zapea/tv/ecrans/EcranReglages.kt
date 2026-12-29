package app.zapea.tv.ecrans

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.zapea.tv.R
import app.zapea.tv.donnees.OUI
import app.zapea.tv.donnees.REPRISE
import kotlinx.coroutines.launch

/** Tout ce qui se règle, au même endroit. */
@Composable
internal fun EcranReglages(
    services: Services,
    menu: EtatMenu,
    aller: (Principal) -> Unit,
    ouvrir: (Route) -> Unit,
    retour: () -> Unit,
) {
    val listes = listes(services)
    val lues by services.misesAJour.enCours.observer()
    val enLigne by services.enLigne.observer()
    val marques by services.donnees.marquages.observer()
    val selection = rememberSelection("vos-listes")
    var perdus by remember { mutableIntStateOf(0) }
    Effet(listes, marques) { perdus = services.donnees.nombreVerrousSansChaine() }
    AvecMenu(Principal.REGLAGES, services, menu, aller, versContenu = { selection.demander() }) {
        Page(stringResource(R.string.reglages), selection, retour, LesMesures.bords) {
            if (!enLigne) Texte(stringResource(R.string.hors_ligne), Modifier.testTag("hors-ligne"))
            Bouton(stringResource(R.string.vos_listes), selection.de("vos-listes")) { ouvrir(Route(Ecran.LISTES)) }
            if (listes?.isEmpty() == true) {
                Texte(stringResource(R.string.aucune_liste), Modifier.testTag("aucune-liste"))
                Bouton(stringResource(R.string.ajouter_liste), selection.de("ajouter")) { ouvrir(Route(Ecran.AJOUTER)) }
            }
            listes.orEmpty().forEach { liste ->
                val etat = stringResource(R.string.liste_etat, liste.nom, liste.enClair(lues[liste.id]))
                Texte(etat, Modifier.testTag("etat-liste-${liste.id}"), taille = 16)
            }
            Bouton(stringResource(R.string.vos_guides), selection.de("guides")) { ouvrir(Route(Ecran.GUIDES)) }
            Bouton(stringResource(R.string.lecture), selection.de("lecture")) { ouvrir(Route(Ecran.LECTURE)) }
            Bouton(stringResource(R.string.chaines_masquees), selection.de("masquees")) {
                ouvrir(Route(Ecran.MASQUEES))
            }
            val parental =
                if (perdus > 0) {
                    stringResource(R.string.controle_a_revoir, perdus)
                } else {
                    stringResource(R.string.controle_parental)
                }
            Bouton(parental, selection.de("parental")) { ouvrir(Route(Ecran.PARENTAL)) }
            Bouton(stringResource(R.string.sauvegarde), selection.de("sauvegarde")) { ouvrir(Route(Ecran.SAUVEGARDE)) }
            Bouton(stringResource(R.string.langue), selection.de("langue")) { ouvrir(Route(Ecran.LANGUE)) }
            Bouton(stringResource(R.string.a_propos), selection.de("a-propos")) { ouvrir(Route(Ecran.A_PROPOS)) }
        }
    }
}

@Composable
fun EcranLecture(
    services: Services,
    retour: () -> Unit,
) {
    val portee = rememberPortee()
    val selection = rememberSelection("reprise")
    var reprise by remember { mutableStateOf(false) }
    Effet(Unit) { reprise = services.donnees.reglage(REPRISE) == OUI }
    Page(stringResource(R.string.lecture), selection, retour) {
        val texte = if (reprise) R.string.reprise_oui else R.string.reprise_non
        Bouton(stringResource(texte), selection.de("reprise")) {
            reprise = !reprise
            portee.launch { services.donnees.regler(REPRISE, if (reprise) OUI else null) }
        }
    }
}

@Composable
fun EcranLangue(
    langue: Langue,
    choisir: (Langue) -> Unit,
    retour: () -> Unit,
) {
    val selection = rememberSelection(langue.nom())
    Page(stringResource(R.string.langue), selection, retour) {
        Langue.entries.forEach { proposee ->
            // Chaque langue s'écrit dans la sienne, pour être reconnue depuis n'importe laquelle.
            val texte =
                when (proposee) {
                    Langue.TELE -> stringResource(R.string.langue_tele)
                    Langue.FRANCAIS -> "Français"
                    Langue.ANGLAIS -> "English"
                }
            val montre = if (proposee == langue) stringResource(R.string.choix_actif, texte) else texte
            Bouton(montre, selection.de(proposee.nom())) { choisir(proposee) }
        }
    }
}

private fun Langue.nom() = "langue-${name.lowercase()}"
