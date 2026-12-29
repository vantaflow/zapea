package app.zapea.tv.ecrans

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.repere
import app.zapea.coeur.lecture.Revue
import app.zapea.coeur.lecture.saut
import app.zapea.tv.R
import app.zapea.tv.lecture.Vision
import app.zapea.tv.lecture.Zappeur
import app.zapea.tv.listes.Logos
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

/** Le même bandeau, avec la barre de temps du programme revu. [selection] nulle : sans boutons. */
@Composable
internal fun BoxScope.BandeauRevue(
    vision: Vision,
    revue: Revue,
    commandes: CommandesRevue,
    autres: Commandes,
    logos: Logos,
    selection: Selection?,
    souris: Boolean,
) {
    val heure by rememberLu(revue.depuis, revue) {
        while (true) {
            value = commandes.heure() ?: revue.depuis
            delay(RAFRAICHIR_MS)
        }
    }
    val chaine = vision.regard.chaine
    val marque = stringResource(R.string.revoir_marque)
    // Sans titre, celui-ci n'est pas connu ou se cache derrière le verrou : on dit seulement qu'un moment se revoit.
    val dessus = if (revue.titre == null) chaine.numerote() else "${chaine.numerote()} · $marque"
    val textes = TexteBandeau(dessus, revue.titre ?: marque, "revue-titre")
    val actions =
        listOf(
            ActionRonde("revue-reculer", Icone.RECULER, R.string.reculer) { commandes.sauter(-saut(0)) },
            if (vision.enPause) {
                ActionRonde("revue-pause", Icone.LECTURE, R.string.reprendre, action = commandes.pause)
            } else {
                ActionRonde("revue-pause", Icone.PAUSE, R.string.pause, action = commandes.pause)
            },
            ActionRonde("revue-avancer", Icone.AVANCER, R.string.avancer) { commandes.sauter(saut(0)) },
            ActionRonde("revue-direct", Icone.DIRECT, R.string.revenir_direct, action = commandes.direct),
            ActionRonde("reglages", Icone.SON, R.string.son_et_image, action = autres.sonEtImage),
        )
    val plus = { autres.plus(false) }
    val logo: @Composable (Dp) -> Unit = { Tuile(chaine.nom, rememberLogo(chaine, logos), it) }
    CadreBandeau("bandeau-revue", logo, textes, actions, selection, souris, plus) {
        val fuseau = TimeZone.getDefault()
        val lue = repere(heure, fuseau)
        Texte(repere(revue.debut, fuseau), taille = 14, lignes = 1)
        val duree = maxOf(1, revue.fin - revue.debut)
        BarreDeTemps((heure - revue.debut).toFloat() / duree, Modifier.weight(1f)) { part ->
            commandes.allerA(revue.debut + (duree * part).toLong())
        }
        Texte(repere(revue.fin, fuseau), taille = 14, lignes = 1)
        val ici = if (vision.enPause) stringResource(R.string.revue_en_pause, lue) else lue
        Texte(ici, Modifier.testTag("revue-heure"), 14, lignes = 1, couleur = LesCouleurs.accent, gras = true)
    }
}

/**
 * Un clic va directement à l'endroit visé, en part de la vidéo : plus haute que ce qu'elle montre, pour une souris.
 * [viser] nul : on ne peut pas s'y déplacer.
 */
@Composable
internal fun BarreDeTemps(
    part: Float,
    modifier: Modifier,
    viser: ((Float) -> Unit)?,
) {
    val nom = stringResource(R.string.barre_de_temps)
    val aller by rememberUpdatedState(viser)
    Box(
        modifier =
            modifier
                .height(16.dp)
                .semantics { contentDescription = nom }
                .testTag("barre")
                .pointerInput(Unit) {
                    detectTapGestures { aller?.invoke((it.x / size.width).coerceIn(0f, 1f)) }
                },
        contentAlignment = Alignment.Center,
    ) { Barre(part, hauteur = 5.dp) }
}
