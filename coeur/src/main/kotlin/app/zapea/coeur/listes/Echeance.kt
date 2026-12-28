package app.zapea.coeur.listes

const val HEURE_MS = 3_600_000L
private val PASSAGERS =
    setOf(
        CauseEchec.SANS_REPONSE,
        CauseEchec.COUPEE,
        CauseEchec.SERVEUR,
        CauseEchec.INTROUVABLE,
        CauseEchec.A_RESSAISIR,
    )

/** Dernier succès, dernier essai et sa cause d'échec éventuelle. */
data class Historique(
    val importee: Long?,
    val tentative: Long?,
    val echec: CauseEchec?,
)

/**
 * Faut-il mettre la liste à jour ? Un refus attend un délai complet : insister peut faire bloquer le compte.
 * Une date dans le futur vient d'une horloge fausse : la liste est alors échue.
 */
fun estEchue(
    maintenant: Long,
    historique: Historique,
    delai: Long,
): Boolean {
    val importee = historique.importee ?: 0
    val tentative = historique.tentative ?: 0
    if (importee > maintenant || tentative > maintenant) return true
    if (maintenant - importee < delai) return false
    val attente =
        when (historique.echec) {
            null, CauseEchec.HORS_LIGNE -> 0
            in PASSAGERS -> minOf(HEURE_MS, delai)
            else -> delai
        }
    return maintenant - tentative >= attente
}
