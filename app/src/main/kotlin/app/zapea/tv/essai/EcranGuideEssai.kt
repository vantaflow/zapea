package app.zapea.tv.essai

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.essai.GuideFabrique
import app.zapea.coeur.essai.sensDuParcours
import app.zapea.coeur.guide.Cadre
import app.zapea.tv.R
import app.zapea.tv.ecrans.Bouton
import app.zapea.tv.ecrans.EtatGuide
import app.zapea.tv.ecrans.Fond
import app.zapea.tv.ecrans.GrilleGuide
import app.zapea.tv.ecrans.Texte
import app.zapea.tv.ecrans.annonce
import kotlinx.coroutines.delay

private const val JOUR = 86_400_000L
private const val DEMI_HEURE = 1_800_000L
const val DEPLACEMENTS = 6_000
const val UNE_MINUTE = 600
private const val PAUSE_MS = 100L

/** Un jour passé et trois à venir, comme le vrai guide. */
fun etatFabrique(maintenant: Long = System.currentTimeMillis()): EtatGuide {
    val rond = maintenant - Math.floorMod(maintenant, DEMI_HEURE)
    val cadre = Cadre(debut = rond - JOUR, fin = rond + 3 * JOUR)
    val source = GuideFabrique(cadre.debut, cadre.fin)
    return EtatGuide(cadre, source, cadre.ouvrir(source.nombre, ligne = 0, maintenant))
}

/** Écran provisoire de S-03 : la vraie grille, avec dix mille chaînes inventées et ses mesures. */
@Composable
fun EcranGuideEssai(quitter: () -> Unit) {
    val etat = remember { etatFabrique() }
    val mesures = remember { MesuresGuide() }
    var parcours by remember { mutableStateOf(false) }
    var fait by remember { mutableIntStateOf(0) }
    BackHandler(onBack = quitter)
    GuideMesure(etat, mesures)
    LaunchedEffect(parcours) {
        if (!parcours) return@LaunchedEffect
        mesures.recommencerMemoire()
        repeat(DEPLACEMENTS) {
            mesures.appui(SystemClock.uptimeMillis(), etat.position)
            etat.deplacer(sensDuParcours(it))
            fait = it + 1
            delay(PAUSE_MS)
            if (fait % UNE_MINUTE == 0) mesures.releverMemoire()
        }
        parcours = false
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .keepScreenOn()
                .background(Fond)
                .padding(horizontal = 48.dp, vertical = 27.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Texte(etat.annonce(), taille = 16)
        GrilleGuide(
            etat,
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown) mesures.appui(it.nativeKeyEvent.eventTime, etat.position)
                    false
                },
        )
        val chiffres = arrayOf<Any>(mesures.nombre, mesures.pire, mesures.lents, mesures.hausseMemoire)
        Texte(stringResource(R.string.guide_mesures, *chiffres), taille = 14)
        val texte =
            if (parcours) {
                stringResource(R.string.guide_parcours_en_cours, fait, DEPLACEMENTS)
            } else {
                stringResource(R.string.guide_parcours)
            }
        Bouton(texte, Modifier.testTag("parcours"), taille = 14) { parcours = true }
    }
}

/** L'image suivant celle du changement marque la fin du déplacement. */
@Composable
fun GuideMesure(
    etat: EtatGuide,
    mesures: MesuresGuide,
) {
    LaunchedEffect(etat.position) {
        withFrameNanos { }
        mesures.image(SystemClock.uptimeMillis())
    }
}
