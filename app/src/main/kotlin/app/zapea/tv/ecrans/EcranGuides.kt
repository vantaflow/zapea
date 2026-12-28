package app.zapea.tv.ecrans

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.accesM3u
import app.zapea.tv.R
import app.zapea.tv.donnees.GuideSuivi
import app.zapea.tv.listes.BilanGuides
import kotlinx.coroutines.launch

/** État de chaque guide, et ajout d'une adresse. Celle d'un guide annoncé par une liste n'est jamais montrée. */
@Composable
fun EcranGuides(
    services: Services,
    retour: () -> Unit,
) {
    val selection = rememberSelection("guide-adresse")
    val portee = rememberCoroutineScope()
    val changement by services.programmes.changements.collectAsState()
    val enCours by services.guides.enCours.collectAsState()
    val listes = listes(services).orEmpty()
    var suivis by remember { mutableStateOf<List<GuideSuivi>>(emptyList()) }
    LaunchedEffect(changement, listes) { suivis = services.programmes.suivis() }
    Page(stringResource(R.string.vos_guides), selection, retour) {
        if (suivis.isEmpty()) Texte(stringResource(R.string.guide_absent), Modifier.testTag("sans-guide"))
        suivis.forEach { guide ->
            val nom = listes.firstOrNull { it.id == guide.liste }?.nom ?: stringResource(R.string.guide_ajoute)
            Texte(guide.enClair(nom, enCours[guide.id]), Modifier.testTag("etat-guide-${guide.id}"))
            Bouton(stringResource(R.string.mettre_a_jour), selection.de("charger-guide-${guide.id}")) {
                services.guides.lancer(guide.id)
            }
            if (guide.liste == null) {
                Bouton(stringResource(R.string.guide_retirer), selection.de("retirer-guide-${guide.id}")) {
                    portee.launch { services.guides.retirer(guide.id) }
                }
            }
        }
        AjoutGuide(services, selection)
    }
}

@Composable
private fun AjoutGuide(
    services: Services,
    selection: Selection,
) {
    val portee = rememberCoroutineScope()
    var adresse by remember { mutableStateOf("") }
    var occupe by remember { mutableStateOf(false) }
    var bilan by remember { mutableStateOf<BilanGuides?>(null) }
    EcranProtege()
    Champ(ReglageChamp("guide-adresse", R.string.guide_adresse, "guide-tester"), adresse, selection) { adresse = it }
    val texte = if (occupe) stringResource(R.string.guide_chargement) else bilan?.enClair()
    if (texte != null) Texte(texte, Modifier.testTag("guide-bilan"))

    fun essayer(enregistrer: Boolean) {
        val lien = accesM3u(adresse)?.adresse
        if (lien == null || occupe) return
        occupe = true
        portee.launch {
            val lu = services.guides.tester(lien)
            bilan = lu
            occupe = false
            if (enregistrer && lu is BilanGuides.Reussi) {
                val ajoute = services.guides.ajouter(lien)
                if (ajoute == null) {
                    bilan = BilanGuides.Echec(CauseEchec.ENREGISTREMENT)
                } else {
                    adresse = ""
                    services.guides.lancer(ajoute)
                }
            }
        }
    }
    Bouton(stringResource(R.string.tester), selection.de("guide-tester")) { essayer(enregistrer = false) }
    Bouton(stringResource(R.string.enregistrer), selection.de("guide-enregistrer")) { essayer(enregistrer = true) }
}

@Composable
private fun GuideSuivi.enClair(
    nom: String,
    lus: Int?,
): String {
    val echec = historique.echec
    val importe = historique.importee
    val etat =
        when {
            lus != null -> stringResource(R.string.guide_en_cours, lus)
            echec != null -> stringResource(texteEchecGuide(echec))
            importe != null -> stringResource(R.string.guide_charge, programmes, jour(importe))
            else -> stringResource(R.string.guide_jamais)
        }
    return stringResource(R.string.liste_etat, nom, etat)
}

@Composable
private fun BilanGuides.enClair(): String =
    when (this) {
        is BilanGuides.Reussi -> stringResource(R.string.guide_trouves, programmes)
        is BilanGuides.Echec -> stringResource(texteEchecGuide(raison))
    }

private fun texteEchecGuide(cause: CauseEchec): Int =
    when (cause) {
        CauseEchec.PAS_UNE_LISTE -> R.string.guide_faux
        CauseEchec.TROP_GROS -> R.string.guide_trop_gros
        CauseEchec.VIDE -> R.string.guide_vide
        else -> texteEchec(cause)
    }
