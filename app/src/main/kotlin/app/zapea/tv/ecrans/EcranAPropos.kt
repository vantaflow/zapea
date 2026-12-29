package app.zapea.tv.ecrans

import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zapea.coeur.journal.sansAdresses
import app.zapea.tv.BuildConfig
import app.zapea.tv.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val LIGNES_JOURNAL = 200
private const val PAS_DEFILEMENT = 240f
private const val PARAGRAPHE_MAX = 2_000
private val FICHIERS = listOf("licences/composants.txt", "licences/apache-2.0.txt")

@Composable
fun EcranAPropos(
    ouvrir: (Route) -> Unit,
    retour: () -> Unit,
) {
    val selection = rememberSelection("droits")
    Page(stringResource(R.string.a_propos), selection, retour) {
        val version = stringResource(R.string.version_simple, BuildConfig.VERSION_NAME)
        TexteDePage(version, Modifier.testTag("version"), taille = 18)
        val suite: @Composable (Color) -> Unit = { Dessin(Icone.SUITE, it, cote = 18.dp) }
        val ligne: @Composable (String, Int, Ecran) -> Unit = { nom, texte, ecran ->
            Ligne(stringResource(texte), selection.de(nom), apres = suite) { ouvrir(Route(ecran)) }
        }
        ligne("droits", R.string.rappel_droits, Ecran.DROITS)
        ligne("licences", R.string.licences, Ecran.LICENCES)
        ligne("journal", R.string.journal, Ecran.JOURNAL)
        ligne("essais", R.string.ouvrir_essais, Ecran.ESSAIS)
    }
}

@Composable
fun EcranLicences(retour: () -> Unit) {
    val contexte = LocalContext.current
    val texte by rememberLu("") { value = withContext(Dispatchers.IO) { lireLicences(contexte) } }
    LongTexte(R.string.licences, texte, retour)
}

private fun lireLicences(contexte: Context): String =
    FICHIERS.joinToString("\n\n") { nom -> contexte.assets.open(nom).use { it.readBytes().decodeToString() } }

/** Les plus récentes d'abord. Filtré une seconde fois : une ligne écrite par une autre version peut traîner. */
@Composable
fun EcranJournal(
    services: Services,
    retour: () -> Unit,
) {
    val texte by rememberLu("") {
        value =
            withContext(Dispatchers.IO) {
                val lignes = services.journal().lines().filter { it.isNotBlank() }
                val recentes = lignes.takeLast(LIGNES_JOURNAL).asReversed()
                recentes.joinToString("\n\n", transform = ::sansAdresses)
            }
    }
    EcranProtege()
    LongTexte(R.string.journal, texte.ifEmpty { stringResource(R.string.journal_vide) }, retour)
}

/** Le texte reçoit les flèches et défile ; au bout, elles mènent au bouton « Retour ». */
@Composable
private fun LongTexte(
    titre: Int,
    texte: String,
    retour: () -> Unit,
) {
    val selection = rememberSelection("long-texte")
    val defilement = rememberScrollState()
    val portee = rememberPortee()
    var choisi by remember { mutableStateOf(false) }
    val couleurs = LesCouleurs
    val contour = LesMesures.contour
    Halo(TeinteDesPages)
    Column(
        modifier = Modifier.fillMaxSize().padding(LesMesures.bordsDePage),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TitreDePage(stringResource(titre))
        val modifier =
            selection
                .de("long-texte")
                .weight(1f)
                .fillMaxWidth()
                .onKeyEvent { evenement ->
                    val pas = pasVers(evenement.nativeKeyEvent.keyCode, defilement)
                    if (pas != 0f && evenement.type == KeyEventType.KeyDown) {
                        portee.launch { defilement.animateScrollBy(pas) }
                    }
                    pas != 0f
                }.onFocusChanged { choisi = it.isFocused }
                .focusProperties { canFocus = true }
                .focusable()
                .border(contour, if (choisi) couleurs.contour else Color.Transparent, Forme)
                .padding(contour)
                .background(couleurs.panneau, Forme)
                .verticalScroll(defilement)
                .padding(16.dp)
                .semantics(mergeDescendants = true) { }
        // Paragraphe par paragraphe : un seul bloc de douze mille lettres arrête Android 7.1.
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val paragraphes = texte.split("\n\n").flatMap { it.chunked(PARAGRAPHE_MAX) }
            paragraphes.forEach { Texte(it, taille = 14, couleur = couleurs.texteDoux) }
        }
        Bouton(stringResource(R.string.retour), selection.de("retour"), action = retour)
    }
}

private fun pasVers(
    touche: Int,
    defilement: ScrollState,
): Float =
    when {
        touche == KeyEvent.KEYCODE_DPAD_DOWN && defilement.canScrollForward -> PAS_DEFILEMENT
        touche == KeyEvent.KEYCODE_DPAD_UP && defilement.canScrollBackward -> -PAS_DEFILEMENT
        else -> 0f
    }
