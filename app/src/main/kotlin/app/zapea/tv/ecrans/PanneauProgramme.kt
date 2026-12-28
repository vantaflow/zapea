package app.zapea.tv.ecrans

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.lecture.Disponible
import app.zapea.coeur.lecture.Revue
import app.zapea.coeur.lecture.disponible
import app.zapea.tv.R
import app.zapea.tv.lecture.Regard

/** Moment choisi dans le guide ou la recherche. [titre] nul : rien de communiqué, ou chaîne verrouillée. */
class ProgrammeVise(
    val regard: Regard,
    val debut: Long,
    val fin: Long,
    val titre: String?,
) {
    fun disponible(maintenant: Long): Disponible {
        val chaine = regard.chaine
        // Sans titre, il n'y a rien à revoir, sauf si c'est le verrou qui le cache.
        val mode = chaine.relecture.takeIf { titre != null || chaine.verrouillee }
        return disponible(mode, chaine.relectureJours, debut, fin, maintenant)
    }

    /** Verrouillée : seul le moment est retenu ; le programme sera retrouvé une fois le code donné. */
    fun revoir(): Regard {
        val revue = if (regard.chaine.verrouillee) Revue(debut) else Revue(debut, debut, fin, titre)
        return regard.copy(revue = revue)
    }
}

/** Pour un programme passé ou à venir. */
@Composable
internal fun PanneauProgramme(
    vise: ProgrammeVise,
    maintenant: Long,
    regarder: (Regard) -> Unit,
    fermer: () -> Unit,
    revenir: (() -> Unit)? = null,
) {
    val disponible = vise.disponible(maintenant)
    val revoir = disponible == Disponible.OUI
    val selection = rememberSelection(if (revoir) "programme-revoir" else "programme-regarder")
    BackHandler(onBack = fermer)
    val cadre = Modifier.background(Fond).padding(24.dp)
    Box(cadre.testTag("programme").retenirLaSelection()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vise.titre != null) Texte(vise.titre, taille = 22, lignes = 2)
            if (revoir) {
                val texte = if (vise.regard.chaine.verrouillee) R.string.revoir_moment else R.string.revoir_debut
                Bouton(stringResource(texte), selection.de("programme-revoir")) { regarder(vise.revoir()) }
            } else if (vise.fin <= maintenant) {
                val texte =
                    if (disponible == Disponible.TROP_ANCIEN) R.string.revoir_trop_ancien else R.string.revoir_absent
                Texte(stringResource(texte), Modifier.testTag("programme-message"))
            }
            Bouton(stringResource(R.string.guide_regarder), selection.de("programme-regarder")) {
                regarder(vise.regard)
            }
            if (revenir != null) {
                Bouton(stringResource(R.string.guide_revenir), selection.de("programme-maintenant"), action = revenir)
            }
            Bouton(stringResource(R.string.fermer), selection.de("programme-fermer"), action = fermer)
        }
    }
}

/** Les flèches ne sortent pas du panneau : elles agiraient sur l'écran caché derrière. */
private fun Modifier.retenirLaSelection(): Modifier =
    focusProperties {
        onExit = { if (requestedFocusDirection in FLECHES) cancelFocusChange() }
    }.focusGroup()

private val FLECHES = setOf(FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right)
