package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.Fiche
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Regard
import app.zapea.tv.lecture.Vision
import app.zapea.tv.listes.Logos
import kotlinx.coroutines.delay

private const val REPOS_FOND_MS = 200L

/** La liste ne prend jamais plus de la moitié gauche de l'écran. */
private val LARGEUR_LISTE = 358.dp
private val LARGEUR_RESUME = 392.dp

/** Part de l'écran où le voile de la liste commence à s'effacer. */
private const val DEBUT_DE_L_IMAGE = 0.473f

/** Endroit du grand logo, en parts de l'écran, quand aucune vidéo n'est ouverte. */
private const val LOGO_X = 0.592f
private const val LOGO_Y = 0.32f

/** Ce que l'on fait depuis la liste des chaînes. */
internal class ActionsChaines(
    val regarder: (Regard) -> Unit,
    /** Vrai si la touche OK est encore maintenue. */
    val agir: (Cible, clavier: Boolean) -> Unit,
    val ouvrir: (Ecran) -> Unit,
    val aller: (Principal) -> Unit,
    /** Ferme la liste, sur la vidéo ouverte derrière. */
    val revenir: () -> Unit,
)

/**
 * Liste des chaînes, sur la moitié gauche. [vision] : la vidéo ouverte continue à droite, intacte ; sans elle, le
 * programme choisi s'y lit. [lues] : faux juste après l'ouverture, quand on ne sait pas encore s'il y a des chaînes.
 */
@Composable
internal fun EcranChaines(
    chaines: EtatChaines,
    lues: Boolean,
    services: Services,
    menu: EtatMenu,
    vision: Vision?,
    enLigne: Boolean,
    actions: ActionsChaines,
) {
    val vide = lues && chaines.rayons.isEmpty()
    val focus = remember { FocusRequester() }
    val selection = rememberSelection("ajouter")
    Effet(vide) { if (vide) selection.viser("ajouter") }
    val image = (vision?.etat as? EtatLecture.Image)?.ratio ?: 0f
    val mesures = LesMesures
    AvecMenu(
        ici = Principal.CHAINES,
        services = services,
        menu = menu,
        aller = actions.aller,
        versContenu = { if (vide) selection.demander() else focus.demander() },
    ) {
        val chaine = chaines.choisie?.takeIf { chaines.dansChaines }
        val fiche =
            rememberFiche(chaine?.id, services) { instant ->
                chaine?.let { services.programmes.fiche(it.id, instant) }
            }
        if (image > 0f) {
            VoileDeLaListe(mesures.large)
        } else {
            FondDeLaListe(chaine)
            if (chaine != null && mesures.large) Resume(chaine, fiche, services.logos)
        }
        if (vision != null && mesures.large) ZoneDeLaVideo(actions.revenir)
        Column(
            modifier =
                Modifier
                    .fillMaxHeight()
                    .padding(start = mesures.contenu - DEBORD, top = mesures.haut, bottom = mesures.haut)
                    .then(if (mesures.large) Modifier.width(LARGEUR_LISTE) else Modifier.fillMaxWidth())
                    .padding(end = if (mesures.large) 0.dp else mesures.marge - DEBORD),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!enLigne && !mesures.large) HorsLigne()
            when {
                !lues -> Texte(stringResource(R.string.chargement), Modifier.testTag("chaines-attente"))
                vide -> SansListe(selection, actions.ouvrir)
                else -> {
                    Effet(Unit) {
                        withFrameNanos { }
                        focus.requestFocus()
                    }
                    val regardee = vision?.regard?.enVue()
                    GrilleChaines(chaines, services, fiche, regardee, focus, actions.agir, actions.regarder)
                }
            }
        }
        if (mesures.large) EnHautADroite(services, image > 0f, enLigne, mesures)
        if (vision != null) CeQueLOnRegarde(vision, services.logos, actions.revenir)
    }
}

@Composable
private fun SansListe(
    selection: Selection,
    ouvrir: (Ecran) -> Unit,
) {
    val titre = Modifier.padding(start = DEBORD).testTag("aucune-chaine")
    Texte(stringResource(R.string.aucune_chaine), titre, taille = 28, gras = true)
    Box(Modifier.padding(start = DEBORD - LesMesures.contour)) {
        Bouton(stringResource(R.string.ajouter_liste), selection.de("ajouter"), principal = true) {
            ouvrir(Ecran.AJOUTER)
        }
    }
}

