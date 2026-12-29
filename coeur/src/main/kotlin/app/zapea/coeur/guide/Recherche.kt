package app.zapea.coeur.guide

private const val TEXTE_MAX = 100
private const val MOTS_MAX = 8

/** Mots cherchés, sans accents, majuscules ni signes. */
class Recherche internal constructor(
    val mots: List<String>,
) {
    private val longs = mots.filter { it.length > 1 }

    /** « rocky 2 » n'est pas « rocky » : un chiffre seul compte. Pas une lettre seule, comme dans « l'ami ». */
    private val precis = mots.filter { it.length > 1 || it.single().isDigit() }

    /**
     * Demandes pour l'index des titres. « coeur » cherche aussi « cœur », que l'index garde tel quel.
     * Les mots ne contiennent que des lettres et des chiffres : aucun signe spécial de l'index ne passe.
     */
    val demandes: List<String> get() = demander(if (longs.isEmpty()) mots else precis)

    /**
     * À demander si [demandes] ne trouve rien : les mêmes sans leurs chiffres seuls. « matrix 1 », tapé avant
     * « matrix 1999 », ne vide pas la liste. Vide s'il n'y a rien de plus large.
     */
    val repli: List<String> get() = if (longs.isEmpty() || precis.size == longs.size) emptyList() else demander(longs)

    /** « a* » ramènerait presque tout : un signe seul est cherché tel quel. */
    private fun demander(voulus: List<String>): List<String> {
        val simple = voulus.joinToString(" ") { if (it.length > 1) "$it*" else it }
        return listOf(simple, simple.replace("oe", "œ").replace("ae", "æ")).distinct()
    }
}

/** Nulle s'il y a moins de deux lettres ou chiffres. */
fun recherche(texte: String): Recherche? {
    val lettres = simplifier(texte.take(TEXTE_MAX)).map { if (it.isLetterOrDigit()) it else ' ' }
    val mots = lettres.joinToString("").split(' ').filter { it.isNotEmpty() }
    return if (mots.sumOf { it.length } < 2) null else Recherche(mots.distinct().take(MOTS_MAX))
}

/** Place d'un programme dans le temps, sans rien dire de son titre. */
data class Place(
    val id: Long,
    val debut: Long,
    val fin: Long,
)

/** En cours, puis à venir du plus proche au plus lointain, puis passés du plus récent au plus ancien. */
fun ordonner(
    places: List<Place>,
    maintenant: Long,
): List<Place> {
    val (finis, autres) = places.partition { it.fin <= maintenant }
    val (enCours, aVenir) = autres.partition { it.debut <= maintenant }
    return enCours.sortedBy { it.debut } + aVenir.sortedBy { it.debut } + finis.sortedByDescending { it.debut }
}
