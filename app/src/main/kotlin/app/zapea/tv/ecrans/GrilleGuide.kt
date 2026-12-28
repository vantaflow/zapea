package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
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
 * Grille du guide : un seul élément reçoit les flèches, et seul ce qui est visible existe.
 * [choisir] est appelé par OK ou par un clic, avec la position et la case choisies.
 */
@Composable
fun GrilleGuide(
    etat: EtatGuide,
    modifier: Modifier = Modifier,
    focus: FocusRequester = remember { FocusRequester() },
    choisir: (Position, Case) -> Unit = { _, _ -> },
) {
    // À l'ouverture seulement : un guide qui finit de charger ne reprend pas la sélection à un panneau ouvert.
    Effet(Unit) { focus.requestFocus() }
    val annonce = etat.annonce()
    Column(
        modifier =
            modifier
                .testTag("grille")
                .semantics { contentDescription = annonce }
                .onKeyEvent { etat.traiter(it, choisir) }
                .focusRequester(focus)
                .focusProperties { canFocus = true }
                .focusable()
                .molette(etat),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val position = etat.position
        Heures(etat.cadre, position.fenetre)
        repeat(minOf(etat.cadre.lignes, etat.source.nombre)) { i ->
            val ligne = position.premiereLigne + i
            key(ligne) {
                val instant = position.instant.takeIf { position.ligne == ligne }
                Rangee(etat, ligne, position.fenetre, instant, Modifier.weight(1f)) { case ->
                    etat.viser(ligne, case)
                    focus.requestFocus()
                    choisir(etat.position, case)
                }
            }
        }
    }
}

/** Chaîne, programme et horaire de la sélection : lu par le lecteur d'écran, et affiché en détail. */
@Composable
fun EtatGuide.annonce(): String {
    val case = choisie
    val nom = case.programme?.titre ?: texteVide(position.ligne, case)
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
    Row(Modifier.fillMaxWidth()) {
        // Le jour se voit toujours : le guide remonte à une semaine.
        Etiquette(jour(fenetre), Modifier.weight(1f).testTag("guide-jour"))
        Row(Modifier.weight(4f)) {
            repeat((cadre.duree / cadre.pas).toInt()) { i ->
                Etiquette(repere(fenetre + i * cadre.pas, fuseau), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Rangee(
    etat: EtatGuide,
    ligne: Int,
    fenetre: Long,
    instant: Long?,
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
        Etiquette(etat.source.nom(ligne), Modifier.weight(1f))
        Row(Modifier.weight(4f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            cases.forEach { case ->
                val visible = minOf(case.fin, fin) - maxOf(case.debut, fenetre)
                val choisie = instant != null && instant in case.debut until case.fin
                val nom = case.programme?.titre ?: etat.texteVide(ligne, case)
                val titre = if (etat.source.aRevoir(ligne, case)) stringResource(R.string.guide_a_revoir, nom) else nom
                CaseProgramme(case, titre, visible, choisie, viser)
            }
        }
    }
}

@Composable
private fun RowScope.CaseProgramme(
    case: Case,
    titre: String,
    visible: Long,
    choisie: Boolean,
    viser: (Case) -> Unit,
) {
    val largeur = if (choisie) maxOf(visible, LARGEUR_CHOISIE) else visible
    Box(
        modifier =
            Modifier
                .weight(largeur.toFloat())
                .fillMaxHeight()
                .clip(Forme)
                .background(if (choisie) FondChoisi else FondBouton)
                .border(3.dp, if (choisie) Accent else Color.Transparent, Forme)
                .focusProperties { canFocus = false }
                .clickable { viser(case) }
                // Trop étroite, la case ne montre rien : son titre se lit quand même.
                .semantics { contentDescription = titre }
                .testTag(if (choisie) "case-choisie" else "case"),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (choisie || visible >= SANS_TEXTE) {
            Etiquette(titre)
        }
    }
}

@Composable
private fun Etiquette(
    texte: String,
    modifier: Modifier = Modifier,
) {
    Text(
        texte,
        modifier = modifier.padding(horizontal = 6.dp),
        color = TexteClair,
        fontSize = 14.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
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
