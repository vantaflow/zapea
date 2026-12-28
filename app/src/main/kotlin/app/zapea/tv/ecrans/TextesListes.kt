package app.zapea.tv.ecrans

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.zapea.coeur.listes.CauseEchec
import app.zapea.tv.R
import app.zapea.tv.donnees.Liste

@StringRes
fun texteEchec(raison: CauseEchec): Int =
    when (raison) {
        CauseEchec.HORS_LIGNE -> R.string.echec_hors_ligne
        CauseEchec.ADRESSE_INVALIDE, CauseEchec.INTROUVABLE -> R.string.echec_introuvable
        CauseEchec.REFUSE -> R.string.echec_refuse
        CauseEchec.EXPIRE -> R.string.arret_expire
        CauseEchec.PAS_UNE_LISTE -> R.string.echec_pas_une_liste
        CauseEchec.SANS_REPONSE -> R.string.echec_sans_reponse
        CauseEchec.SERVEUR -> R.string.echec_serveur
        CauseEchec.CERTIFICAT -> R.string.echec_certificat
        CauseEchec.VIDE -> R.string.echec_vide
        CauseEchec.AUCUNE_CHAINE -> R.string.echec_aucune_chaine
        CauseEchec.TROP_GROS -> R.string.echec_trop_gros
        CauseEchec.COUPEE -> R.string.echec_coupee
        CauseEchec.A_RESSAISIR -> R.string.echec_a_ressaisir
        CauseEchec.ENREGISTREMENT -> R.string.echec_enregistrement
    }

/** État d'une liste en une ligne. [lues] : chaînes déjà lues si une mise à jour est en cours. */
@Composable
internal fun Liste.enClair(lues: Int?): String {
    val date = historique.importee?.let { jour(it) }.orEmpty()
    val echec = historique.echec
    return when {
        lues != null && date.isEmpty() -> stringResource(R.string.etat_en_cours, lues)
        lues != null -> stringResource(R.string.etat_en_cours_gardee, lues, date)
        aRessaisir -> stringResource(R.string.echec_a_ressaisir)
        !active -> stringResource(R.string.etat_desactivee)
        echec != null -> {
            val gardee = stringResource(R.string.etat_echec, date)
            stringResource(R.string.etat_echec_cause, gardee, stringResource(texteEchec(echec)))
        }
        historique.importee == null -> stringResource(R.string.etat_jamais)
        else -> stringResource(R.string.etat_pret, chaines, date)
    }
}
