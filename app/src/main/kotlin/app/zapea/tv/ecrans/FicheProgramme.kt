package app.zapea.tv.ecrans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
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

/**
 * Fiche à jour : relue à la fin du programme, et quand le guide, les listes ou les verrous changent. Elle repasse alors
 * par le vide, pour ne rien laisser d'une autre chaîne ; sauf si [garder], donné, est resté le même.
 */
@Composable
internal fun rememberFiche(
    cle: Any?,
    services: Services,
    garder: Any? = null,
    lire: suspend (Long) -> Fiche?,
): Fiche? {
    val gardee = remember { arrayOfNulls<Any>(1) }
    val marques by services.donnees.marquages.observer()
    val listes by services.donnees.changements.observer()
    val guides by services.programmes.changements.observer()
    val fiche by rememberLu<Fiche?>(null, cle, marques, listes, guides) {
        if (garder == null || garder != gardee[0]) value = null
        gardee[0] = garder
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

/** Hauteur du programme en grand : la grille dessous ne bouge pas, que son résumé soit lu, long ou absent. */
private val HAUTEUR_EN_GRAND = 62.dp

/**
 * Programme choisi dans le guide. Son [titre] et ce qui le [situe] sont connus tout de suite ; le [resume] arrive
 * ensuite. [tuile] : la chaîne, à cette taille.
 */
@Composable
internal fun ProgrammeEnGrand(
    titre: String,
    situe: String,
    resume: String?,
    tuile: @Composable (Dp) -> Unit,
) {
    val large = LesMesures.large
    val textes: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            val taille = if (large) 26 else 20
            Texte(titre, Modifier.testTag("fiche-titre"), taille, lignes = 1, gras = true, interligne = 1.15f)
            Texte(situe, Modifier.testTag("fiche-horaire"), 14, lignes = 1, couleur = LesCouleurs.texteDoux)
        }
    }
    val lu: @Composable (Modifier, Int) -> Unit = { modifier, lignes ->
        if (resume != null) {
            val place = modifier.testTag("fiche-resume")
            Texte(resume, place, 15, lignes = lignes, couleur = LesCouleurs.texteDoux, interligne = 1.35f)
        }
    }
    if (large) {
        Row(Modifier.fillMaxWidth().height(HAUTEUR_EN_GRAND), Arrangement.spacedBy(14.dp)) {
            tuile(56.dp)
            textes(Modifier.weight(1f).align(Alignment.CenterVertically))
            if (resume != null) lu(Modifier.weight(1f), 3)
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                tuile(40.dp)
                textes(Modifier.weight(1f))
            }
            Box(Modifier.heightIn(min = 41.dp)) { lu(Modifier, 2) }
        }
    }
}

@Composable
internal fun Programme.horaire(): String {
    val fuseau = TimeZone.getDefault()
    return stringResource(R.string.guide_horaire, repere(debut, fuseau), repere(fin, fuseau))
}
