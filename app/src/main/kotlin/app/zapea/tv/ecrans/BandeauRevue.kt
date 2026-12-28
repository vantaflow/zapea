package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.repere
import app.zapea.coeur.lecture.Revue
import app.zapea.coeur.lecture.saut
import app.zapea.tv.R
import app.zapea.tv.lecture.Vision
import app.zapea.tv.lecture.Zappeur
import kotlinx.coroutines.delay
import java.util.TimeZone

private const val RAFRAICHIR_MS = 500L

/** Actions pendant une relecture. */
class CommandesRevue(
    val heure: () -> Long?,
    val pause: () -> Unit,
    val sauter: (Long) -> Unit,
    val allerA: (Long) -> Unit,
    val direct: () -> Unit,
) {
    constructor(zappeur: Zappeur) : this(
        heure = zappeur::heureRevue,
        pause = zappeur::basculerPause,
        sauter = zappeur::sauter,
        allerA = zappeur::allerA,
        direct = zappeur::direct,
    )
}

/** Titre, heure, barre de temps et, si [selection] est donnée, les boutons. */
@Composable
internal fun BandeauRevue(
    vision: Vision,
    revue: Revue,
    commandes: CommandesRevue,
    autres: Commandes,
    selection: Selection?,
    modifier: Modifier = Modifier,
) {
    val heure by produceState(revue.depuis, revue) {
        while (true) {
            value = commandes.heure() ?: revue.depuis
            delay(RAFRAICHIR_MS)
        }
    }
    val fuseau = TimeZone.getDefault()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(FondVoile)
                .padding(horizontal = 48.dp, vertical = 20.dp)
                .testTag("bandeau-revue"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Texte(vision.regard.chaine.titre(), taille = 20)
        Texte(revue.titre ?: stringResource(R.string.revoir_marque), Modifier.testTag("revue-titre"), taille = 26)
        val etat = if (vision.enPause) R.string.revue_en_pause else R.string.revue_heure
        val texte = stringResource(etat, repere(heure, fuseau), repere(revue.debut, fuseau), repere(revue.fin, fuseau))
        Texte(texte, Modifier.testTag("revue-heure"))
        BarreDeTemps(revue, heure, commandes.allerA)
        if (selection != null) BoutonsRevue(vision.enPause, commandes, autres, selection)
    }
}

@Composable
private fun BoutonsRevue(
    enPause: Boolean,
    commandes: CommandesRevue,
    autres: Commandes,
    selection: Selection,
) {
    Boutons {
        val pause = if (enPause) R.string.reprendre else R.string.pause
        Bouton(stringResource(pause), selection.de("revue-pause"), action = commandes.pause)
        Bouton(stringResource(R.string.reculer), selection.de("revue-reculer")) { commandes.sauter(-saut(0)) }
        Bouton(stringResource(R.string.avancer), selection.de("revue-avancer")) { commandes.sauter(saut(0)) }
        Bouton(stringResource(R.string.revenir_direct), selection.de("revue-direct"), action = commandes.direct)
        Bouton(stringResource(R.string.son_et_image), selection.de("reglages"), action = autres.sonEtImage)
        Bouton(stringResource(R.string.chaines_titre), selection.de("liste"), action = autres.liste)
        Bouton(stringResource(R.string.guide_titre), selection.de("guide"), action = autres.guide)
    }
}

/** Un clic va directement à l'endroit visé. */
@Composable
private fun BarreDeTemps(
    revue: Revue,
    heure: Long,
    allerA: (Long) -> Unit,
) {
    val duree = maxOf(1, revue.fin - revue.debut)
    val part = ((heure - revue.debut).toFloat() / duree).coerceIn(0f, 1f)
    val nom = stringResource(R.string.barre_de_temps)
    Box(
        Modifier
            .fillMaxWidth()
            .height(16.dp)
            .clip(Forme)
            .background(FondBouton)
            .semantics { contentDescription = nom }
            .testTag("barre")
            .pointerInput(revue.debut, revue.fin) {
                detectTapGestures { allerA(revue.debut + (duree * (it.x / size.width)).toLong()) }
            },
    ) { Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(Accent)) }
}
