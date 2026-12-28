package app.zapea.coeur.listes

import app.zapea.coeur.secrets.Acces

/**
 * Abonnement chez un fournisseur, et nombre de vidéos qu'il permet à la fois. Deux abonnements sont égaux par leur
 * seule [cle], qui ne dit ni serveur ni utilisateur, et ne sort pas de la mémoire.
 */
class Abonnement(
    private val cle: String,
    permises: Int,
) {
    val permises = maxOf(1, permises)

    override fun equals(other: Any?): Boolean = other is Abonnement && other.cle == cle

    override fun hashCode(): Int = cle.hashCode()

    override fun toString(): String = "Abonnement($permises)"
}

/**
 * Ce qui reconnaît un abonnement ajouté deux fois : serveur et utilisateur, ou adresse de la liste ; nul pour un
 * fichier. Secret : à passer par une empreinte.
 */
fun repereAbonnement(acces: Acces): String? =
    when (acces) {
        is Acces.Xtream -> repereCompte(acces.serveur, acces.utilisateur)
        is Acces.M3u -> {
            val adresse = acces.adresse.substringBefore('#').trim()
            val utilisateur = compteDansLien(adresse)?.utilisateur ?: compteDe(adresse)?.first
            if (utilisateur == null) "liste\n$adresse" else repereCompte(adresse, utilisateur)
        }
        Acces.Fichier -> null
    }

/** Sans protocole ni port : un fournisseur en a souvent plusieurs pour le même compte. */
private fun repereCompte(
    serveur: String,
    utilisateur: String,
): String {
    val hote = serveurDe(serveur).substringAfter("://").substringBefore('/').substringAfterLast('@')
    // Une adresse IPv6 contient elle-même des « : ».
    val nom = if (hote.startsWith('[')) hote.substringBefore(']') else hote.substringBefore(':')
    return "compte\n${nom.lowercase()}\n$utilisateur"
}
