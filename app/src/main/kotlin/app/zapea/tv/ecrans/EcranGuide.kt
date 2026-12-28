package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.Cadre
import app.zapea.coeur.guide.Case
import app.zapea.coeur.guide.EtatGuides
import app.zapea.coeur.guide.JOUR_MS
import app.zapea.coeur.guide.Position
import app.zapea.coeur.guide.etatDesGuides
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.GuideSuivi
import app.zapea.tv.lecture.Regard
import kotlinx.coroutines.flow.collectLatest

private const val DEMI_HEURE = 1_800_000L
private const val JOURS_A_VENIR = 3
private const val JOURS_PASSES = 7

/** Grille du guide, ouverte sur [depart] à l'heure actuelle. La vidéo continue derrière. */
@Composable
internal fun EcranGuide(
    services: Services,
    etendue: Etendue,
    depart: Chaine?,
    enLigne: Boolean,
    regarder: (Regard) -> Unit,
    ouvrir: (Route) -> Unit,
    fermer: () -> Unit,
) {
    val donnees = services.donnees
    val marques by donnees.marquages.collectAsState()
    val listes by donnees.changements.collectAsState()
    val charges by donnees.guides.changements.collectAsState()
    val verrouillee = stringResource(R.string.chaine_verrouillee)
    var etat by remember { mutableStateOf<EtatGuide?>(null) }
    // La chaîne est gardée avec : une mise à jour pourrait en mettre une autre à sa place.
    var vise by remember { mutableStateOf<ProgrammeVise?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(marques, listes) {
        // La chaîne du panneau ouvert vient peut-être d'être verrouillée.
        if (vise != null) {
            vise = null
            focus.requestFocus()
        }
    }
    LaunchedEffect(marques, listes, charges) {
        val favoris = etendue.liste == null
        val nombre =
            if (favoris) donnees.nombreFavoris() else donnees.nombreChaines(etendue.liste ?: 0, etendue.groupe)
        val avant = etat
        val source = SourceGuideBase(donnees, etendue, nombre, verrouillee, services.horloge)
        val maintenant = services.horloge()
        val rond = maintenant - Math.floorMod(maintenant, DEMI_HEURE)
        val cadre = avant?.cadre ?: Cadre(debut = rond - JOURS_PASSES * JOUR_MS, fin = rond + JOURS_A_VENIR * JOUR_MS)
        // La liste a pu changer : la chaîne choisie est retrouvée, pas seulement son rang.
        val suivie = avant?.let { (it.source as SourceGuideBase).chaine(it.position.ligne) } ?: depart
        val actuelle = suivie?.let { donnees.actuelle(it) }
        val rang = actuelle?.let { donnees.rang(it, etendue.groupe, favoris) } ?: avant?.position?.ligne ?: 0
        val ligne = rang.coerceIn(0, maxOf(0, nombre - 1))
        val ouverte = cadre.ouvrir(nombre, ligne, maintenant)
        val position = avant?.position?.let { ouverte.copy(instant = it.instant, fenetre = it.fenetre) } ?: ouverte
        source.charger(position, cadre)
        etat = EtatGuide(cadre, source, position)
    }
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(FondVoile)
                .padding(horizontal = 48.dp, vertical = 27.dp)
                .testTag("ecran-guide"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val maintenant = { etat?.revenirAMaintenant(services.horloge()) }
        EnTete(services, enLigne, ouvrir, fermer, { maintenant() }) { ecart -> etat?.changerJour(ecart) }
        val courant = etat
        if (courant != null && courant.source.nombre > 0) {
            Contenu(
                services = services,
                etat = courant,
                focus = focus,
                modifier = Modifier.weight(1f),
            ) { position, case ->
                val chaine = (courant.source as SourceGuideBase).chaine(position.ligne)
                val enCours = services.horloge() in case.debut until case.fin
                val regard = chaine?.let { Regard(it, etendue.groupe, etendue.liste == null) }
                if (regard != null && enCours) {
                    regarder(regard)
                } else if (regard != null) {
                    val programme = case.programme
                    val debut = programme?.debut ?: case.debut
                    vise = ProgrammeVise(regard, debut, programme?.fin ?: case.fin, programme?.titre)
                }
            }
        } else if (courant != null) {
            Texte(stringResource(R.string.aucune_chaine), Modifier.testTag("guide-sans-chaine"))
        }
    }
    vise?.let { choisi ->
        val fermerPanneau = {
            vise = null
            focus.requestFocus()
        }
        PanneauProgramme(choisi, services.horloge(), regarder, { fermerPanneau() }) {
            etat?.revenirAMaintenant(services.horloge())
            fermerPanneau()
        }
    }
}

@Composable
private fun Contenu(
    services: Services,
    etat: EtatGuide,
    focus: FocusRequester,
    modifier: Modifier,
    choisir: (Position, Case) -> Unit,
) {
    val source = etat.source as SourceGuideBase
    LaunchedEffect(etat) { snapshotFlow { etat.position }.collectLatest { source.charger(it, etat.cadre) } }
    val case = etat.choisie
    val chaine = source.chaine(etat.position.ligne)
    val instant = maxOf(case.debut, case.programme?.debut ?: case.debut)
    val fiche =
        rememberFiche(chaine?.id to instant, services) {
            chaine?.let { services.programmes.fiche(it.id, instant) }
        }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GrilleGuide(etat, Modifier.fillMaxWidth().weight(1f), focus, choisir)
        val hauteur = Modifier.fillMaxWidth().heightIn(min = 90.dp)
        FicheProgramme(fiche, chaine?.verrouillee == true, hauteur, lignes = 2)
    }
}

@Composable
private fun EnTete(
    services: Services,
    enLigne: Boolean,
    ouvrir: (Route) -> Unit,
    fermer: () -> Unit,
    maintenant: () -> Unit,
    changerJour: (Int) -> Unit,
) {
    val selection = rememberSelection("guide-maintenant")
    val charges by services.programmes.changements.collectAsState()
    val enCours by services.guides.enCours.collectAsState()
    var suivis by remember { mutableStateOf<List<GuideSuivi>?>(null) }
    LaunchedEffect(charges) { suivis = services.programmes.suivis() }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Texte(stringResource(R.string.guide_titre), taille = 24)
        Bouton(stringResource(R.string.guide_maintenant), selection.de("guide-maintenant"), action = maintenant)
        Bouton(stringResource(R.string.jour_avant), selection.de("jour-avant")) { changerJour(-1) }
        Bouton(stringResource(R.string.jour_apres), selection.de("jour-apres")) { changerJour(1) }
        Bouton(stringResource(R.string.vos_guides), selection.de("vos-guides")) { ouvrir(Route(Ecran.GUIDES)) }
        Bouton(stringResource(R.string.retour), selection.de("fermer"), action = fermer)
        val lus = suivis
        if (lus != null) {
            val historiques = lus.map { it.historique }
            val dates = historiques.mapNotNull { it.importee }
            val texte =
                when (etatDesGuides(historiques, enCours.isNotEmpty(), services.horloge())) {
                    EtatGuides.ABSENT -> stringResource(R.string.guide_absent)
                    EtatGuides.CHARGEMENT -> stringResource(R.string.guide_chargement)
                    EtatGuides.ANCIEN -> stringResource(R.string.guide_ancien, jour(dates.min()))
                    EtatGuides.PRET -> null
                }
            if (texte != null) Texte(texte, Modifier.testTag("guide-etat"))
        }
        if (!enLigne) Texte(stringResource(R.string.hors_ligne), Modifier.testTag("hors-ligne"))
    }
}
