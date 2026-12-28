package app.zapea.tv.ecrans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.lecture.CauseArret
import app.zapea.tv.R
import app.zapea.tv.lecture.EtatLecture

/** Deux actions sous le message. Haut, bas et les touches de chaîne continuent de zapper. */
@Composable
internal fun EcranPanne(
    commandes: Commandes,
    reessayer: () -> Unit,
    direct: (() -> Unit)? = null,
) {
    val selection = rememberSelection("reessayer")
    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { evenement ->
            val action = commandes.zapping(evenement.nativeKeyEvent.keyCode)
            if (evenement.type == KeyEventType.KeyDown) action?.invoke()
            action != null
        },
    ) {
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Bouton(stringResource(R.string.reessayer), selection.de("reessayer"), action = reessayer)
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
