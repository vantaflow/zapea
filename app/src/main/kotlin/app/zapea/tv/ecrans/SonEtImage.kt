package app.zapea.tv.ecrans

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.lecture.Piste
import app.zapea.coeur.lecture.TypePiste
import app.zapea.coeur.lecture.cadre
import app.zapea.tv.R
import app.zapea.tv.lecture.SousTitre
import app.zapea.tv.lecture.Vision
import java.util.Locale
import kotlin.math.roundToInt

/** Panneau « Son et image ». Chaque choix s'applique tout de suite ; Retour le ferme. */
@Composable
internal fun BoxScope.SonEtImage(
    vision: Vision,
    choisir: (TypePiste, Int?) -> Unit,
    changerFormat: (FormatImage) -> Unit,
    fermer: () -> Unit,
) {
    val sons = vision.pistes.filter { it.type == TypePiste.SON }
    val textes = vision.pistes.filter { it.type == TypePiste.TEXTE }
    val sonChoisi = sons.indexOfFirst { it.choisie }.takeIf { it >= 0 && sons.size > 1 }
    val selection = rememberSelection(sonChoisi?.let { "son-$it" } ?: vision.format.nom())
    Panneau(aDroite(LesMesures).width(320.dp).testTag("son-et-image"), rememberScrollState()) {
        TitreDePanneau(stringResource(R.string.son))
        if (sons.size > 1) {
            sons.forEachIndexed { rang, piste ->
                BoutonPiste(piste, rang, selection, "son-$rang") { choisir(TypePiste.SON, rang) }
            }
        } else {
            NoteDePanneau(stringResource(R.string.son_unique), Modifier.testTag("son-unique"))
        }
        TitreDePanneau(stringResource(R.string.sous_titres), Modifier.padding(top = 10.dp))
        if (textes.isEmpty()) {
            NoteDePanneau(stringResource(R.string.sous_titres_absents), Modifier.testTag("sous-titres-absents"))
        } else {
            BoutonChoix(stringResource(R.string.aucun), textes.none { it.choisie }, selection.de("texte-aucun")) {
                choisir(TypePiste.TEXTE, null)
            }
            textes.forEachIndexed { rang, piste ->
                BoutonPiste(piste, rang, selection, "texte-$rang") { choisir(TypePiste.TEXTE, rang) }
            }
        }
        TitreDePanneau(stringResource(R.string.image), Modifier.padding(top = 10.dp))
        FormatImage.entries.forEach { format ->
            val texte = stringResource(format.texte())
            BoutonChoix(texte, format == vision.format, selection.de(format.nom())) { changerFormat(format) }
        }
        Spacer(Modifier.height(10.dp))
        Bouton(stringResource(R.string.retour), selection.de("fermer").fillMaxWidth(), action = fermer)
    }
}

private fun FormatImage.nom() = "image-${name.lowercase()}"

private fun FormatImage.texte(): Int =
    when (this) {
        FormatImage.AJUSTE -> R.string.format_ajuste
        FormatImage.REMPLI -> R.string.format_rempli
        FormatImage.ZOOM -> R.string.format_zoom
    }

@Composable
private fun BoutonPiste(
    piste: Piste,
    rang: Int,
    selection: Selection,
    nom: String,
    choisir: () -> Unit,
) {
    val langue = piste.langue?.let { Locale.forLanguageTag(it).getDisplayLanguage(langueCourante()) }?.ifBlank { null }
    val titre = langue ?: piste.nom ?: stringResource(R.string.piste_numero, rang + 1)
    if (piste.lisible) {
        BoutonChoix(titre, piste.choisie, selection.de(nom), choisir)
    } else {
        NoteDePanneau(stringResource(R.string.piste_non_lue, titre))
    }
}

@Composable
private fun BoutonChoix(
    texte: String,
    actif: Boolean,
    modifier: Modifier,
    choisir: () -> Unit,
) = Bouton(if (actif) stringResource(R.string.choix_actif, texte) else texte, modifier.fillMaxWidth(), action = choisir)

/** Donne à la vidéo sa place, sans jamais recréer sa surface. En zoom, elle dépasse de l'écran. */
internal fun Modifier.dansLeCadre(
    format: FormatImage,
    ratio: Float,
): Modifier =
    layout { mesurable, contraintes ->
        val largeur = contraintes.maxWidth
        val hauteur = contraintes.maxHeight
        val (l, h) = cadre(format, ratio, largeur.toFloat(), hauteur.toFloat())
        val contenu = mesurable.measure(Constraints.fixed(l.roundToInt(), h.roundToInt()))
        layout(largeur, hauteur) {
            contenu.place((largeur - contenu.width) / 2, (hauteur - contenu.height) / 2)
        }
    }

/**
 * Les sous-titres dessinés par la chaîne gardent leur place dans l'image entière, même en zoom. [sousBandeau] : le
 * bandeau est là, le texte passe au-dessus au lieu de se mêler au sien.
 */
@Composable
internal fun BoxScope.SousTitres(
    lus: List<SousTitre>,
    ratio: Float,
    sousBandeau: Boolean = false,
) {
    BoxWithConstraints(Modifier.dansLeCadre(FormatImage.AJUSTE, ratio)) {
        lus.filter { it.image != null }.forEach { lu ->
            Dessin(
                lu,
                Modifier
                    .offset(maxWidth * lu.gauche, maxHeight * lu.haut)
                    .size(maxWidth * lu.largeur, maxHeight * lu.hauteur),
            )
        }
    }
    val texte = lus.mapNotNull { it.texte }.filter { it.isNotBlank() }.joinToString("\n")
    if (texte.isNotEmpty()) {
        val bas = if (sousBandeau) 150.dp else 40.dp
        val place = Modifier.align(Alignment.BottomCenter).padding(start = 48.dp, end = 48.dp, bottom = bas)
        Texte(texte, place.background(FondVoile).padding(8.dp).testTag("sous-titre"), taille = 26)
    }
}

@Composable
private fun Dessin(
    lu: SousTitre,
    modifier: Modifier,
) {
    if (lu.image != null) {
        Image(
            bitmap = lu.image.asImageBitmap(),
            contentDescription = null,
            modifier = modifier.testTag("sous-titre-image"),
            contentScale = ContentScale.FillBounds,
        )
    }
}
