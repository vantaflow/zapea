package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.Cadre
import app.zapea.coeur.guide.Case
import app.zapea.coeur.guide.EtatGuides
import app.zapea.coeur.guide.JOURS_A_VENIR
import app.zapea.coeur.guide.JOURS_PASSES_MAX
import app.zapea.coeur.guide.JOUR_MS
import app.zapea.coeur.guide.Position
import app.zapea.coeur.guide.etatDesGuides
import app.zapea.coeur.listes.Historique
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.GuideSuivi
import app.zapea.tv.lecture.Regard
import kotlinx.coroutines.flow.collectLatest

private const val DEMI_HEURE = 1_800_000L
private const val PREMIER_BOUTON = "guide-maintenant"
private const val TAILLE = 15
private val COTE_DE_LIGNE = 32.dp

/** Grille du guide, ouverte sur [depart] à l'heure actuelle. La vidéo continue derrière. */
@Composable
internal fun EcranGuide(
    services: Services,
    menu: EtatMenu,
    aller: (Principal) -> Unit,
    etendue: Etendue,
    depart: Chaine?,
    enLigne: Boolean,
    regarder: (Regard) -> Unit,
    ouvrir: (Route) -> Unit,
    fermer: () -> Unit,
) {
    val donnees = services.donnees
    val marques by donnees.marquages.observer()
    val listes by donnees.changements.observer()
    val charges by donnees.guides.changements.observer()
    val verrouillee = stringResource(R.string.chaine_verrouillee)
    var etat by remember { mutableStateOf<EtatGuide?>(null) }
    // La chaîne est gardée avec : une mise à jour pourrait en mettre une autre à sa place.
    var vise by remember { mutableStateOf<ProgrammeVise?>(null) }
    val focus = remember { FocusRequester() }
    Effet(marques, listes) {
        // La chaîne du panneau ouvert vient peut-être d'être verrouillée.
        if (vise != null) {
            vise = null
            focus.requestFocus()
        }
    }
    Effet(marques, listes, charges) {
        val favoris = etendue.liste == null
        val nombre =
            if (favoris) donnees.nombreFavoris() else donnees.nombreChaines(etendue.liste ?: 0, etendue.groupe)
        val avant = etat
        val source = SourceGuideBase(donnees, etendue, nombre, verrouillee, services.horloge)
        val maintenant = services.horloge()
        val rond = maintenant - Math.floorMod(maintenant, DEMI_HEURE)
        val premier = rond - JOURS_PASSES_MAX * JOUR_MS
        val cadre = avant?.cadre ?: Cadre(debut = premier, fin = rond + JOURS_A_VENIR * JOUR_MS)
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
    val choisir: (Position, Case) -> Unit = { position, case ->
        val chaine = (etat?.source as? SourceGuideBase)?.chaine(position.ligne)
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
    val boutons = rememberSelection(PREMIER_BOUTON)
    AvecMenu(
        ici = Principal.GUIDE,
        services = services,
        menu = menu,
        aller = aller,
        versContenu = { if ((etat?.source?.nombre ?: 0) > 0) focus.demander() else boutons.demander() },
        fond = Modifier.background(LesCouleurs.voile),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(LesMesures.bordsDePage)
                    .testTag("ecran-guide"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val maintenant = { etat?.revenirAMaintenant(services.horloge()) }
            EnTete(services, boutons, enLigne, ouvrir, fermer, { maintenant() }) { ecart -> etat?.changerJour(ecart) }
            val courant = etat
            if (courant != null && courant.source.nombre > 0) {
                val haut = boutons.demandeur(PREMIER_BOUTON)
                Contenu(services, courant, focus, haut, Modifier.weight(1f), choisir)
            } else if (courant != null) {
                val place = Modifier.padding(start = LesMesures.contour).testTag("guide-sans-chaine")
                Texte(stringResource(R.string.aucune_chaine), place, taille = 28, gras = true)
            }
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

/** [haut] : premier bouton. Une flèche vers le haut puis une vers la gauche mènent au menu. */
@Composable
private fun Contenu(
    services: Services,
    etat: EtatGuide,
    focus: FocusRequester,
    haut: FocusRequester,
    modifier: Modifier,
    choisir: (Position, Case) -> Unit,
) {
    val source = etat.source as SourceGuideBase
    Effet(etat) { snapshotFlow { etat.position }.collectLatest { source.charger(it, etat.cadre) } }
    val case = etat.choisie
    val chaine = source.chaine(etat.position.ligne)
    val instant = case.debut
    val fiche =
        rememberFiche(chaine?.id to instant, services) {
            chaine?.let { services.programmes.fiche(it.id, instant) }
        }
    val logo: @Composable (Int, Dp) -> Unit = { ligne, cote ->
        val sienne = source.chaine(ligne)
        val image = sienne?.let { rememberLogo(it, services.logos) }
        Tuile(sienne?.nom.orEmpty(), image, cote)
    }
    Column(modifier.padding(horizontal = LesMesures.contour), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val nom = source.nom(etat.position.ligne)
        val horaire = case.programme?.horaire()
        val situe = if (horaire == null) nom else stringResource(R.string.avec_point, nom, horaire)
        ProgrammeEnGrand(etat.titreChoisi(), situe, fiche?.actuel?.resume) { cote ->
            key(chaine?.id) { logo(etat.position.ligne, cote) }
        }
        GrilleGuide(
            etat = etat,
            modifier = Modifier.fillMaxWidth().weight(1f).focusProperties { up = haut },
            focus = focus,
            logo = { ligne -> logo(ligne, COTE_DE_LIGNE) },
            maintenant = rememberMaintenant(services.horloge),
            choisir = choisir,
        )
    }
}

@Composable
private fun EnTete(
    services: Services,
    selection: Selection,
    enLigne: Boolean,
    ouvrir: (Route) -> Unit,
    fermer: () -> Unit,
    maintenant: () -> Unit,
    changerJour: (Int) -> Unit,
) {
    val charges by services.programmes.changements.observer()
    val enCours by services.guides.enCours.observer()
    var suivis by remember { mutableStateOf<List<GuideSuivi>?>(null) }
    Effet(charges) { suivis = services.programmes.suivis() }
    // Hors ligne se dit plus bas : à côté de ces boutons, il en ferait passer un à la ligne.
    LigneDuHaut(services.horloge, true, selection.de("fermer"), stringResource(R.string.fermer), fermer) {
        Bouton(stringResource(R.string.guide_maintenant), selection.de(PREMIER_BOUTON), TAILLE, action = maintenant)
        Bouton(stringResource(R.string.jour_avant), selection.de("jour-avant"), TAILLE) { changerJour(-1) }
        Bouton(stringResource(R.string.jour_apres), selection.de("jour-apres"), TAILLE) { changerJour(1) }
        Bouton(stringResource(R.string.vos_guides), selection.de("vos-guides"), TAILLE) { ouvrir(Route(Ecran.GUIDES)) }
    }
    val etat = suivis?.let { lus -> etatEnClair(lus.map { it.historique }, enCours.isNotEmpty(), services.horloge()) }
    if (etat == null && enLigne) return
    val place = Modifier.padding(start = LesMesures.contour)
    Row(place, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (!enLigne) HorsLigne()
        if (etat != null) {
            val doux = LesCouleurs.texteDoux
            Texte(etat, Modifier.testTag("guide-etat"), taille = 16, lignes = 2, couleur = doux)
        }
    }
}

/** Ce qu'il faut savoir du guide ; nul quand il est à jour. */
@Composable
private fun etatEnClair(
    historiques: List<Historique>,
    enCours: Boolean,
    maintenant: Long,
): String? =
    when (etatDesGuides(historiques, enCours, maintenant)) {
        EtatGuides.ABSENT -> stringResource(R.string.guide_absent)
        EtatGuides.CHARGEMENT -> stringResource(R.string.guide_chargement)
        EtatGuides.ANCIEN -> {
            val dates = historiques.mapNotNull { it.importee }
            stringResource(R.string.guide_ancien, jour(dates.min()))
        }
        EtatGuides.PRET -> null
    }
