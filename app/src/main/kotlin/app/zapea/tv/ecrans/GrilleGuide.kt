package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.Cadre
import app.zapea.coeur.guide.Case
import app.zapea.coeur.guide.JOUR_MS
import app.zapea.coeur.guide.Motif
import app.zapea.coeur.guide.Position
import app.zapea.coeur.guide.Sens
import app.zapea.coeur.guide.SourceGuide
import app.zapea.coeur.guide.repere
import app.zapea.tv.R
import java.util.TimeZone

private const val MINUTE = 60_000L
private const val SANS_TEXTE = 5 * MINUTE
private const val LARGEUR_CHOISIE = 6 * MINUTE

/** Les heures, puis la pastille du repère. */
private val HAUTEUR_HEURES = 23.dp
private val HAUT_DU_REPERE = 19.dp
private val ENTRE_CASES = 2.dp

/** Position courante. Deux touches reçues dans la même image partent toujours de la dernière position. */
@Stable
class EtatGuide(
    val cadre: Cadre,
    val source: SourceGuide,
    depart: Position,
) {
    var position by mutableStateOf(depart)
        private set

    val choisie: Case get() = cadre.caseChoisie(source, position)

    /** Faux quand le bord est atteint. */
    fun deplacer(sens: Sens): Boolean {
        val avant = position
        position = cadre.deplacer(source, avant, sens)
        return position != avant
    }

    fun revenirAMaintenant(maintenant: Long) {
        position = cadre.ouvrir(source.nombre, position.ligne, maintenant)
    }

    /** Même heure, un autre jour. */
    fun changerJour(ecart: Int) {
        val voulu = (position.instant + ecart * JOUR_MS).coerceIn(cadre.debut, cadre.fin - 1)
        position = cadre.ouvrir(source.nombre, position.ligne, voulu)
    }

    fun viser(
        ligne: Int,
        case: Case,
    ) {
        position = cadre.viser(position, ligne, case)
    }
}

/**
 * Grille du guide : un seul élément reçoit les flèches, et seul ce qui est visible existe. [logo] : dessin de la chaîne
 * d'une ligne, devant son nom. [maintenant] : l'heure, montrée par un repère si elle est dans la fenêtre.
 * [choisir] est appelé par OK ou par un clic, avec la position et la case choisies.
 */
@Composable
fun GrilleGuide(
    etat: EtatGuide,
    modifier: Modifier = Modifier,
    focus: FocusRequester = remember { FocusRequester() },
    logo: (@Composable (ligne: Int) -> Unit)? = null,
    maintenant: Long? = null,
    choisir: (Position, Case) -> Unit = { _, _ -> },
) {
    // À l'ouverture seulement : un guide qui finit de charger ne reprend pas la sélection à un panneau ouvert.
    Effet(Unit) { focus.requestFocus() }
    val annonce = etat.annonce()
    var active by remember { mutableStateOf(false) }
    Box(
        modifier
            .testTag("grille")
            .semantics { contentDescription = annonce }
            .onFocusChanged { active = it.isFocused }
            .onKeyEvent { etat.traiter(it, choisir) }
            .focusRequester(focus)
            .focusProperties { canFocus = true }
            .focusable()
            .molette(etat),
    ) {
        val position = etat.position
        val duree = etat.cadre.duree
        // Sous les cases : il ne barre aucun titre, et se voit entre elles comme à côté des heures.
        if (maintenant != null) Repere((maintenant - position.fenetre).toFloat() / duree)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Heures(etat.cadre, position.fenetre)
            repeat(minOf(etat.cadre.lignes, etat.source.nombre)) { i ->
                val ligne = position.premiereLigne + i
                key(ligne) {
                    val visee = position.takeIf { it.ligne == ligne }?.let { Visee(it.instant, active) }
                    Rangee(etat, ligne, position.fenetre, visee, logo, maintenant, Modifier.weight(1f)) { case ->
                        etat.viser(ligne, case)
                        focus.requestFocus()
                        choisir(etat.position, case)
                    }
                }
            }
        }
    }
}

/** Case choisie, celle qui contient [instant]. [active] : la grille reçoit les flèches. */
private data class Visee(
    val instant: Long,
    val active: Boolean,
)

