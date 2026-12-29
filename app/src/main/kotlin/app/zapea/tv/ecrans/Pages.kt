package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zapea.tv.R

/** Au-delà, une ligne serait trop longue à parcourir des yeux. */
private val LARGEUR_DE_PAGE = 566.dp

/** Huit lignes, le titre et les marges tiennent sur une télé. */
private val HAUTEUR_DE_LIGNE = 43.dp

/** Lueur en haut à droite, pour les écrans sans image. [teinte] : une de celles des chaînes. */
@Composable
internal fun Halo(teinte: Color) {
    val fond = LesCouleurs.fond
    Spacer(
        Modifier.fillMaxSize().calque().drawWithCache {
            val couleurs = listOf(teinte.copy(alpha = HALO_DE_PAGE), teinte.copy(alpha = 0f))
            val lueur = Brush.radialGradient(couleurs, Offset(size.width, 0f), size.width * 0.54f)
            onDrawBehind {
                drawRect(fond)
                drawRect(lueur)
            }
        },
    )
}

/** Teinte du [Halo] des pages et des réglages. */
internal val TeinteDesPages: Color
    @Composable @ReadOnlyComposable
    get() = LesCouleurs.voisine(stringResource(R.string.nom_application))

/**
 * Titre, contenu qui défile, et bouton « Retour » pour la souris. Tout part du même endroit que sur les écrans du
 * menu : de l'un à l'autre, rien ne saute. [large] : un contenu en deux colonnes.
 */
@Composable
internal fun Page(
    titre: String,
    selection: Selection,
    retour: (() -> Unit)? = null,
    large: Boolean = false,
    contenu: @Composable ColumnScope.() -> Unit,
) {
    val mesures = LesMesures
    Box(Modifier.fillMaxSize()) {
        Halo(TeinteDesPages)
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(mesures.bordsDePage)
                    .then(if (large) Modifier else Modifier.widthIn(max = LARGEUR_DE_PAGE)),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TitreDePage(titre)
            contenu()
            if (retour != null) {
                Spacer(Modifier.height(4.dp))
                Bouton(stringResource(R.string.retour), selection.de("retour"), action = retour)
            }
        }
    }
}

/** Aligné sur le fond des lignes et des boutons : leur contour déborde un peu, choisi ou non. */
@Composable
internal fun TitreDePage(titre: String) {
    val contour = LesMesures.contour
    Texte(titre, Modifier.padding(start = contour, end = contour, bottom = 8.dp), taille = 28, lignes = 2, gras = true)
}

/** Texte d'une page, aligné comme [TitreDePage]. */
@Composable
internal fun TexteDePage(
    texte: String,
    modifier: Modifier = Modifier,
    taille: Int = 16,
    couleur: Color = LesCouleurs.texteDoux,
    gras: Boolean = false,
) {
    val place = modifier.padding(horizontal = LesMesures.contour, vertical = 5.dp)
    Texte(texte, place, taille = taille, couleur = couleur, gras = gras, interligne = 1.35f)
}

/** Ce qui vient de se passer, ou ce qui empêche de continuer : plus fort qu'un simple [TexteDePage]. */
@Composable
internal fun MessageDePage(
    texte: String,
    modifier: Modifier = Modifier,
) = TexteDePage(texte, modifier, taille = 20, couleur = LesCouleurs.texte, gras = true)

/**
 * Ligne d'une liste de réglages ou de résultats : aussi large que ses voisines, et son contour a toujours sa place.
 * [avant] et [apres] reçoivent la couleur des icônes.
 */
@Composable
internal fun Ligne(
    texte: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    avant: (@Composable (Color) -> Unit)? = null,
    apres: (@Composable (Color) -> Unit)? = null,
    action: () -> Unit,
) {
    val couleurs = LesCouleurs
    val contour = LesMesures.contour
    var choisi by remember { mutableStateOf(false) }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .border(contour, if (choisi) couleurs.contour else Color.Transparent, Forme)
                .padding(contour)
                .clip(Forme)
                .background(if (choisi) couleurs.bouton else couleurs.panneau)
                .onFocusChanged { choisi = it.isFocused }
                .focusProperties { canFocus = true }
                .clickable(null, indication = null, role = Role.Button, onClick = action)
                .heightIn(min = HAUTEUR_DE_LIGNE)
                .padding(horizontal = 15.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val encre = if (choisi) couleurs.texte else couleurs.texteDiscret
        avant?.invoke(encre)
        Column(Modifier.weight(1f)) {
            Texte(texte, lignes = 2, gras = detail != null)
            if (detail != null) {
                Texte(detail, Modifier.padding(top = 2.dp), taille = 14, lignes = 2, couleur = couleurs.texteDoux)
            }
        }
        apres?.invoke(encre)
    }
}

