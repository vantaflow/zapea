package app.zapea.tv.ecrans

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Seul endroit des couleurs, des tailles, des formes et des mesures : un thème (D-35) ne fournira que d'autres
 * couleurs et une autre échelle de texte. `ContrasteTest` recalcule chaque contraste à partir d'ici.
 */

/** Part de la teinte dans le fond d'une carte. */
internal const val PART_DE_TEINTE = 0.34f

@Immutable
internal class Couleurs(
    val fond: Color,
    /** Panneaux, et base des cartes. */
    val panneau: Color,
    /** Sous un texte posé sur la vidéo. */
    val voile: Color,
    val pastille: Color,
    val bouton: Color,
    val choisi: Color,
    val accent: Color,
    val surAccent: Color,
    /** Écran ou groupe affiché. */
    val actif: Color,
    val surActif: Color,
    /** Entoure l'élément choisi ; [accent] le remplace autour d'un élément déjà blanc. */
    val contour: Color,
    val texte: Color,
    val texteDoux: Color,
    val texteDiscret: Color,
    /** Reste d'une barre de progression. */
    val piste: Color,
    val teintes: List<Color>,
) {
    /** Toujours la même pour un même nom. Vide, donc verrouillé : la couleur ne doit rien en dire. */
    fun teinte(nom: String): Color = if (nom.isEmpty()) bouton else teintes[rang(nom)]

    /** Seconde couleur du grand fond, voisine de la première. */
    fun voisine(nom: String): Color {
        if (nom.isEmpty()) return bouton
        return teintes[Math.floorMod(rang(nom) - 1, teintes.size)]
    }

    fun carte(nom: String): Color =
        if (nom.isEmpty()) bouton else teinte(nom).copy(alpha = PART_DE_TEINTE).compositeOver(panneau)

    private fun rang(nom: String) = Math.floorMod(nom.hashCode(), teintes.size)
}

/** Brun très sombre, un seul accent corail (DC-22). */
internal val SALON =
    Couleurs(
        fond = Color(0xFF17120F),
        panneau = Color(0xFF241C18),
        voile = Color(0xF017120F),
        pastille = Color(0xCC241C18),
        bouton = Color(0xFF3C3835),
        choisi = Color(0xFF4A3A32),
        accent = Color(0xFFFF7A59),
        surAccent = Color(0xFF17120F),
        actif = Color(0xFFFFFFFF),
        surActif = Color(0xFF17120F),
        contour = Color(0xFFFFFFFF),
        texte = Color(0xFFFFFFFF),
        texteDoux = Color(0xFFE6DAD2),
        texteDiscret = Color(0xFFB9ACA4),
        piste = Color(0x40FFFFFF),
        teintes =
            listOf(
                Color(0xFFC23B36),
                Color(0xFF8A6A12),
                Color(0xFF3B7D37),
                Color(0xFF1F7A6F),
                Color(0xFF2F6FA3),
                Color(0xFF5558B8),
                Color(0xFF8447B0),
                Color(0xFFAB3F7A),
                Color(0xFFA8512B),
                Color(0xFF3F6C7D),
            ),
    )

/** Part d'écran, puis opacité du fond à cet endroit, dans l'ordre. */
@Immutable
internal class Degrade(
    private vararg val points: Pair<Float, Float>,
) {
    fun opacite(part: Float): Float {
        val suivant = points.indexOfFirst { it.first >= part }
        if (suivant < 0) return points.last().second
        if (suivant == 0) return points.first().second
        val (de, avant) = points[suivant - 1]
        val (a, apres) = points[suivant]
        return avant + (apres - avant) * (part - de) / (a - de)
    }

    fun couleurs(fond: Color): Array<Pair<Float, Color>> =
        points.map { (part, opacite) -> part to fond.copy(alpha = opacite) }.toTypedArray()
}

/** Sous les textes de l'accueil, de gauche à droite : ils se lisent même sur une image toute blanche. */
internal val SOUS_LES_TEXTES =
    Degrade(0f to 1f, 0.07f to 1f, 0.42f to 0.92f, 0.55f to 0.72f, 0.74f to 0.10f, 1f to 0f)

/** Sur un petit écran, les textes prennent toute la largeur. */
internal val PARTOUT = Degrade(0f to 0.88f, 1f to 0.88f)

/** Sous la liste des chaînes, de gauche à droite : plein jusqu'à 454 points sur 960, puis l'image. */
internal val SOUS_LA_LISTE = Degrade(0f to 0.94f, 0.473f to 0.94f, 0.5625f to 0f, 1f to 0f)

