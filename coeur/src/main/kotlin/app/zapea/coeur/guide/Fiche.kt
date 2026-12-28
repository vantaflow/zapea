package app.zapea.coeur.guide

import app.zapea.coeur.listes.Historique

private const val RETARD_MAX = 2 * JOUR_MS

data class ProgrammeDetaille(
    val programme: Programme,
    val resume: String?,
)

/** Ce qui passe à un instant, et ce qui suit. */
data class Fiche(
    val actuel: ProgrammeDetaille?,
    val suivant: Programme?,
) {
    /** Moment où elle ne sera plus exacte, ou nul. */
    val finit: Long? get() = actuel?.programme?.fin ?: suivant?.debut
}

fun ficheDe(
    lus: List<ProgrammeDetaille>,
    instant: Long,
): Fiche {
    val tries = lus.sortedBy { it.programme.debut }
    // Programmes qui se chevauchent : le dernier commencé est celui qui passe.
    val actuel = tries.lastOrNull { instant in it.programme.debut until it.programme.fin }
    return Fiche(actuel, tries.firstOrNull { it.programme.debut > instant }?.programme)
}

enum class EtatGuides { ABSENT, CHARGEMENT, ANCIEN, PRET }

/** Un guide qui n'a pas pu être mis à jour reste montré, mais son âge est dit. */
fun etatDesGuides(
    guides: List<Historique>,
    enCours: Boolean,
    maintenant: Long,
): EtatGuides {
    val charges = guides.filter { it.importee != null }
    return when {
        charges.isEmpty() -> if (enCours) EtatGuides.CHARGEMENT else EtatGuides.ABSENT
        charges.any { it.estAncien(maintenant) } -> EtatGuides.ANCIEN
        else -> EtatGuides.PRET
    }
}

private fun Historique.estAncien(maintenant: Long): Boolean {
    val age = maintenant - (importee ?: maintenant)
    return age > RETARD_MAX || (age > JOUR_MS && echec != null)
}
