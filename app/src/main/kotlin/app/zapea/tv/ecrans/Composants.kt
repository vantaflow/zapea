package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.tv.material3.Text
import app.zapea.coeur.guide.repere
import app.zapea.coeur.lecture.Fenetre
import app.zapea.tv.R
import kotlinx.coroutines.delay
import java.util.TimeZone
import kotlin.math.roundToInt

/** À partir de cette taille, les lettres se rapprochent un peu : espacées, un grand titre paraît se défaire. */
private const val GRAND_TITRE = 32
private val SERRE = (-0.018f).em

/** Tuile sans logo : part du côté prise par le cadenas, ou par les initiales. */
private const val PART_DU_CADENAS = 0.5f
private const val PART_DES_INITIALES = 0.4f
private const val INITIALES_MIN = 12
private const val MINUTE_MS = 60_000L

/** Grand fond : centre du halo, en part de l'écran et du haut libre, puis ondes, en points. */
internal const val CENTRE_X = 0.78f
internal const val CENTRE_Y = 0.56f
private const val FONDU = 0.26f
private const val ONDES = 7
private const val PREMIERE_ONDE = 108
private const val ECART_DES_ONDES = 46

/** Ce qui couvre le fond uni, l'un sur l'autre : au plus fort, l'heure doit encore s'y lire. */
internal const val CIEL = 0.8f
internal const val HALO = 0.55f
internal const val ONDE = 0.07f

/**
 * Bouton du projet : `clickable` répond aux flèches et OK comme à la souris.
 * `canFocus` garde la sélection quand un clic de souris fait passer Android en mode tactile.
 * [principal] : ce que l'écran propose d'abord, un seul par écran.
 */
@Composable
internal fun Bouton(
    texte: String,
    modifier: Modifier = Modifier,
    taille: Int = 18,
    principal: Boolean = false,
    alignement: TextAlign? = null,
    action: () -> Unit,
) {
    val couleurs = LesCouleurs
    var choisi by remember { mutableStateOf(false) }
    Texte(
        texte,
        modifier =
            modifier
                .border(LesMesures.contour, if (choisi) couleurs.contour else Color.Transparent, FormeBouton)
                .padding(LesMesures.contour)
                .clip(FormeBouton)
                .background(if (principal) couleurs.accent else couleurs.bouton)
                // Demandé à l'élément lui-même : choisi dès son apparition, il l'annoncerait avant qu'on l'écoute.
                .onFocusChanged { choisi = it.isFocused }
                .focusProperties { canFocus = true }
                .clickable(null, indication = null, role = Role.Button, onClick = action)
                .padding(horizontal = 20.dp, vertical = 10.dp),
        taille = taille,
        alignement = alignement,
        couleur = if (principal) couleurs.surAccent else couleurs.texte,
        gras = principal,
    )
}

@Composable
internal fun Texte(
    texte: String,
    modifier: Modifier = Modifier,
    taille: Int = 18,
    lignes: Int = Int.MAX_VALUE,
    alignement: TextAlign? = null,
    couleur: Color = LesCouleurs.texte,
    gras: Boolean = false,
    /** Hauteur d'une ligne, en part de la taille ; nulle : celle de la police. */
    interligne: Float? = null,
) {
    Text(
        texte,
        modifier = modifier,
        color = couleur,
        fontSize = enSp(taille),
        fontWeight = if (gras) FontWeight.Bold else null,
        letterSpacing = if (taille >= GRAND_TITRE) SERRE else TextUnit.Unspecified,
        lineHeight = interligne?.let { enSp(taille) * it } ?: TextUnit.Unspecified,
        maxLines = lignes,
        textAlign = alignement,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Élément choisi d'un écran, retrouvé au retour. Chaque élément a un nom, qui sert aussi aux essais. */
@Stable
class Selection(
    premier: String,
) {
    private val demandeurs = mutableMapOf<String, FocusRequester>()
    internal var courant by mutableStateOf(premier)
        private set
    internal var demandes by mutableIntStateOf(0)
        private set
    private var cible: String? = null

    fun de(nom: String): Modifier =
        Modifier
            .testTag(nom)
            .focusRequester(demandeur(nom))
            .onFocusChanged { if (it.isFocused) courant = nom }
            .pointerInput(nom) {
                // Un clic de souris ne déplace pas la sélection : on le retient aussi, pour le retour.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    courant = nom
                }
            }

    fun viser(nom: String) {
        // Gardé à part : la disparition d'un bouton déplace la sélection avant notre demande.
        cible = nom
        demandes++
    }

    /** Pour aller à cet élément depuis un autre que son voisin. */
    fun demandeur(nom: String): FocusRequester = demandeurs.getOrPut(nom) { FocusRequester() }

    /** Tout de suite, si l'élément est à l'écran. */
    internal fun demander() {
        demandeurs[cible ?: courant]?.demander()
        cible = null
    }
}

/** Sans effet si l'élément n'est pas à l'écran, ou vient d'en partir : la prochaine flèche en choisira un autre. */
internal fun FocusRequester.demander() {
    try {
        requestFocus()
    } catch (_: IllegalStateException) {
        Unit
    }
}

/** Boutons côte à côte, à la ligne s'il le faut : une souris sans molette latérale les atteint tous. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Boutons(contenu: @Composable () -> Unit) =
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { contenu() }

@Composable
fun rememberSelection(premier: String): Selection {
    val garde = Saver<Selection, String>(save = { it.courant }, restore = { Selection(it) })
    val selection = rememberSaveable(saver = garde) { Selection(premier) }
    Effet(selection.demandes) {
        withFrameNanos { }
        selection.demander()
    }
    return selection
}

/** Titre, contenu qui défile, et bouton « Retour » pour la souris. [bords] : 5 %, car certaines télés rognent. */
@Composable
internal fun Page(
    titre: String,
    selection: Selection,
    retour: (() -> Unit)? = null,
    bords: PaddingValues = PaddingValues(horizontal = 48.dp, vertical = 27.dp),
    contenu: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bords),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Texte(titre, taille = 28, gras = true)
        contenu()
        if (retour != null) Bouton(stringResource(R.string.retour), selection.de("retour"), action = retour)
    }
}