/** Heure qu'il est, à [part] de la fenêtre. Un autre jour, elle n'y est pas : rien n'est montré. */
@Composable
private fun Repere(part: Float) {
    if (part < 0f || part > 1f) return
    val accent = LesCouleurs.accent
    // Un poids nul est refusé : à la demie juste, le repère est tout au bord.
    val avant = part.coerceIn(0.001f, 0.999f)
    // Mêmes poids qu'une rangée : le nom de la chaîne, puis le temps.
    Row(Modifier.fillMaxSize().padding(top = HAUT_DU_REPERE)) {
        Spacer(Modifier.weight(1f))
        Row(Modifier.weight(4f)) {
            Spacer(Modifier.weight(avant))
            Spacer(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .testTag("guide-repere")
                    .drawBehind {
                        drawRect(accent)
                        drawCircle(accent, radius = 4.dp.toPx(), center = Offset(size.width / 2, 0f))
                    },
            )
            Spacer(Modifier.weight(1f - avant))
        }
    }
}

/** Programme choisi, ou ce qui le remplace. */
@Composable
internal fun EtatGuide.titreChoisi(): String = choisie.programme?.titre ?: texteVide(position.ligne, choisie)

/** Chaîne, programme et horaire de la sélection : lu par le lecteur d'écran, et affiché en détail. */
@Composable
fun EtatGuide.annonce(): String {
    val case = choisie
    val nom = titreChoisi()
    val revoir = source.aRevoir(position.ligne, case)
    val titre = if (revoir) "$nom, ${stringResource(R.string.revoir_marque)}" else nom
    val fuseau = TimeZone.getDefault()
    return stringResource(
        R.string.guide_selection,
        source.nom(position.ligne),
        titre,
        repere(case.programme?.debut ?: case.debut, fuseau),
        repere(case.programme?.fin ?: case.fin, fuseau),
    )
}

/** Ce qui remplace le titre : rien n'est communiqué, pas encore lu, ou chaîne verrouillée. */
@Composable
private fun EtatGuide.texteVide(
    ligne: Int,
    case: Case,
): String =
    when (source.motif(ligne, case.debut, case.fin)) {
        Motif.ABSENT -> stringResource(R.string.guide_non_communique)
        Motif.ATTENTE -> "…"
        Motif.MASQUE -> stringResource(R.string.programme_masque)
    }

@Composable
private fun Heures(
    cadre: Cadre,
    fenetre: Long,
) {
    val fuseau = TimeZone.getDefault()
    val doux = LesCouleurs.texteDoux
    Row(Modifier.fillMaxWidth().height(HAUTEUR_HEURES)) {
        // Le jour se voit toujours : le guide remonte à une semaine.
        val place = Modifier.weight(1f).testTag("guide-jour")
        Texte(jour(fenetre), place, taille = 14, lignes = 1, couleur = doux, gras = true)
        Row(Modifier.weight(4f)) {
            repeat((cadre.duree / cadre.pas).toInt()) { i ->
                val heure = repere(fenetre + i * cadre.pas, fuseau)
                Texte(heure, Modifier.weight(1f).padding(start = 9.dp), taille = 14, lignes = 1, couleur = doux)
            }
        }
    }
}

@Composable
private fun Rangee(
    etat: EtatGuide,
    ligne: Int,
    fenetre: Long,
    visee: Visee?,
    logo: (@Composable (ligne: Int) -> Unit)?,
    maintenant: Long?,
    modifier: Modifier,
    viser: (Case) -> Unit,
) {
    val fin = fenetre + etat.cadre.duree
    // derivedStateOf : une source qui finit de charger met la rangée à jour toute seule.
    val cases by remember(etat, ligne, fenetre) {
        derivedStateOf {
            etat.cadre.cases(etat.source, ligne, fenetre).filter { it.fin > fenetre && it.debut < fin }
        }
    }
    Row(modifier.fillMaxWidth().testTag("rangee"), verticalAlignment = Alignment.CenterVertically) {
        NomDeChaine(etat.source.nom(ligne), Modifier.weight(1f).padding(end = 8.dp)) { logo?.invoke(ligne) }
        Row(Modifier.weight(4f)) {
            cases.forEach { case ->
                val debut = maxOf(case.debut, fenetre)
                val visible = minOf(case.fin, fin) - debut
                val choisie = visee != null && visee.instant in case.debut until case.fin
                val nom = case.programme?.titre ?: etat.texteVide(ligne, case)
                val titre = if (etat.source.aRevoir(ligne, case)) stringResource(R.string.guide_a_revoir, nom) else nom
                val enCours = maintenant != null && maintenant in case.debut until case.fin
                val passee = if (enCours) (maintenant - debut).toFloat() / visible else 0f
                CaseProgramme(case, titre, visible, passee, visee.takeIf { choisie }, viser)
            }
        }
    }
}

