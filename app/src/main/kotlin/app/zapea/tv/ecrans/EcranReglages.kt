package app.zapea.tv.ecrans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zapea.tv.R
import app.zapea.tv.donnees.Liste
import app.zapea.tv.donnees.OUI
import app.zapea.tv.donnees.REPRISE
import kotlinx.coroutines.launch

private val LARGEUR_DES_ENTREES = 406.dp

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
        Halo(TeinteDesPages)
        val mesures = LesMesures
        val entrees: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) { Entrees(perdus, selection, ouvrir) }
        }
        val etats: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Texte(stringResource(R.string.vos_listes), taille = 18, lignes = 1, gras = true)
                EtatDesListes(listes, lues, selection, ouvrir)
            }
        }
        val defilement = if (mesures.large) Modifier else Modifier.verticalScroll(rememberScrollState())
        Column(
            modifier = Modifier.fillMaxSize().then(defilement).padding(mesures.bordsDePage),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val nom = stringResource(R.string.retour)
            LigneDuHaut(services.horloge, enLigne, selection.de("retour"), nom, retour) {
                val place = Modifier.padding(start = mesures.contour)
                Texte(stringResource(R.string.reglages), place, taille = 28, lignes = 1, gras = true)
            }
            if (mesures.large) {
                Row(horizontalArrangement = Arrangement.spacedBy(44.dp)) {
                    entrees(Modifier.width(LARGEUR_DES_ENTREES))
                    // Beaucoup de listes : la souris les fait défiler, et « Vos listes » les montre toutes.
                    etats(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 9.dp))
                }
            } else {
                entrees(Modifier)
                etats(Modifier.padding(start = mesures.contour, top = 14.dp))
            }
        }
    }
}

/** Toutes tiennent sur l'écran d'une télé, sans descendre. [perdus] : verrous sans chaîne, à revoir. */
@Composable
private fun Entrees(
    perdus: Int,
    selection: Selection,
    ouvrir: (Route) -> Unit,
) {
    val entree: @Composable (String, Icone, String, Ecran) -> Unit = { nom, icone, texte, ecran ->
        LigneDeReglage(icone, texte, selection.de(nom)) { ouvrir(Route(ecran)) }
    }
    val parental =
        if (perdus == 0) {
            stringResource(R.string.controle_parental)
        } else {
            stringResource(R.string.controle_a_revoir, perdus)
        }
    entree("vos-listes", Icone.LISTE, stringResource(R.string.vos_listes), Ecran.LISTES)
    entree("guides", Icone.GUIDE, stringResource(R.string.vos_guides), Ecran.GUIDES)
    entree("lecture", Icone.LECTURE, stringResource(R.string.lecture), Ecran.LECTURE)
    entree("masquees", Icone.MASQUEES, stringResource(R.string.chaines_masquees), Ecran.MASQUEES)
    entree("parental", Icone.CADENAS, parental, Ecran.PARENTAL)
    entree("sauvegarde", Icone.SAUVEGARDE, stringResource(R.string.sauvegarde), Ecran.SAUVEGARDE)
    entree("langue", Icone.LANGUE, stringResource(R.string.langue), Ecran.LANGUE)
    entree("a-propos", Icone.INFOS, stringResource(R.string.a_propos), Ecran.A_PROPOS)
}

/** Nom, puis état de chaque liste. [lues] : chaînes déjà lues, pour celles en cours de mise à jour. */
@Composable
private fun EtatDesListes(
    listes: List<Liste>?,
    lues: Map<Long, Int>,
    selection: Selection,
    ouvrir: (Route) -> Unit,
) {
    if (listes?.isEmpty() == true) {
        val doux = LesCouleurs.texteDoux
        Texte(stringResource(R.string.aucune_liste), Modifier.testTag("aucune-liste"), taille = 16, couleur = doux)
        Bouton(stringResource(R.string.ajouter_liste), selection.de("ajouter"), principal = true) {
            ouvrir(Route(Ecran.AJOUTER))
        }
    }
    listes.orEmpty().forEach { liste ->
        // Lu d'un trait, comme il s'affiche : le nom, puis ce qui lui arrive.
        val place = Modifier.testTag("etat-liste-${liste.id}").semantics(mergeDescendants = true) { }
        Column(place, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Texte(liste.nom, taille = 16, lignes = 1, gras = true)
            val etat = liste.enClair(lues[liste.id])
            Texte(etat, taille = 15, lignes = 3, couleur = LesCouleurs.texteDoux, interligne = 1.3f)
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
        val texte = stringResource(if (reprise) R.string.reprise_oui else R.string.reprise_non)
        Ligne(texte, selection.de("reprise"), apres = { Interrupteur(reprise) }) {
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
            Ligne(montre, selection.de(proposee.nom())) { choisir(proposee) }
        }
    }
}

private fun Langue.nom() = "langue-${name.lowercase()}"