/**
 * Panneau posé sur l'écran ou sur la vidéo. Opaque : rien de ce qui est derrière ne se mêle à ses textes.
 * [defilement] : pour un contenu qui peut dépasser l'écran.
 */
@Composable
internal fun Panneau(
    modifier: Modifier = Modifier,
    defilement: ScrollState? = null,
    contenu: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier =
        modifier
            .clip(FormePanneau)
            .background(LesCouleurs.panneau)
            .then(if (defilement == null) Modifier else Modifier.verticalScroll(defilement))
            .padding(horizontal = 19.dp, vertical = 18.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
    content = contenu,
)

/** Titre d'un panneau, aligné sur le fond des boutons : leur contour déborde un peu, choisi ou non. */
@Composable
internal fun TitreDePanneau(
    texte: String,
    modifier: Modifier = Modifier,
    taille: Int = 20,
) {
    val contour = LesMesures.contour
    val place = modifier.padding(start = contour, end = contour, bottom = 6.dp)
    Texte(texte, place, taille = taille, lignes = 2, gras = true)
}

/** Texte d'un panneau, aligné comme [TitreDePanneau]. */
@Composable
internal fun NoteDePanneau(
    texte: String,
    modifier: Modifier = Modifier,
) {
    val place = modifier.padding(horizontal = LesMesures.contour, vertical = 4.dp)
    Texte(texte, place, taille = 16, couleur = LesCouleurs.texteDoux)
}

/**
 * Rond avec une icône, dont le nom se lit comme un texte. [actif] : ce qu'elle ouvre est déjà affiché.
 * Le contour change de couleur autour d'un rond blanc, où il ne se verrait pas. [surImage] : au bandeau, le rond a
 * toujours un fond, et celui qui est choisi devient blanc. [plein] : icône remplie.
 */
@Composable
internal fun BoutonRond(
    icone: Icone,
    nom: String,
    modifier: Modifier = Modifier,
    actif: Boolean = false,
    surImage: Boolean = false,
    plein: Boolean = false,
    action: () -> Unit,
) {
    val couleurs = LesCouleurs
    val mesures = LesMesures
    var choisi by remember { mutableStateOf(false) }
    val blanc = actif || (surImage && choisi)
    val contour =
        when {
            !choisi || surImage -> Color.Transparent
            actif -> couleurs.accent
            else -> couleurs.contour
        }
    val fond =
        when {
            blanc -> couleurs.actif
            choisi || surImage -> couleurs.bouton
            else -> Color.Transparent
        }
    Box(
        modifier =
            modifier
                .semantics {
                    text = AnnotatedString(nom)
                    selected = actif
                }.border(mesures.contour, contour, FormeRonde)
                .padding(mesures.contour)
                .clip(FormeRonde)
                .background(fond)
                .onFocusChanged { choisi = it.isFocused }
                .focusProperties { canFocus = true }
                .clickable(null, indication = null, role = Role.Button, onClick = action)
                .size(mesures.rond),
        contentAlignment = Alignment.Center,
    ) {
        val couleur =
            when {
                blanc -> couleurs.surActif
                choisi || surImage -> couleurs.texte
                else -> couleurs.texteDiscret
            }
        Dessin(icone, couleur, plein = plein)
    }
}

/** Avancement, de 0 à 1 ; le lecteur d'écran le dit aussi. */
@Composable
internal fun Barre(
    part: Float,
    modifier: Modifier = Modifier,
    hauteur: Dp = 3.dp,
    couleur: Color = LesCouleurs.accent,
    piste: Color = LesCouleurs.piste,
) {
    val sure = part.coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(sure, 0f..1f) }
            .height(hauteur)
            .clip(FormeRonde)
            .background(piste),
    ) {
        val lue = Modifier.fillMaxHeight().fillMaxWidth(sure)
        Box(lue.clip(FormeRonde).background(couleur))
    }
}

