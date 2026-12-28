package app.zapea.coeur.listes

/** « S01E02 », « S01 E02 ». */
private val SAISON_EPISODE =
    Regex("(?<![\\p{L}\\d])S(\\d{1,4})[ ._-]{0,3}E(\\d{1,4})(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)

/** « 1x02 », mais pas « 1920x1080 ». */
private val AVEC_CROIX = Regex("(?<![\\p{L}\\d])(\\d{1,2})x(\\d{2,3})(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
private const val SEPARATEURS = " -–—._:|,"
private const val AVANT = "$SEPARATEURS(["
private const val APRES = "$SEPARATEURS)]"

/** [titre] : ce qui suit le numéro, souvent vide. */
data class NomEpisode(
    val serie: String,
    val saison: Int,
    val numero: Int,
    val titre: String,
)

/** Nul si le nom ne dit pas sa série, sa saison et son numéro. */
fun lireNomEpisode(nom: String): NomEpisode? {
    val trouve = SAISON_EPISODE.find(nom) ?: AVEC_CROIX.find(nom) ?: return null
    val serie = nom.substring(0, trouve.range.first).trimEnd { it in AVANT }.trimStart()
    if (serie.isEmpty()) return null
    val (saison, numero) = trouve.destructured
    val titre = nom.substring(trouve.range.last + 1).trimStart { it in APRES }.trimEnd()
    return NomEpisode(serie, saison.toInt(), numero.toInt(), titre)
}