/** Sur un petit écran, la liste prend toute la largeur : son voile aussi. */
@Composable
private fun VoileDeLaListe(large: Boolean) {
    val couleurs = LesCouleurs
    Spacer(
        Modifier.fillMaxSize().calque().drawWithCache {
            val voile = Brush.horizontalGradient(*SOUS_LA_LISTE.couleurs(couleurs.fond))
            onDrawBehind { if (large) drawRect(voile) else drawRect(couleurs.voile) }
        },
    )
}

/** Sans image : les couleurs de la chaîne choisie, une fois la sélection posée. */
@Composable
private fun FondDeLaListe(chaine: Chaine?) {
    val nom = if (chaine == null) stringResource(R.string.nom_application) else chaine.nom
    val pose by rememberLu(nom, nom) {
        delay(REPOS_FOND_MS)
        value = nom
    }
    // Verrouillée à l'instant, sa couleur ne doit pas rester.
    FondVedette(if (nom.isEmpty()) nom else pose, image = false, bas = 1f, centreX = LOGO_X, centreY = LOGO_Y)
}

/** Horaire et résumé de la chaîne choisie, à la place de l'image. Verrouillée, elle ne montre que son cadenas. */
@Composable
private fun BoxScope.Resume(
    chaine: Chaine,
    fiche: Fiche?,
    logos: Logos,
) {
    val actuel = fiche?.actuel?.takeIf { !chaine.verrouillee }
    Column(Modifier.fillMaxSize().padding(start = 520.dp, end = LesMesures.marge)) {
        // Le logo garde sa place, au centre des ondes, que le résumé soit long ou absent.
        Spacer(Modifier.weight(0.23f))
        Column(Modifier.weight(0.77f).widthIn(max = LARGEUR_RESUME)) {
            Tuile(chaine.nom, rememberLogo(chaine, logos, grand = true), 96.dp)
            if (actuel != null) {
                val horaire = actuel.programme.horaire()
                Texte(horaire, Modifier.padding(top = 22.dp).testTag("fiche-horaire"), taille = 16, gras = true)
                val resume = actuel.resume
                if (resume != null) {
                    val place = Modifier.padding(top = 8.dp).testTag("fiche-resume")
                    Texte(resume, place, taille = 16, lignes = 7, interligne = 1.35f)
                }
            }
        }
    }
}

/** Un clic sur l'image referme la liste. Les flèches n'y vont pas : elles ont Retour. */
@Composable
private fun BoxScope.ZoneDeLaVideo(revenir: () -> Unit) {
    val nom = stringResource(R.string.retour_video)
    Box(
        Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .fillMaxWidth(1f - DEBUT_DE_L_IMAGE)
            .focusProperties { canFocus = false }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = revenir)
            .semantics { contentDescription = nom }
            .testTag("retour-video"),
    )
}

@Composable
private fun BoxScope.EnHautADroite(
    services: Services,
    surImage: Boolean,
    enLigne: Boolean,
    mesures: Mesures,
) {
    val place = Modifier.align(Alignment.TopEnd).padding(top = mesures.haut - 6.dp, end = mesures.marge - 14.dp)
    Row(place, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (!enLigne) Pastille { HorsLigne() }
        Horloge(rememberMaintenant(services.horloge), surImage)
    }
}

@Composable
private fun HorsLigne() =
    Texte(stringResource(R.string.hors_ligne), Modifier.testTag("hors-ligne"), taille = 16, lignes = 1)

/** Nom de la chaîne ouverte ; sans son image, ce qui lui arrive. Un clic y revient. */
@Composable
private fun BoxScope.CeQueLOnRegarde(
    vision: Vision,
    logos: Logos,
    revenir: () -> Unit,
) {
    val mesures = LesMesures
    val chaine = vision.regard.chaine
    val dessus = if (vision.etat is EtatLecture.Image) stringResource(R.string.vous_regardez) else null
    Row(
        modifier =
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = mesures.marge, bottom = mesures.haut)
                .widthIn(max = if (mesures.large) 372.dp else 300.dp)
                .clip(FormeRonde)
                .background(LesCouleurs.panneau)
                .focusProperties { canFocus = false }
                .clickable(onClick = revenir)
                .testTag("vous-regardez")
                .padding(start = 8.dp, top = 7.dp, end = 17.dp, bottom = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tuile(chaine.nom, rememberLogo(chaine, logos), 30.dp)
        if (dessus != null) Texte(dessus, taille = 14, lignes = 1)
        Texte(chaine.nomLisible(), Modifier.weight(1f, fill = false), taille = 14, lignes = 1, gras = true)
        if (dessus == null) {
            Texte(messageLecture(vision.etat), Modifier.weight(1f, fill = false), taille = 14, lignes = 2)
        }
    }
}
