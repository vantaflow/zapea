package app.zapea.tv.essai

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.tv.BuildConfig
import app.zapea.tv.R
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.ecrans.Bouton
import app.zapea.tv.ecrans.Fond
import app.zapea.tv.ecrans.Texte

const val NOMBRE_LIGNES = 30

private enum class Ecran { ACCUEIL, FORMATS, GUIDE, CHAINES, ZAPPING }

/** Écran provisoire de S-01 : flèches, souris, fichiers et clé USB sur la vraie box. */
@Composable
fun EcranEssai(
    temoin: String,
    donnees: Donnees,
    quitter: () -> Unit,
) {
    var ouvert by rememberSaveable { mutableStateOf(Ecran.ACCUEIL) }
    val accueil = { ouvert = Ecran.ACCUEIL }
    when (ouvert) {
        Ecran.ACCUEIL -> {
            BackHandler(onBack = quitter)
            Accueil(temoin, ouvrir = { ouvert = it })
        }
        Ecran.FORMATS -> EcranFormats(accueil)
        Ecran.GUIDE -> EcranGuideEssai(accueil)
        Ecran.CHAINES -> EcranEssaiChaines(donnees, accueil)
        Ecran.ZAPPING -> EcranEssaiZapping(accueil)
    }
}

@Composable
private fun Accueil(
    temoin: String,
    ouvrir: (Ecran) -> Unit,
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
        BoutonsFichier(Modifier.focusRequester(depart), ouvrir)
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
    ouvrir: (Ecran) -> Unit,
) {
    val contexte = LocalContext.current
    var message by remember { mutableStateOf<Message?>(null) }
    val choisirFichier =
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
        Bouton(stringResource(R.string.ouvrir_fichier), premier.testTag("ouvrir")) {
            lancer(choisirFichier, arrayOf("*/*"))
        }
        Bouton(stringResource(R.string.creer_fichier), Modifier.testTag("creer")) { lancer(creer, "essai-zapea.txt") }
        Bouton(stringResource(R.string.cle_usb), Modifier.testTag("cle")) { message = messageCle(clesUsb(contexte)) }
        Bouton(stringResource(R.string.essai_formats), Modifier.testTag("formats")) { ouvrir(Ecran.FORMATS) }
        Bouton(stringResource(R.string.essai_guide), Modifier.testTag("guide")) { ouvrir(Ecran.GUIDE) }
        Bouton(stringResource(R.string.essai_chaines), Modifier.testTag("mes-chaines")) { ouvrir(Ecran.CHAINES) }
        Bouton(stringResource(R.string.essai_zapping), Modifier.testTag("zapping")) { ouvrir(Ecran.ZAPPING) }
    }
    message?.let { Texte(stringResource(it.texte, *it.valeurs.toTypedArray())) }
}
