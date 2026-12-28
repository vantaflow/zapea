package app.zapea.tv.ecrans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.Fiche
import app.zapea.coeur.guide.Programme
import app.zapea.coeur.guide.repere
import app.zapea.tv.R
import kotlinx.coroutines.delay
import java.util.TimeZone

private const val REPOS_MS = 150L
private const val RELIRE_MIN_MS = 1_000L
private const val RELIRE_MAX_MS = 600_000L

/** Fiche à jour : relue à la fin du programme, et quand le guide, les listes ou les verrous changent. */
@Composable
internal fun rememberFiche(
    cle: Any?,
    services: Services,
    lire: suspend (Long) -> Fiche?,
): Fiche? {
    val marques by services.donnees.marquages.collectAsState()
    val listes by services.donnees.changements.collectAsState()
    val guides by services.programmes.changements.collectAsState()
    val fiche by produceState<Fiche?>(null, cle, marques, listes, guides) {
        value = null
        // Pendant un défilement rapide, rien n'est lu.
        delay(REPOS_MS)
        while (true) {
            val instant = services.horloge()
            val lue = lire(instant)
            value = lue
            val fin = lue?.finit ?: (instant + RELIRE_MAX_MS)
            delay((fin - instant).coerceIn(RELIRE_MIN_MS, RELIRE_MAX_MS))
        }
    }
    return fiche
}

/** Titre, horaire, résumé et programme suivant. [verrouillee] : rien n'est dit de ce qui passe. */
@Composable
internal fun FicheProgramme(
    fiche: Fiche?,
    verrouillee: Boolean,
    modifier: Modifier = Modifier,
    lignes: Int = 6,
) {
    Column(modifier.testTag("fiche"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val actuel = fiche?.actuel
        val titre =
            when {
                actuel != null -> actuel.programme.titre
                verrouillee -> stringResource(R.string.programme_masque)
                else -> stringResource(R.string.guide_non_communique)
            }
        Texte(titre, Modifier.testTag("fiche-titre"), taille = 20)
        if (actuel != null) {
            Texte(actuel.programme.horaire(), Modifier.testTag("fiche-horaire"), taille = 16)
            actuel.resume?.let { Texte(it, Modifier.testTag("fiche-resume"), taille = 16, lignes = lignes) }
        }
        val suivant = fiche?.suivant
        if (suivant != null) {
            val heure = repere(suivant.debut, TimeZone.getDefault())
            val texte = stringResource(R.string.guide_ensuite, heure, suivant.titre)
            Texte(texte, Modifier.testTag("fiche-suivant"), taille = 16, lignes = 2)
        }
    }
}

@Composable
private fun Programme.horaire(): String {
    val fuseau = TimeZone.getDefault()
    return stringResource(R.string.guide_horaire, repere(debut, fuseau), repere(fin, fuseau))
}