/** Ligne qui mène ailleurs : une icône pour la reconnaître, et une flèche. */
@Composable
internal fun LigneDeReglage(
    icone: Icone,
    texte: String,
    modifier: Modifier = Modifier,
    ouvrir: () -> Unit,
) = Ligne(
    texte = texte,
    modifier = modifier,
    avant = { Dessin(icone, it, cote = 20.dp) },
    apres = { Dessin(Icone.SUITE, it, cote = 18.dp) },
    action = ouvrir,
)

/** Oui ou non : se voit à la place du rond autant qu'à la couleur, et le texte de la ligne le dit aussi. */
@Composable
internal fun Interrupteur(oui: Boolean) {
    val couleurs = LesCouleurs
    Box(
        modifier =
            Modifier
                .size(42.dp, 24.dp)
                .clip(FormeRonde)
                .background(if (oui) couleurs.accent else couleurs.piste)
                .padding(3.dp),
        contentAlignment = if (oui) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(18.dp).clip(FormeRonde).background(if (oui) couleurs.surAccent else couleurs.texte)) }
}

/**
 * Onglet qui se choisit aux flèches et sert de titre à l'écran. Ouvert, il est blanc et en gras, comme le groupe
 * affiché dans la liste des chaînes ; son contour devient alors corail, seul visible autour du blanc.
 */
@Composable
internal fun Onglet(
    texte: String,
    ouvert: Boolean,
    modifier: Modifier,
    action: () -> Unit,
) {
    val couleurs = LesCouleurs
    val contour = LesMesures.contour
    var choisi by remember { mutableStateOf(false) }
    val anneau =
        when {
            !choisi -> Color.Transparent
            ouvert -> couleurs.accent
            else -> couleurs.contour
        }
    Texte(
        texte,
        modifier =
            modifier
                .border(contour, anneau, FormeBouton)
                .padding(contour)
                .clip(FormeBouton)
                .background(if (ouvert) couleurs.actif else Color.Transparent)
                .onFocusChanged { choisi = it.isFocused }
                .focusProperties { canFocus = true }
                .clickable(null, indication = null, role = Role.Tab, onClick = action)
                .semantics { selected = ouvert }
                .padding(horizontal = if (ouvert) 20.dp else 13.dp, vertical = 9.dp),
        taille = 20,
        lignes = 1,
        couleur = if (ouvert) couleurs.surActif else couleurs.texteDoux,
        gras = ouvert,
    )
}

/**
 * Haut d'un écran du menu : [contenu], puis à droite de quoi fermer à la souris, et l'heure. Sur un petit écran, tout
 * se suit et passe à la ligne, sans l'heure. [nom] : ce que dit le bouton rond.
 */
@Composable
internal fun LigneDuHaut(
    horloge: () -> Long,
    enLigne: Boolean,
    fermer: Modifier,
    nom: String,
    action: () -> Unit,
    contenu: @Composable () -> Unit,
) {
    val rond: @Composable () -> Unit = {
        BoutonRond(Icone.FERMER, nom, fermer, surImage = true, action = action)
    }
    if (!LesMesures.large) {
        Boutons {
            contenu()
            rond()
            if (!enLigne) HorsLigne()
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Boutons(contenu) }
        if (!enLigne) Pastille { HorsLigne() }
        rond()
        // Ses marges débordent : c'est l'heure qui s'aligne sur le bord.
        Horloge(rememberMaintenant(horloge), surImage = false)
    }
}

@Composable
internal fun HorsLigne() =
    Texte(stringResource(R.string.hors_ligne), Modifier.testTag("hors-ligne"), taille = 16, lignes = 1)
