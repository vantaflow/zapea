package app.zapea.tv.enregistrement

import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.tv.R

/** Pourquoi un enregistrement s'est arrêté, ou n'a pas commencé. */
internal fun texteFin(cause: CauseFin): Int =
    when (cause) {
        CauseFin.ARRETE -> R.string.fin_arrete
        CauseFin.TERMINEE -> R.string.fin_terminee
        CauseFin.DUREE -> R.string.fin_duree
        CauseFin.PLACE -> R.string.fin_place
        CauseFin.SUPPORT -> R.string.fin_support
        CauseFin.ECRITURE -> R.string.fin_ecriture
        CauseFin.CONNEXION -> R.string.fin_connexion
        CauseFin.REFUS -> R.string.fin_refus
        CauseFin.CERTIFICAT -> R.string.echec_certificat
        CauseFin.PROTEGE -> R.string.fin_protege
        CauseFin.FMP4 -> R.string.fin_fmp4
        CauseFin.SON_SEPARE -> R.string.fin_son_separe
        CauseFin.FORMAT -> R.string.fin_format
        CauseFin.VERROUILLEE -> R.string.fin_verrouillee
        CauseFin.ABSENTE -> R.string.fin_absente
        CauseFin.DEJA_EN_COURS -> R.string.fin_deja_en_cours
        CauseFin.ANDROID -> R.string.fin_android
        CauseFin.INTERROMPU -> R.string.fin_interrompu
    }
