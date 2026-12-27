package app.zapea.tv.ecrans

import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zapea.tv.R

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
 * Au repos, un bouton : le traverser aux flèches n'ouvre pas le clavier. OK ou un clic ouvre la saisie ;
 * « Suivant », haut, bas ou Retour la referment, et appellent [fini].
 */
@Composable
internal fun Champ(
    reglage: ReglageChamp,
    valeur: String,
    selection: Selection,
    fini: () -> Unit = {},
    changer: (String) -> Unit,
) {
    var ouvert by remember { mutableStateOf(false) }
    val titre = stringResource(reglage.titre)
    val secret = reglage.genre == KeyboardType.Password
    if (!ouvert) {
        val montree = if (secret && valeur.isNotEmpty()) POINTS else valeur
        val exemple = reglage.exemple?.let { stringResource(it) }.orEmpty()
        Bouton(stringResource(R.string.champ, titre, montree.ifEmpty { exemple }), selection.de(reglage.nom)) {
            ouvert = true
        }
        return
    }
    val fermer: (String) -> Unit = {
        ouvert = false
        fini()
        selection.viser(it)
    }
    BackHandler { fermer(reglage.nom) }
    Texte(titre)
    SansApprentissage { Saisie(reglage, valeur, changer, fermer) }
}

@Composable
private fun Saisie(
    reglage: ReglageChamp,
    valeur: String,
    changer: (String) -> Unit,
    fermer: (String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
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
        textStyle = TextStyle(color = TexteClair, fontSize = 18.sp),
        cursorBrush = SolidColor(Accent),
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
            Box(
                Modifier
                    .clip(Forme)
                    .background(FondBouton)
                    .border(3.dp, Accent, Forme)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) { champ() }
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
