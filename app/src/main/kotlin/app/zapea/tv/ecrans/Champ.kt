package app.zapea.tv.ecrans

import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** Toujours huit points : la longueur d'un mot de passe ne se voit pas. */
private const val POINTS = "••••••••"

/** Description d'un champ. [nom] sert à la sélection ; [suivant] est l'élément visé par « Suivant ». */
class ReglageChamp(
    val nom: String,
    val titre: Int,
    val suivant: String,
    val exemple: Int? = null,
    val genre: KeyboardType = KeyboardType.Text,
)

/**
 * Au repos, il se choisit comme une ligne : le traverser aux flèches n'ouvre pas le clavier. OK ou un clic ouvre la
 * saisie ; « Suivant », haut, bas ou Retour la referment, et appellent [fini].
 */
@Composable
internal fun Champ(
    reglage: ReglageChamp,
    valeur: String,
    selection: Selection,
    fini: () -> Unit = {},
    icone: Icone? = null,
    changer: (String) -> Unit,
) {
    var ouvert by remember { mutableStateOf(false) }
    val titre = stringResource(reglage.titre)
    val secret = reglage.genre == KeyboardType.Password
    if (!ouvert) {
        var choisi by remember { mutableStateOf(false) }
        val agir =
            Modifier
                .onFocusChanged { choisi = it.isFocused }
                .focusProperties { canFocus = true }
                .clickable(null, indication = null, role = Role.Button) { ouvert = true }
        Cadre(titre, icone, choisi, selection.de(reglage.nom), agir) {
            val montree = if (secret && valeur.isNotEmpty()) POINTS else valeur
            if (montree.isEmpty()) Exemple(reglage) else Texte(montree, lignes = 1)
        }
        return
    }
    val fermer: (String) -> Unit = {
        ouvert = false
        fini()
        selection.viser(it)
    }
    BackHandler { fermer(reglage.nom) }
    SansApprentissage { Saisie(reglage, valeur, icone, changer, fermer) }
}

/** Le même au repos et pendant la saisie : rien ne bouge quand elle commence. [agir] : ce qui le rend choisissable. */
@Composable
private fun Cadre(
    titre: String,
    icone: Icone?,
    choisi: Boolean,
    modifier: Modifier,
    agir: Modifier = Modifier,
    contenu: @Composable () -> Unit,
) {
    val couleurs = LesCouleurs
    val contour = LesMesures.contour
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .border(contour, if (choisi) couleurs.contour else Color.Transparent, Forme)
                .padding(contour)
                .clip(Forme)
                .background(if (choisi) couleurs.bouton else couleurs.panneau)
                .then(agir)
                .padding(horizontal = 15.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icone != null) Dessin(icone, couleurs.texteDiscret)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Texte(titre, taille = 13, lignes = 1, couleur = couleurs.texteDoux)
            contenu()
        }
    }
}

@Composable
private fun Exemple(reglage: ReglageChamp) {
    val texte = reglage.exemple?.let { stringResource(it) }.orEmpty()
    Texte(texte, lignes = 1, couleur = LesCouleurs.texteDiscret)
}

@Composable
private fun Saisie(
    reglage: ReglageChamp,
    valeur: String,
    icone: Icone?,
    changer: (String) -> Unit,
    fermer: (String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    Effet(Unit) { focus.requestFocus() }
    val secret = reglage.genre == KeyboardType.Password
    BasicTextField(
        value = valeur,
        onValueChange = changer,
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("${reglage.nom}-saisie")
                .focusRequester(focus)
                .onPreviewKeyEvent {
                    val sort = it.key == Key.DirectionDown || it.key == Key.DirectionUp
                    if (sort && it.type == KeyEventType.KeyDown) {
                        fermer(if (it.key == Key.DirectionDown) reglage.suivant else reglage.nom)
                    }
                    sort
                },
        singleLine = true,
        textStyle = TextStyle(color = LesCouleurs.texte, fontSize = enSp(18)),
        cursorBrush = SolidColor(LesCouleurs.accent),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = reglage.genre,
                imeAction = ImeAction.Next,
            ),
        keyboardActions = KeyboardActions(onNext = { fermer(reglage.suivant) }),
        decorationBox = { champ ->
            Cadre(stringResource(reglage.titre), icone, choisi = true, Modifier) {
                Box {
                    if (valeur.isEmpty()) Exemple(reglage)
                    champ()
                }
            }
        },
    )
}

/** Demande au clavier de ne rien retenir. Sans effet avant Android 8, qui ne connaît pas cette option. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SansApprentissage(contenu: @Composable () -> Unit) {
    InterceptPlatformTextInput(
        interceptor = { demande, suite ->
            val discrete =
                PlatformTextInputMethodRequest { infos ->
                    demande.createInputConnection(infos).also {
                        infos.imeOptions = infos.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
                }
            suite.startInputMethod(discrete)
        },
        content = contenu,
    )
}

/** Tant que l'écran est affiché : ni capture, ni vignette dans les applications récentes. */
@Composable
internal fun EcranProtege() {
    val fenetre = LocalActivity.current?.window
    DisposableEffect(fenetre) {
        fenetre?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { fenetre?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
