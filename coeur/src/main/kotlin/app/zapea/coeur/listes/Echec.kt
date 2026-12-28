package app.zapea.coeur.listes

import java.io.IOException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLPeerUnverifiedException

enum class CauseEchec {
    HORS_LIGNE,
    ADRESSE_INVALIDE,
    INTROUVABLE,
    REFUSE,
    EXPIRE,
    PAS_UNE_LISTE,
    SANS_REPONSE,
    SERVEUR,
    CERTIFICAT,
    VIDE,
    AUCUNE_CHAINE,
    TROP_GROS,
    COUPEE,
    A_RESSAISIR,
    ENREGISTREMENT,
}

/** Volontairement sans message ni cause d'origine : ils contiennent souvent l'adresse. */
class EchecLecture(
    val raison: CauseEchec,
) : IOException()

/** Une liaison chiffrée seulement coupée est une panne de réseau, pas un certificat refusé. */
fun certificatRefuse(erreur: Throwable): Boolean =
    generateSequence(erreur) { it.cause }.take(16).any {
        it is CertificateException || it is CertPathValidatorException || it is SSLPeerUnverifiedException
    }

/**
 * Ce qu'une liste dit d'elle-même. [guides] contient des adresses : à chiffrer. [maison] : vrai si elle vient d'un
 * appareil de la maison, nul si on ne le sait pas.
 */
class InfosListe(
    val guides: List<String> = emptyList(),
    val fuseau: String? = null,
    val ignorees: Int = 0,
    val films: Int = 0,
    val maison: Boolean? = null,
) {
    fun venue(maison: Boolean?): InfosListe = InfosListe(guides, fuseau, ignorees, films, maison)

    override fun toString(): String = "InfosListe(${guides.size}, $fuseau, $ignorees, $films)"
}
