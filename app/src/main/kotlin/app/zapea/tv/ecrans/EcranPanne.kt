package app.zapea.tv.ecrans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zapea.coeur.lecture.CauseArret
import app.zapea.tv.R
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Vision
import app.zapea.tv.listes.Logos

/** Part de l'écran où finit le message ; les boutons commencent dessous, quelle que soit sa longueur. */
private const val FIN_DU_MESSAGE = 0.58f

/** Lueur derrière le logo : légère, pour que le message se lise partout. */
internal const val LUEUR = 0.55f

/**
 * Cache l'image de la chaîne précédente jusqu'à l'arrivée de la nouvelle, et dit ce qui se passe. Une radio y reste.
 * Verrouillée, la chaîne n'y montre qu'un cadenas. [muet] : un panneau est posé au milieu, seul le fond reste.
 */
@Composable
internal fun Voile(
    vision: Vision?,
    logos: Logos,
    muet: Boolean = false,
) {
    val couleurs = LesCouleurs
    val chaine = vision?.regard?.chaine
    val teinte = couleurs.teinte(chaine?.nom.orEmpty())
    Box(Modifier.fillMaxSize().testTag("voile")) {
        Spacer(
            Modifier.fillMaxSize().calque().drawWithCache {
                val centre = Offset(size.width / 2, size.height * 0.4f)
                val couleursDuHalo = listOf(teinte.copy(alpha = LUEUR), teinte.copy(alpha = 0f))
                val halo = Brush.radialGradient(couleursDuHalo, centre, size.maxDimension * 0.45f)
                onDrawBehind {
                    drawRect(couleurs.fond)
                    if (chaine != null) drawRect(halo)
                }
            },
        )
        if (vision != null && chaine != null && !muet) {
            Column(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(FIN_DU_MESSAGE).padding(horizontal = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
            ) {
                Tuile(chaine.nom, rememberLogo(chaine, logos, grand = true), 96.dp)
                val nom = Modifier.padding(top = 18.dp)
                Texte(chaine.numerote(), nom, taille = 28, lignes = 2, gras = true, alignement = TextAlign.Center)
                if (vision.etat !is EtatLecture.Image) {
                    Texte(
                        messageLecture(vision.etat),
                        Modifier
                            .padding(top = 8.dp)
                            .testTag("message-lecture")
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        couleur = couleurs.texteDoux,
                        alignement = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** Deux actions sous le message. Haut, bas et les touches de chaîne continuent de zapper. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EcranPanne(
    commandes: Commandes,
    reessayer: () -> Unit,
    direct: (() -> Unit)? = null,
) {
    val selection = rememberSelection("reessayer")
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).onPreviewKeyEvent { evenement ->
            val action = commandes.zapping(evenement.nativeKeyEvent.keyCode)
            if (evenement.type == KeyEventType.KeyDown) action?.invoke()
            action != null
        },
    ) {
        Spacer(Modifier.weight(FIN_DU_MESSAGE))
        FlowRow(
            modifier = Modifier.weight(1f - FIN_DU_MESSAGE).fillMaxWidth().padding(top = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Bouton(
                stringResource(R.string.reessayer),
                selection.de("reessayer"),
                principal = true,
                action = reessayer,
            )
            if (direct != null) {
                Bouton(stringResource(R.string.revenir_direct), selection.de("revue-direct"), action = direct)
            }
            Bouton(stringResource(R.string.autre_chaine), selection.de("autre-chaine"), action = commandes.liste)
        }
    }
}

/** Ce que l'écran dit quand il n'y a pas d'image. */
@Composable
internal fun messageLecture(etat: EtatLecture): String =
    when (etat) {
        is EtatLecture.Echec -> stringResource(texteArret(etat.cause))
        is EtatLecture.Essai ->
            if (etat.refus) {
                stringResource(R.string.lecture_essai_refus)
            } else {
                stringResource(R.string.lecture_essai, etat.numero, etat.sur)
            }
        EtatLecture.Verrou -> stringResource(R.string.lecture_verrou)
        EtatLecture.HorsLigne -> stringResource(R.string.lecture_hors_ligne)
        else -> stringResource(R.string.lecture_attente)
    }

private fun texteArret(cause: CauseArret): Int =
    when (cause) {
        CauseArret.A_RESSAISIR -> R.string.echec_a_ressaisir
        CauseArret.ABSENTE -> R.string.arret_absente
        CauseArret.MUETTE -> R.string.lecture_muette
        CauseArret.REFUS -> R.string.arret_refus
        CauseArret.PEUT_ETRE_COMPLET -> R.string.arret_peut_etre
        CauseArret.COMPLET -> R.string.arret_complet
        CauseArret.EXPIRE -> R.string.arret_expire
        CauseArret.FORMAT -> R.string.lecture_format
        CauseArret.PROTEGE -> R.string.arret_protege
        CauseArret.CERTIFICAT -> R.string.echec_certificat
        CauseArret.ENREGISTREMENT_EN_COURS -> R.string.arret_enregistrement
        CauseArret.SANS_RELECTURE -> R.string.revoir_absent
        CauseArret.TROP_ANCIEN -> R.string.revoir_trop_ancien
        CauseArret.PAS_FINI -> R.string.revoir_pas_fini
        CauseArret.FINIE -> R.string.revoir_fini
    }
