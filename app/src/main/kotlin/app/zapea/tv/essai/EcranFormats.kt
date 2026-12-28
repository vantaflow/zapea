package app.zapea.tv.essai

import android.os.Build
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.zapea.coeur.essai.Cause
import app.zapea.coeur.essai.Jugement
import app.zapea.coeur.essai.Verdict
import app.zapea.tv.BuildConfig
import app.zapea.tv.R
import app.zapea.tv.ecrans.Bouton
import app.zapea.tv.ecrans.Effet
import app.zapea.tv.ecrans.Fond
import app.zapea.tv.ecrans.Texte
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.lecture.LecteurMedia3
import java.text.DateFormat
import java.util.Date

/** Enchaîne les essais, puis montre tous les résultats sur un seul écran, facile à photographier. */
@Composable
fun EcranFormats(
    noter: (String, Throwable?) -> Unit,
    quitter: () -> Unit,
) {
    val contexte = LocalContext.current
    val serveurs = remember { ServeursEssai(contexte) }
    val lecteur = remember { LecteurMedia3(contexte, noter) }
    val aFaire = remember { mutableStateListOf(*Essai.entries.toTypedArray()) }
    val resultats = remember { mutableStateMapOf<Essai, Jugement>() }
    DisposableEffect(Unit) {
        onDispose {
            lecteur.fermer()
            serveurs.close()
        }
    }
    BackHandler(onBack = quitter)

    val essai = aFaire.firstOrNull()
    if (essai == null) {
        Tableau(resultats, relancer = { aFaire.add(it) })
    } else {
        key(essai) {
            EssaiEnCours(essai, serveurs, lecteur) {
                resultats[essai] = it
                aFaire.remove(essai)
            }
        }
    }
}

@Composable
private fun EssaiEnCours(
    essai: Essai,
    serveurs: ServeursEssai,
    lecteur: Lecteur,
    fini: (Jugement) -> Unit,
) {
    val contexte = LocalContext.current
    val surface = remember { SurfaceView(contexte) }
    val focus = remember { FocusRequester() }
    var confirme by remember { mutableStateOf(false) }
    var sousTitre by remember { mutableStateOf("") }
    Effet(Unit) {
        focus.requestFocus()
        fini(essayer(essai, serveurs, lecteur, surface, { sousTitre = it }) { confirme })
    }
    Box(Modifier.fillMaxSize().background(Fond)) {
        AndroidView(factory = { surface }, modifier = Modifier.fillMaxSize())
        Column(
            modifier = Modifier.align(Alignment.TopCenter).padding(27.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val nom = stringResource(essai.nom)
            Texte(
                stringResource(R.string.essai_en_cours, essai.ordinal + 1, Essai.entries.size, nom),
                Modifier.background(Fond).padding(8.dp),
            )
            Bouton(
                stringResource(essai.consigne ?: R.string.consigne_attendre),
                Modifier.focusRequester(focus).testTag("consigne"),
            ) { confirme = true }
        }
        if (sousTitre.isNotEmpty()) {
            Texte(sousTitre, Modifier.align(Alignment.BottomCenter).padding(48.dp).background(Fond), taille = 28)
        }
    }
}

@Composable
private fun Tableau(
    resultats: Map<Essai, Jugement>,
    relancer: (Essai) -> Unit,
) {
    val focus = remember { FocusRequester() }
    Effet(Unit) { focus.requestFocus() }
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Fond)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 48.dp, vertical = 27.dp)
                .testTag("tableau"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Texte(stringResource(R.string.essai_formats), taille = 24)
        val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date()) }
        val version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        Texte(stringResource(R.string.appareil, Build.MODEL, Build.VERSION.RELEASE, version, date), taille = 14)
        Texte(stringResource(R.string.aide_resultats), taille = 14)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Essai.entries.chunked((Essai.entries.size + 1) / 2).forEach { colonne ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    colonne.forEach { essai ->
                        val premier = if (essai.ordinal == 0) Modifier.focusRequester(focus) else Modifier
                        val etat = resultats[essai]?.enClair().orEmpty()
                        Bouton(
                            stringResource(R.string.ligne_resultat, stringResource(essai.nom), etat),
                            premier.fillMaxWidth().testTag("resultat-${essai.name}"),
                            taille = 14,
                        ) { relancer(essai) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Jugement.enClair(): String =
    when (verdict) {
        Verdict.LU -> stringResource(R.string.verdict_lu)
        Verdict.A_REVOIR -> stringResource(R.string.verdict_a_revoir)
        Verdict.PAS_DE_REPONSE -> stringResource(R.string.verdict_pas_de_reponse)
        Verdict.NON_LU -> stringResource(R.string.verdict_non_lu, stringResource(texte(cause)))
    }

@StringRes
private fun texte(cause: Cause?): Int =
    when (cause) {
        Cause.NON_PRIS_EN_CHARGE -> R.string.cause_non_pris_en_charge
        Cause.PISTE_ABSENTE -> R.string.cause_piste_absente
        Cause.PAS_D_IMAGE -> R.string.cause_pas_d_image
        Cause.PAS_DE_TEXTE -> R.string.cause_pas_de_texte
        Cause.FIGE -> R.string.cause_fige
        Cause.CERTIFICAT -> R.string.cause_certificat
        Cause.RESEAU -> R.string.verdict_pas_de_reponse
        Cause.AUTRE, null -> R.string.cause_autre
    }
