package app.zapea.coeur.lecture

import app.zapea.coeur.listes.Abonnement

/** À quoi sert une connexion vidéo. Les textes, listes et guides, ne comptent pas (D-39). */
enum class Usage { LECTURE, ENREGISTREMENT }

/** Connexion vidéo ouverte, ou demandée. */
interface Tenue {
    val abonnement: Abonnement
    val usage: Usage
}

/**
 * Ce qui doit fermer avant [demande], la plus ancienne d'abord. Nul : refusée, et rien ne ferme. Un enregistrement
 * n'est jamais fermé. Le nombre permis est celui de la demande, le plus récent connu.
 */
fun <T : Tenue> aFermer(
    tenues: List<T>,
    demande: Tenue,
): List<T>? {
    val siennes = tenues.filter { it.abonnement == demande.abonnement }
    val (enregistrements, lectures) = siennes.partition { it.usage == Usage.ENREGISTREMENT }
    val permises = demande.abonnement.permises
    if (enregistrements.size >= permises) return null
    return when (demande.usage) {
        // Une seule vidéo à l'écran, même si l'autre vient d'un autre abonnement.
        Usage.LECTURE -> tenues.filter { it.usage == Usage.LECTURE }
        Usage.ENREGISTREMENT -> lectures.take(maxOf(0, siennes.size + 1 - permises))
    }
}