/** Première lettre des deux premiers mots ; les signes qui décorent un nom ne comptent pas. */
internal fun initiales(nom: String): String {
    val premieres = nom.split(' ').mapNotNull { mot -> mot.firstOrNull { it.isLetterOrDigit() } }
    return premieres.take(2).joinToString("").uppercase()
}

/**
 * Logo d'une chaîne, sinon ses initiales sur sa teinte. [nom] vide : verrouillée, un cadenas et une couleur neutre.
 * Rien n'est lu : le nom est toujours écrit à côté.
 */
@Composable
internal fun Tuile(
    nom: String,
    logo: ImageBitmap?,
    cote: Dp,
    modifier: Modifier = Modifier,
) {
    val couleurs = LesCouleurs
    val montre = logo.takeIf { nom.isNotEmpty() }
    Box(
        modifier =
            modifier
                .size(cote)
                .clip(FormeTuile)
                .background(if (montre == null) couleurs.teinte(nom) else Color.Transparent)
                .clearAndSetSemantics { testTag = if (montre == null) "tuile" else "tuile-logo" },
        contentAlignment = Alignment.Center,
    ) {
        when {
            nom.isEmpty() -> Dessin(Icone.CADENAS, couleurs.texte, cote = cote * PART_DU_CADENAS)
            montre != null -> Image(montre, contentDescription = null, modifier = Modifier.fillMaxSize())
            else -> {
                val taille = maxOf(INITIALES_MIN, (cote.value * PART_DES_INITIALES).roundToInt())
                Texte(initiales(nom), taille = taille, lignes = 1, gras = true)
            }
        }
    }
}

/** Fond arrondi sous un petit texte, où qu'il soit posé. */
@Composable
internal fun Pastille(
    modifier: Modifier = Modifier,
    couleur: Color = LesCouleurs.pastille,
    contenu: @Composable () -> Unit,
) = Box(
    modifier
        .clip(FormeRonde)
        .background(couleur)
        .padding(horizontal = 14.dp, vertical = 6.dp),
) { contenu() }

/** Heure de la télé, à la minute. */
@Composable
internal fun rememberMaintenant(horloge: () -> Long): Long {
    val maintenant by rememberLu(horloge()) {
        while (true) {
            val lue = horloge()
            value = lue
            delay(MINUTE_MS - lue % MINUTE_MS)
        }
    }
    return maintenant
}

/** [surImage] : la vidéo est derrière, et peut être toute blanche. */
@Composable
internal fun Horloge(
    maintenant: Long,
    surImage: Boolean,
    modifier: Modifier = Modifier,
) = Pastille(
    modifier.testTag("horloge"),
    if (surImage) LesCouleurs.pastille else Color.Transparent,
) { Texte(repere(maintenant, TimeZone.getDefault()), taille = 19, gras = true) }

/**
 * Pour un dégradé plein écran : gardé tel quel tant que lui-même ne change pas. Sinon, chaque déplacement de la
 * sélection par-dessus le ferait repeindre en entier. Rien d'autre ne doit être dedans.
 */
internal fun Modifier.calque(): Modifier = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)

/**
 * Fond de l'accueil. [image] : la vidéo ouverte se voit à travers ; sinon, deux couleurs tirées du nom de la chaîne et
 * des ondes autour de son logo. [bas] : part de l'écran où commencent les rangées, sur un fond uni. [centreX] et
 * [centreY] : endroit du logo, en parts de l'écran.
 */