/** Sur un petit écran, le nom passe sous le logo : à côté, il n'en resterait qu'une lettre. */
@Composable
private fun NomDeChaine(
    nom: String,
    modifier: Modifier,
    logo: @Composable () -> Unit,
) {
    if (LesMesures.large) {
        Row(modifier, Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
            logo()
            Texte(nom, taille = 15, lignes = 1)
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            logo()
            Texte(nom, taille = 12, lignes = 1)
        }
    }
}

/** Celle qui est en cours se remplit jusqu'à l'heure qu'il est ; [passee] en est la part déjà passée. */
@Composable
private fun RowScope.CaseProgramme(
    case: Case,
    titre: String,
    visible: Long,
    passee: Float,
    visee: Visee?,
    viser: (Case) -> Unit,
) {
    val couleurs = LesCouleurs
    val largeur = if (visee != null) maxOf(visible, LARGEUR_CHOISIE) else visible
    val fond =
        when {
            visee == null -> couleurs.case
            visee.active -> couleurs.accent
            else -> couleurs.choisi
        }
    Box(
        modifier =
            Modifier
                .weight(largeur.toFloat())
                .fillMaxHeight()
                // Dans la case et non entre deux : les bords restent à leur heure exacte, sous le repère.
                .padding(end = ENTRE_CASES)
                .clip(Forme)
                .background(fond)
                .drawBehind {
                    if (visee == null && passee > 0f) drawRect(couleurs.choisi, size = size.copy(size.width * passee))
                }.focusProperties { canFocus = false }
                .clickable { viser(case) }
                // Trop étroite, la case ne montre rien : son titre se lit quand même.
                .semantics { contentDescription = titre }
                .testTag(if (visee != null) "case-choisie" else "case"),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (visee != null || visible >= SANS_TEXTE) {
            val encre = if (visee?.active == true) couleurs.surAccent else couleurs.texte
            val place = Modifier.padding(horizontal = 9.dp)
            Texte(titre, place, taille = 15, lignes = 1, couleur = encre, gras = visee != null)
        }
    }
}

private fun EtatGuide.traiter(
    touche: KeyEvent,
    choisir: (Position, Case) -> Unit,
): Boolean {
    val validee = touche.key == Key.DirectionCenter || touche.key == Key.Enter || touche.key == Key.NumPadEnter
    if (validee) {
        if (touche.type == KeyEventType.KeyUp) choisir(position, choisie)
        return true
    }
    val sens =
        when (touche.key) {
            Key.DirectionUp -> Sens.HAUT
            Key.DirectionDown -> Sens.BAS
            Key.DirectionLeft -> Sens.GAUCHE
            Key.DirectionRight -> Sens.DROITE
            else -> return false
        }
    if (touche.type != KeyEventType.KeyDown) return false
    // Au bord, un nouvel appui laisse sortir de la grille ; une touche maintenue, non.
    return deplacer(sens) || touche.nativeKeyEvent.repeatCount > 0
}

private fun Modifier.molette(etat: EtatGuide): Modifier =
    pointerInput(etat) {
        awaitPointerEventScope {
            while (true) {
                val evenement = awaitPointerEvent()
                if (evenement.type != PointerEventType.Scroll) continue
                evenement.changes.forEach { it.consume() }
                val pointeur = evenement.changes.first()
                val crans = pointeur.scrollDelta.y
                if (crans != 0f) etat.deplacer(if (crans > 0) Sens.BAS else Sens.HAUT)
            }
        }
    }
