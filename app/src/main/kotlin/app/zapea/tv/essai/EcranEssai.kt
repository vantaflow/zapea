package app.zapea.tv.essai

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.zapea.tv.BuildConfig
import app.zapea.tv.R

const val NOMBRE_LIGNES = 30
internal val Fond = Color(0xFF101820)
private val FondBouton = Color(0xFF22303C)
private val Accent = Color(0xFFFFB454)
private val TexteClair = Color(0xFFF2F5F7)
private val Forme = RoundedCornerShape(8.dp)

/** Écran provisoire de S-01 : flèches, souris, fichiers et clé USB sur la vraie box. */
@Composable
fun EcranEssai(temoin: String) {
    var formats by rememberSaveable { mutableStateOf(false) }
    if (formats) EcranFormats(quitter = { formats = false }) else Accueil(temoin, ouvrirFormats = { formats = true })
}

@Composable
private fun Accueil(
    temoin: String,
    ouvrirFormats: () -> Unit,
) {
    var choisie by rememberSaveable { mutableIntStateOf(0) }
    val depart = remember { FocusRequester() }
    LaunchedEffect(Unit) { depart.requestFocus() }

    Column(
        // Marges de 5 % : certaines télés rognent les bords.
        modifier = Modifier.fillMaxSize().background(Fond).padding(horizontal = 48.dp, vertical = 27.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Texte(stringResource(R.string.titre_essai), taille = 28)
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Texte(stringResource(R.string.version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
            Texte(stringResource(R.string.temoin, temoin))
        }
        BoutonsFichier(Modifier.focusRequester(depart), ouvrirFormats)
        if (choisie > 0) Texte(stringResource(R.string.ligne_choisie, choisie))
        LazyColumn(
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(NOMBRE_LIGNES) { i ->
                Bouton(
                    texte = stringResource(R.string.ligne, i + 1),
                    modifier = Modifier.fillMaxWidth().testTag("ligne-${i + 1}"),
                ) { choisie = i + 1 }
            }
        }
    }
}

@Composable
private fun BoutonsFichier(
    premier: Modifier,
    ouvrirFormats: () -> Unit,
) {
    val contexte = LocalContext.current
    var message by remember { mutableStateOf<Message?>(null) }
    val ouvrir =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
            message = messageFichier(lireFichier(contexte, it))
        }
    val creer =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
            message = messageFichier(ecrireFichier(contexte, it))
        }

    fun <T> lancer(
        lanceur: ActivityResultLauncher<T>,
        entree: T,
    ) {
        try {
            lanceur.launch(entree)
        } catch (_: ActivityNotFoundException) {
            message = messageFichier(ResultatFichier.SelecteurAbsent)
        }
    }

    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Bouton(stringResource(R.string.ouvrir_fichier), premier.testTag("ouvrir")) { lancer(ouvrir, arrayOf("*/*")) }
        Bouton(stringResource(R.string.creer_fichier), Modifier.testTag("creer")) { lancer(creer, "essai-zapea.txt") }
        Bouton(stringResource(R.string.cle_usb), Modifier.testTag("cle")) { message = messageCle(clesUsb(contexte)) }
        Bouton(stringResource(R.string.essai_formats), Modifier.testTag("formats"), action = ouvrirFormats)
    }
    message?.let { Texte(stringResource(it.texte, *it.valeurs.toTypedArray())) }
}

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
    val interactions = remember { MutableInteractionSource() }
    val choisi by interactions.collectIsFocusedAsState()
    Texte(
        texte,
        modifier =
            modifier
                .scale(if (choisi) 1.02f else 1f)
                .clip(Forme)
                .background(FondBouton)
                .border(3.dp, if (choisi) Accent else Color.Transparent, Forme)
                .focusProperties { canFocus = true }
                .clickable(interactions, indication = null, role = Role.Button, onClick = action)
                .padding(horizontal = 20.dp, vertical = 10.dp),
        taille = taille,
    )
}

@Composable
internal fun Texte(
    texte: String,
    modifier: Modifier = Modifier,
    taille: Int = 18,
) {
    Text(texte, modifier = modifier, color = TexteClair, fontSize = taille.sp)
}
