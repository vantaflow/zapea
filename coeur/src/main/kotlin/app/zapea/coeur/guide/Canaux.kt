package app.zapea.coeur.guide

import java.text.Normalizer
import java.util.Locale

/** Jours gardés à l'import, et donc montrés dans la grille. */
const val JOURS_A_VENIR = 3
const val JOURS_PASSES_MAX = 7

private val ACCENTS = Regex("\\p{Mn}+")
private val ESPACES = Regex("\\s+")

/** Sans accents, majuscules ni espaces en trop. */
fun simplifier(texte: String): String {
    val sansAccents = Normalizer.normalize(texte, Normalizer.Form.NFD).replace(ACCENTS, "")
    val minuscules = sansAccents.replace(ESPACES, " ").trim().lowercase(Locale.ROOT)
    return minuscules.replace("œ", "oe").replace("æ", "ae")
}

/** Ce qui relie une chaîne à un guide : son identifiant, ou son nom si elle n'en a pas. Vide : rien. */
fun cleGuide(
    tvg: String,
    nom: String,
): String {
    val identifiant = simplifier(tvg)
    if (identifiant.isNotEmpty()) return "i:$identifiant"
    return simplifier(nom).ifEmpty { null }?.let { "n:$it" }.orEmpty()
}

/** Fin exclue. */
data class Periode(
    val debut: Long,
    val fin: Long,
)

/** Clés présentes dans les listes, avec leurs jours de passé à garder. */
class Connues(
    private val jours: Map<String, Int>,
    private val maintenant: Long,
) {
    fun periode(cle: String): Periode? {
        val passes = jours[cle] ?: return null
        val debut = maintenant - passes.coerceIn(1, JOURS_PASSES_MAX) * JOUR_MS
        return Periode(debut, maintenant + JOURS_A_VENIR * JOUR_MS)
    }
}

/** Chaîne d'un guide, reliée à une ou plusieurs clés des listes. */
class Canal(
    val cles: Set<String>,
    val periode: Periode,
)
