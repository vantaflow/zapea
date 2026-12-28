package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.zapea.tv.R

internal val Fond = Color(0xFF101820)
internal val FondBouton = Color(0xFF22303C)
internal val FondVoile = Color(0xE6101820)
internal val FondChoisi = Color(0xFF3A4C5C)
internal val Accent = Color(0xFFFFB454)
internal val TexteClair = Color(0xFFF2F5F7)
internal val Forme = RoundedCornerShape(8.dp)

/**
 * Bouton du projet : `clickable` répond aux flèches et OK comme à la souris.
 * `canFocus` garde la sélection quand un clic de souris fait passer Android en mode tactile.
 */
@Composable
internal fun Bouton(
    texte: String,
    modifier: Modifier = Modifier,
    taille: Int = 18,
    action: () -> Unit,
) {
    var choisi by remember { mutableStateOf(false) }
    Texte(
        texte,
        modifier =
            modifier
                .scale(if (choisi) 1.02f else 1f)
                .clip(Forme)
                .background(FondBouton)
                .border(3.dp, if (choisi) Accent else Color.Transparent, Forme)
                // Demandé à l'élément lui-même : choisi dès son apparition, il l'annoncerait avant qu'on l'écoute.
                .onFocusChanged { choisi = it.isFocused }
                .focusProperties { canFocus = true }
                .clickable(null, indication = null, role = Role.Button, onClick = action)
                .padding(horizontal = 20.dp, vertical = 10.dp),
        taille = taille,
    )
}

@Composable
internal fun Texte(
    texte: String,
    modifier: Modifier = Modifier,
    taille: Int = 18,
    lignes: Int = Int.MAX_VALUE,
    alignement: TextAlign? = null,
) {
    Text(
        texte,
        modifier = modifier,
        color = TexteClair,
        fontSize = taille.sp,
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
            .focusRequester(demandeurs.getOrPut(nom) { FocusRequester() })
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

    internal fun demander() {
        try {
            demandeurs[cible ?: courant]?.requestFocus()
            cible = null
        } catch (_: IllegalStateException) {
            // Élément retiré entre-temps : la prochaine flèche en choisira un autre.
        }
    }
}

/** Boutons côte à côte, à la ligne s'il le faut : une souris sans molette latérale les atteint tous. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Boutons(contenu: @Composable () -> Unit) =
    FlowRow(
        // La marge laisse la place au bouton choisi, un peu plus grand : sans elle, il serait rogné.
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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

/** Titre, contenu qui défile, et bouton « Retour » pour la souris. Marges de 5 % : certaines télés rognent. */
@Composable
internal fun Page(
    titre: String,
    selection: Selection,
    retour: (() -> Unit)? = null,
    contenu: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 48.dp, vertical = 27.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Texte(titre, taille = 28)
        contenu()
        if (retour != null) Bouton(stringResource(R.string.retour), selection.de("retour"), action = retour)
    }
}
