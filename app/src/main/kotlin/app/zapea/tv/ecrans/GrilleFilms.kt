package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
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
private val LARGEUR_CATEGORIES = 180.dp

/** Sous l'affiche, une ligne pour le titre. Gardée libre sans affiche : la rangée reste droite. */
private val HAUTEUR_TITRE = 24.dp

/** Ce que l'on fait depuis la grille. */
class ActionsFilms(
    /** Sans attendre le repos : la personne l'a demandé. */
    val charger: (Categorie) -> Unit,
    val ouvrir: (Titre) -> Unit,
    /** Vrai si la touche OK est encore maintenue. */
    val options: (Categorie, clavier: Boolean) -> Unit,
    val optionsDuTitre: (Titre, clavier: Boolean) -> Unit,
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
        if (etat.dansTitres) {
            etat.choisi?.let { actions.optionsDuTitre(it, clavier) }
        } else {
            etat.categorie?.takeIf { !it.favoris }?.let { actions.options(it, clavier) }
        }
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
        horizontalArrangement = Arrangement.spacedBy(if (LesMesures.large) 18.dp else 8.dp),
    ) {
        val choisir: (Int) -> Unit = {
            etat.viserCategorie(it)
            etat.categorie?.let(actions.charger)
        }
        val appuyer: (Int) -> Unit = {
            etat.viserCategorie(it)
            options(false)
        }
        val large = LesMesures.large
        val place = if (large) Modifier.width(LARGEUR_CATEGORIES) else Modifier.weight(1f)
        ColonneChoix(
            fenetre = etat.gauche,
            active = !etat.dansTitres,
            modifier = place,
            nom = "categorie",
            choisir = choisir,
            appuyer = appuyer,
            avecActions = { etat.categories?.getOrNull(it)?.favoris != true },
        ) { index, encre, choisie ->
            etat.categories?.getOrNull(index)?.let { UneCategorie(it, plusieursListes, encre, choisie) }
        }
        BoxWithConstraints(Modifier.weight(if (large) 1f else 2f).fillMaxHeight()) {
            val colonnes = (maxWidth / LARGEUR_CARTE).toInt().coerceIn(2, COLONNES_MAX)
            val lignes = (maxHeight / HAUTEUR_CARTE).toInt().coerceIn(1, LIGNES_MAX)
            Effet(colonnes, lignes) { etat.cadrer(colonnes, lignes) }
            val appuyerSurUnTitre: (Int) -> Unit = {
                etat.viserTitre(it)
                options(false)
            }
            Cartes(etat, affiches, appuyerSurUnTitre) {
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
    appuyer: (Int) -> Unit,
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
                                active = choisie && etat.dansTitres,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .focusProperties { canFocus = false }
                                        .combinedClickable(
                                            interactionSource = null,
                                            indication = null,
                                            onLongClick = { appuyer(rang) },
                                        ) { choisir(rang) }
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

/** Dessinée en morceaux, mais lue d'un trait : nom, liste, nombre et verrou. */
@Composable
private fun RowScope.UneCategorie(
    categorie: Categorie,
    plusieursListes: Boolean,
    encre: Color,
    choisie: Boolean,
) {
    val entier = categorie.titre(plusieursListes, vu = true)
    Row(
        modifier =
            Modifier
                .weight(1f)
                .clearAndSetSemantics { text = AnnotatedString(entier) }
                .padding(horizontal = if (LesMesures.large) 13.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (categorie.verrouillee) Dessin(Icone.CADENAS, encre, cote = 16.dp)
        if (categorie.favoris) Dessin(Icone.FAVORI, encre, cote = 16.dp, plein = true)
        Column(Modifier.weight(1f)) {
            Texte(categorie.nomLisible(), taille = 17, lignes = 1, couleur = encre, gras = choisie)
            // Les favoris viennent de toutes les listes : aucun nom de liste à dire.
            val liste = categorie.nomListe.takeIf { plusieursListes && !categorie.favoris }
            if (liste != null) Texte(liste, taille = 12, lignes = 1, couleur = encre)
        }
        // Jamais ouverte, elle n'a pas encore de nombre à montrer.
        if (categorie.titres > 0) Texte("${categorie.titres}", taille = 14, couleur = encre)
    }
}

/** Affiche entière, titre dessous. [active] : les flèches agissent sur elle, un contour l'entoure. */
@Composable
private fun Carte(
    titre: Titre?,
    affiches: Affiches,
    active: Boolean,
    modifier: Modifier,
) {
    val couleurs = LesCouleurs
    val contour = LesMesures.contour
    val nom = titre?.enClair() ?: "…"
    val image = titre?.let { rememberAffiche(it, null, affiches) }
    Column(modifier) {
        Affiche(
            nom = nom,
            image = image,
            teinte = titre?.nom.orEmpty(),
            verrouillee = titre?.verrouille == true,
            modifier =
                Modifier
                    .weight(1f, fill = false)
                    .aspectRatio(PROPORTION, matchHeightConstraintsFirst = true)
                    .border(contour, if (active) couleurs.contour else Color.Transparent, Forme)
                    .padding(contour)
                    .clip(Forme),
        )
        Box(Modifier.fillMaxWidth().height(HAUTEUR_TITRE), contentAlignment = Alignment.CenterStart) {
            if (image != null) {
                val encre = if (active) couleurs.texte else couleurs.texteDoux
                val place = Modifier.padding(horizontal = contour)
                Texte(nom, place, taille = 14, lignes = 1, couleur = encre, gras = active)
            }
        }
    }
}

/** Deux tiers, comme une affiche de cinéma. */
internal const val PROPORTION = 2f / 3

/**
 * Affiche, ou à sa place le titre sur sa teinte : il reste lisible en entier. Verrouillée, un cadenas sur un fond
 * neutre. [teinte] : le nom d'où la tirer, vide s'il est caché.
 */
@Composable
internal fun Affiche(
    nom: String,
    image: ImageBitmap?,
    teinte: String,
    verrouillee: Boolean,
    modifier: Modifier,
    taille: Int = 15,
) {
    if (image != null) {
        Image(image, null, modifier.testTag("affiche"), contentScale = ContentScale.Crop)
        return
    }
    val couleurs = LesCouleurs
    Column(
        modifier =
            modifier
                .drawWithCache {
                    // Comme une affiche au crépuscule : la teinte en haut, le fond en bas.
                    val fond = Brush.verticalGradient(listOf(couleurs.teinte(teinte), couleurs.carte(teinte)))
                    onDrawBehind { drawRect(fond) }
                }.padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Texte(nom, taille = taille, lignes = 5, gras = true, interligne = 1.15f)
        if (verrouillee) Dessin(Icone.CADENAS, couleurs.texteDoux, cote = 20.dp)
    }
}

/**
 * Nulle tant qu'elle n'est pas là. Un autre titre, ou un verrou posé, l'enlève aussitôt. [grande] : plus nette, pour
 * une fiche ; celle de la grille, déjà en mémoire, la remplace en attendant.
 */
@Composable
internal fun rememberAffiche(
    titre: Titre,
    accord: Accord?,
    affiches: Affiches,
    grande: Boolean = false,
): ImageBitmap? {
    var image by remember(titre.liste, titre.trace, titre.verrouille, accord) { mutableStateOf<ImageBitmap?>(null) }
    Effet(titre.liste, titre.trace, titre.verrouille, accord) {
        if (grande) image = affiches.gardee(titre, accord)?.asImageBitmap()
        // Pendant un défilement rapide, rien n'est demandé.
        delay(REPOS_AFFICHE_MS)
        image = affiches.charger(titre, accord, grande)?.asImageBitmap() ?: image
    }
    return image
}

@Composable
internal fun Titre.enClair(): String =
    if (verrouille && nom.isEmpty()) stringResource(R.string.titre_verrouille) else nom

@Composable
private fun Categorie.nomLisible(): String =
    when {
        favoris -> stringResource(R.string.groupe_favoris)
        else -> nom.ifEmpty { stringResource(R.string.groupe_sans_nom) }
    }

@Composable
internal fun Categorie.titre(
    plusieursListes: Boolean,
    vu: Boolean = false,
): String {
    val propre = nomLisible()
    val situe = if (plusieursListes && !favoris) stringResource(R.string.chaine_annonce, propre, nomListe) else propre
    // Jamais ouverte, elle n'a pas encore de nombre à montrer.
    val compte = if (titres > 0) stringResource(R.string.groupe_nombre, situe, titres) else situe
    return if (verrouillee) verrouille(compte, vu) else compte
}
