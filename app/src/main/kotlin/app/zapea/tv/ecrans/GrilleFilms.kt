package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Categorie
import app.zapea.tv.donnees.Titre
import app.zapea.tv.listes.Affiches
import kotlinx.coroutines.delay

private const val REPOS_AFFICHE_MS = 150L
private const val COLONNES_MAX = 8
private const val LIGNES_MAX = 4
private val LARGEUR_CARTE = 112.dp
private val HAUTEUR_CARTE = 170.dp

/** Ce que l'on fait depuis la grille. */
class ActionsFilms(
    /** Sans attendre le repos : la personne l'a demandé. */
    val charger: (Categorie) -> Unit,
    val ouvrir: (Titre) -> Unit,
    /** Vrai si la touche OK est encore maintenue. */
    val options: (Categorie, clavier: Boolean) -> Unit,
)

/** Un seul élément reçoit les flèches, et seul ce qui est visible existe : 20 000 titres n'en coûtent pas plus. */
@Composable
internal fun GrilleFilms(
    etat: EtatFilms,
    plusieursListes: Boolean,
    affiches: Affiches,
    focus: FocusRequester,
    actions: ActionsFilms,
    modifier: Modifier = Modifier,
) {
    Effet(etat.categorie?.id, etat.planche.premiere, etat.planche.nombre, etat.planche.colonnes) { etat.charger() }
    val options: (Boolean) -> Unit = { clavier ->
        if (!etat.dansTitres) etat.categorie?.let { actions.options(it, clavier) }
    }
    val valider: () -> Unit = {
        if (etat.dansTitres) {
            etat.choisi?.let(actions.ouvrir)
        } else {
            etat.categorie?.let(actions.charger)
            etat.entrer()
        }
    }
    val categorie = etat.categorie?.titre(plusieursListes).orEmpty()
    val titre = etat.choisi?.takeIf { etat.dansTitres }?.enClair()
    val annonce = if (titre == null) categorie else stringResource(R.string.chaine_annonce, titre, categorie)
    Row(
        modifier =
            modifier
                .testTag("grille-films")
                .semantics { contentDescription = annonce }
                .onKeyEvent { evenement ->
                    val touche = evenement.nativeKeyEvent
                    val appui = evenement.type == KeyEventType.KeyDown
                    when (touche.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            // Au relâchement : la même touche ne doit pas agir aussi dans l'écran suivant.
                            if (appui && touche.repeatCount == 1) options(true)
                            if (!appui) valider()
                            true
                        }
                        KeyEvent.KEYCODE_MENU -> true.also { if (!appui) options(false) }
                        else -> appui && (etat.traiter(touche.keyCode) || touche.repeatCount > 0)
                    }
                }.focusRequester(focus)
                .focusProperties { canFocus = true }
                .focusable()
                .defilement { etat.deplacer(0, it) },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val choisir: (Int) -> Unit = {
            etat.viserCategorie(it)
            etat.categorie?.let(actions.charger)
        }
        val appuyer: (Int) -> Unit = {
            etat.viserCategorie(it)
            options(false)
        }
        ColonneChoix(etat.gauche, !etat.dansTitres, Modifier.weight(1f), "categorie", choisir, appuyer) { index ->
            etat.categories?.getOrNull(index)?.let {
                Texte(it.titre(plusieursListes, vu = true), Modifier.weight(1f).padding(horizontal = 8.dp), lignes = 1)
            }
        }
        BoxWithConstraints(Modifier.weight(3f).fillMaxHeight()) {
            val colonnes = (maxWidth / LARGEUR_CARTE).toInt().coerceIn(2, COLONNES_MAX)
            val lignes = (maxHeight / HAUTEUR_CARTE).toInt().coerceIn(1, LIGNES_MAX)
            Effet(colonnes, lignes) { etat.cadrer(colonnes, lignes) }
            Cartes(etat, affiches) {
                etat.viserTitre(it)
                etat.choisi?.let(actions.ouvrir)
            }
        }
    }
}

private fun EtatFilms.traiter(touche: Int): Boolean {
    val page = if (dansTitres) planche.lignes else LIGNES_CATEGORIES
    return when (touche) {
        KeyEvent.KEYCODE_DPAD_UP -> deplacer(0, -1)
        KeyEvent.KEYCODE_DPAD_DOWN -> deplacer(0, 1)
        KeyEvent.KEYCODE_DPAD_RIGHT -> deplacer(1, 0)
        KeyEvent.KEYCODE_DPAD_LEFT -> dansTitres && deplacer(-1, 0)
        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> deplacer(0, -page)
        KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> deplacer(0, page)
        else -> false
    }
}

@Composable
private fun Cartes(
    etat: EtatFilms,
    affiches: Affiches,
    choisir: (Int) -> Unit,
) {
    val planche = etat.planche
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (ligne in planche.premiere until planche.premiere + planche.lignes) {
            // Une ligne qui défile garde ses affiches : elles ne sont pas relues.
            key(ligne) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(planche.colonnes) { colonne ->
                        val rang = ligne * planche.colonnes + colonne
                        if (rang < planche.nombre) {
                            val choisie = rang == planche.choisi
                            Carte(
                                titre = etat.titre(rang),
                                affiches = affiches,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(Forme)
                                        .background(if (choisie) FondChoisi else FondBouton)
                                        .border(3.dp, contour(choisie && etat.dansTitres), Forme)
                                        .focusProperties { canFocus = false }
                                        .clickable { choisir(rang) }
                                        .testTag(if (choisie) "titre-choisi" else "titre"),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun contour(choisie: Boolean): Color = if (choisie) Accent else Color.Transparent

/** Sans affiche, le titre occupe toute la carte : elle reste lisible. */
@Composable
private fun Carte(
    titre: Titre?,
    affiches: Affiches,
    modifier: Modifier,
) {
    val nom = titre?.enClair() ?: "…"
    val image = titre?.let { rememberAffiche(it, null, affiches) }
    Column(modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (image == null) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Texte(nom, taille = 16, lignes = 5, alignement = TextAlign.Center)
            }
        } else {
            Image(image, contentDescription = null, modifier = Modifier.weight(1f).testTag("affiche"))
            Texte(nom, taille = 14, lignes = 1, alignement = TextAlign.Center)
        }
    }
}

/** Nulle tant qu'elle n'est pas là. Un autre titre, ou un verrou posé, l'enlève aussitôt. */
@Composable
internal fun rememberAffiche(
    titre: Titre,
    accord: Accord?,
    affiches: Affiches,
): ImageBitmap? {
    var image by remember(titre.liste, titre.trace, titre.verrouille, accord) { mutableStateOf<ImageBitmap?>(null) }
    Effet(titre.liste, titre.trace, titre.verrouille, accord) {
        // Pendant un défilement rapide, rien n'est demandé.
        delay(REPOS_AFFICHE_MS)
        image = affiches.charger(titre, accord)?.asImageBitmap()
    }
    return image
}

@Composable
internal fun Titre.enClair(): String =
    if (verrouille && nom.isEmpty()) stringResource(R.string.titre_verrouille) else nom

@Composable
internal fun Categorie.titre(
    plusieursListes: Boolean,
    vu: Boolean = false,
): String {
    val propre = nom.ifEmpty { stringResource(R.string.groupe_sans_nom) }
    val situe = if (plusieursListes) stringResource(R.string.chaine_annonce, propre, nomListe) else propre
    // Jamais ouverte, elle n'a pas encore de nombre à montrer.
    val compte = if (titres > 0) stringResource(R.string.groupe_nombre, situe, titres) else situe
    return if (verrouillee) verrouille(compte, vu) else compte
}