/** Sous le bandeau, de haut en bas de l'écran : son quart, et un fondu au-dessus. */
internal val SOUS_LE_BANDEAU =
    Degrade(0f to 0f, 0.58f to 0f, 0.73f to 0.7f, 0.79f to 0.86f, 0.96f to 0.95f, 1f to 0.95f)

/** Sous le titre d'un film, de haut en bas de son affiche. */
internal val SOUS_LE_TITRE = Degrade(0f to 0f, 0.3f to 0f, 0.62f to 0.82f, 1f to 0.94f)

@Immutable
internal class Mesures(
    /** Faux sur un petit écran, comme un téléphone debout. */
    val large: Boolean,
    val menu: Dp,
    /** Départ des textes d'un écran qui a un menu. */
    val contenu: Dp,
    /** À droite, puis en haut et en bas : 5 %, car certaines télés rognent. */
    val marge: Dp,
    val haut: Dp,
    /** Cartes entières d'une rangée ; la suivante est coupée par le bord. */
    val chaines: Int,
    val films: Int,
) {
    val texte: Dp = 430.dp
    val largeurChaine: Dp = 168.dp
    val hauteurChaine: Dp = 75.dp
    val largeurFilm: Dp = 116.dp
    val hauteurFilm: Dp = 101.dp
    val ecart: Dp = 12.dp
    val rond: Dp = 42.dp

    /** Autour d'un élément choisi. Réservé tout le temps : rien ne bouge quand la sélection passe. */
    val contour: Dp = 3.dp

    /** Marges d'un écran principal, menu compris. */
    val bords: PaddingValues get() = PaddingValues(contenu, haut, marge, haut)
}

internal val GRAND =
    Mesures(large = true, menu = 90.dp, contenu = 96.dp, marge = 48.dp, haut = 27.dp, chaines = 4, films = 6)

internal val PETIT =
    Mesures(large = false, menu = 72.dp, contenu = 76.dp, marge = 16.dp, haut = 16.dp, chaines = 1, films = 2)

private const val LARGEUR_DE_TELE = 720

/** [largeur] de l'écran, en points d'Android. */
internal fun mesuresPour(largeur: Int): Mesures = if (largeur >= LARGEUR_DE_TELE) GRAND else PETIT

@Immutable
internal class Apparence(
    val couleurs: Couleurs = SALON,
    /** Multiplie toutes les tailles de texte. */
    val echelle: Float = 1f,
    val mesures: Mesures = GRAND,
)

internal val LocalApparence = staticCompositionLocalOf { Apparence() }

internal val LesCouleurs: Couleurs
    @Composable @ReadOnlyComposable
    get() = LocalApparence.current.couleurs

internal val LesMesures: Mesures
    @Composable @ReadOnlyComposable
    get() = LocalApparence.current.mesures

internal val Fond: Color
    @Composable @ReadOnlyComposable
    get() = LesCouleurs.fond

internal val FondBouton: Color
    @Composable @ReadOnlyComposable
    get() = LesCouleurs.bouton

internal val FondVoile: Color
    @Composable @ReadOnlyComposable
    get() = LesCouleurs.voile

internal val FondChoisi: Color
    @Composable @ReadOnlyComposable
    get() = LesCouleurs.choisi

internal val Accent: Color
    @Composable @ReadOnlyComposable
    get() = LesCouleurs.accent

internal val TexteClair: Color
    @Composable @ReadOnlyComposable
    get() = LesCouleurs.texte

/** Cases, lignes et cartes. */
internal val Forme: Shape = RoundedCornerShape(11.dp)

/** Demi-cercles aux bouts d'un bouton d'une ligne ; coins ronds seulement s'il en a plusieurs. */
internal val FormeBouton: Shape = RoundedCornerShape(24.dp)

/** Panneau posé sur l'écran. */
internal val FormePanneau: Shape = RoundedCornerShape(20.dp)

/** Tuile, barre : les coins suivent la taille. */
internal val FormeTuile: Shape = RoundedCornerShape(percent = 22)
internal val FormeRonde: Shape = RoundedCornerShape(percent = 50)

/** Taille de texte à l'échelle choisie : 12 fait 24 pixels en 1080p, le minimum. */
@Composable
@ReadOnlyComposable
internal fun enSp(points: Int): TextUnit = (points * LocalApparence.current.echelle).sp