@Composable
internal fun FondVedette(
    nom: String,
    image: Boolean,
    bas: Float,
    modifier: Modifier = Modifier,
    centreX: Float = CENTRE_X,
    centreY: Float = bas * CENTRE_Y,
) {
    val couleurs = LesCouleurs
    val large = LesMesures.large
    Spacer(
        modifier.fillMaxSize().calque().drawWithCache {
            val teinte = couleurs.teinte(nom)
            val centre = Offset(size.width * centreX, size.height * centreY)
            val ciel =
                Brush.linearGradient(
                    0f to couleurs.voisine(nom).copy(alpha = CIEL),
                    0.55f to teinte.copy(alpha = 0.62f),
                    1f to teinte.copy(alpha = 0.1f),
                    start = Offset(size.width, 0f),
                    end = Offset(size.width * 0.35f, size.height * 0.9f),
                )
            val halo =
                Brush.radialGradient(
                    0f to teinte.copy(alpha = HALO),
                    1f to teinte.copy(alpha = 0f),
                    center = centre,
                    radius = size.width * 0.42f,
                )
            val sousLesTextes = if (large) SOUS_LES_TEXTES else PARTOUT
            val cote = Brush.horizontalGradient(*sousLesTextes.couleurs(couleurs.fond))
            val nul = (bas - FONDU).coerceAtLeast(0f)
            val sousLesRangees = Degrade(0f to 0f, nul to 0f, bas to 1f, 1f to 1f)
            val fondu = Brush.verticalGradient(*sousLesRangees.couleurs(couleurs.fond))
            val onde = Stroke(1.5.dp.toPx())
            onDrawBehind {
                if (!image) {
                    drawRect(couleurs.fond)
                    drawRect(ciel)
                    drawRect(halo)
                    repeat(ONDES) { rang ->
                        val rayon = (PREMIERE_ONDE + rang * ECART_DES_ONDES).dp.toPx()
                        drawCircle(couleurs.texte, rayon, centre, alpha = ONDE, style = onde)
                    }
                }
                drawRect(cote)
                drawRect(fondu)
            }
        },
    )
}

/**
 * Cartes côte à côte. Comme pour [ColonneChoix], un seul élément reçoit les flèches et seul ce qui se voit existe :
 * après les cartes entières vient celle que le bord de l'écran coupe. [nom] sert aux essais. [options] : appui long,
 * vrai si la touche est encore maintenue ; nul s'il n'y a pas d'actions.
 */
@Composable
internal fun RangeeCartes(
    nom: String,
    fenetre: Fenetre,
    annonce: String,
    largeur: Dp,
    hauteur: Dp,
    deplacer: (Int) -> Boolean,
    valider: () -> Unit,
    viser: (Int) -> Unit,
    options: ((clavier: Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    contenu: @Composable BoxScope.(rang: Int) -> Unit,
) {
    val couleurs = LesCouleurs
    val mesures = LesMesures
    var active by remember { mutableStateOf(false) }
    Row(
        modifier =
            modifier
                .semantics { contentDescription = annonce }
                .onFocusChanged { active = it.isFocused }
                .onKeyEvent { evenement ->
                    val touche = evenement.nativeKeyEvent
                    val appui = evenement.type == KeyEventType.KeyDown
                    when (touche.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            // Au relâchement : la même touche ne doit pas agir aussi dans l'écran suivant.
                            if (appui && touche.repeatCount == 1) options?.invoke(true)
                            if (!appui) valider()
                            true
                        }
                        KeyEvent.KEYCODE_MENU -> true.also { if (!appui) options?.invoke(false) }
                        else -> {
                            val ecart = ecartDe(touche.keyCode, fenetre.lignes)
                            appui && ecart != 0 && (deplacer(ecart) || touche.repeatCount > 0)
                        }
                    }
                }.focusProperties { canFocus = true }
                .focusable()
                .defilement { deplacer(it) }
                .fillMaxWidth()
                .wrapContentWidth(Alignment.Start, unbounded = true),
        horizontalArrangement = Arrangement.spacedBy(mesures.ecart - mesures.contour * 2),
    ) {
        val coupee = minOf(fenetre.nombre - 1, fenetre.premiere + fenetre.lignes)
        for (rang in fenetre.premiere..coupee) {
            key(rang) {
                val choisie = rang == fenetre.choisie
                Box(
                    modifier =
                        Modifier
                            .border(
                                mesures.contour,
                                if (choisie && active) couleurs.contour else Color.Transparent,
                                Forme,
                            ).padding(mesures.contour)
                            .size(largeur, hauteur)
                            .clip(Forme)
                            .focusProperties { canFocus = false }
                            .combinedClickable(
                                onLongClick =
                                    options?.let { ouvrir ->
                                        {
                                            viser(rang)
                                            ouvrir(false)
                                        }
                                    },
                            ) {
                                viser(rang)
                                valider()
                            }.testTag(if (choisie) "$nom-choisie" else nom),
                ) { contenu(rang) }
            }
        }
    }
}

/** Une carte, ou une rangée entière. 0 : la touche ne déplace rien. */
private fun ecartDe(
    touche: Int,
    page: Int,
): Int =
    when (touche) {
        KeyEvent.KEYCODE_DPAD_LEFT -> -1
        KeyEvent.KEYCODE_DPAD_RIGHT -> 1
        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> -page
        KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> page
        else -> 0
    }
