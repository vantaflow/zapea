package app.zapea.coeur.listes

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private const val SECONDE = 1_000L
private const val MINUTE = 60_000L
private val REPERE = Regex("\\$?\\{([A-Za-z]+)(?::([^}]{1,40}))?\\}")
private val WEB = Regex("https?://.+", RegexOption.IGNORE_CASE)

/** Lettres des dates annoncées par les listes, et leur équivalent ici. */
private val DATES = mapOf('Y' to "yyyy", 'm' to "MM", 'd' to "dd", 'H' to "HH", 'M' to "mm", 'S' to "ss")

/** Période à revoir. [forme] : façon d'écrire l'adresse, quand il y en a plusieurs. */
class Moment(
    val debut: Long,
    val fin: Long,
    val maintenant: Long,
    val forme: Int = 0,
)

/** Fuseau annoncé par un fournisseur ; temps universel s'il est absent ou inconnu. */
fun fuseauDe(nom: String?): TimeZone = TimeZone.getTimeZone(nom ?: "UTC")

internal fun dateDans(
    fuseau: TimeZone,
    forme: String,
    instant: Long,
): String = SimpleDateFormat(forme, Locale.ROOT).apply { timeZone = fuseau }.format(Date(instant))

/**
 * Adresse pour revoir une chaîne M3U, selon ce que sa liste annonce. Nulle si un repère est inconnu
 * ou si l'adresse obtenue n'est pas une adresse web.
 */
fun relectureM3u(
    adresse: String,
    mode: String,
    source: String?,
    moment: Moment,
    fuseau: TimeZone,
): String? {
    // Les options après « | » ne valent que pour le direct.
    val direct = adresse.substringBefore('|')
    val modele =
        when (mode) {
            "default" -> source
            "append" -> source?.let { ajouter(direct, it) }
            "shift" -> ajouter(direct, "?utc={utc}&lutc={lutc}")
            else -> null
        }
    return modele?.let { completer(it, moment, fuseau) }?.takeIf { it.matches(WEB) }
}

/** Une seule marque « ? » par adresse. */
private fun ajouter(
    direct: String,
    suite: String,
): String =
    when {
        '?' in direct && suite.startsWith('?') -> "$direct&${suite.drop(1)}"
        '?' !in direct && suite.startsWith('&') -> "$direct?${suite.drop(1)}"
        else -> direct + suite
    }

private fun completer(
    modele: String,
    moment: Moment,
    fuseau: TimeZone,
): String? {
    var connu = true
    val complet =
        REPERE.replace(modele) { trouve ->
            val valeur = valeur(trouve.groupValues[1], trouve.groupValues[2], moment, fuseau)
            connu = connu && valeur != null
            valeur.orEmpty()
        }
    return complet.takeIf { connu }
}

private fun valeur(
    nom: String,
    suite: String,
    moment: Moment,
    fuseau: TimeZone,
): String? {
    val instant =
        when (nom) {
            "utc", "start" -> moment.debut
            "lutc", "now", "timestamp" -> moment.maintenant
            "utcend", "end" -> moment.fin
            else -> null
        }
    val duree =
        when (nom) {
            "duration" -> moment.fin - moment.debut
            "offset" -> moment.maintenant - moment.debut
            else -> null
        }
    return when {
        instant != null && suite.isEmpty() -> "${instant / SECONDE}"
        instant != null -> suite.map { DATES[it]?.let { f -> dateDans(fuseau, f, instant) } ?: "$it" }.joinToString("")
        duree != null -> diviseur(suite)?.let { "${duree / SECONDE / it}" }
        nom.length == 1 -> DATES[nom.single()]?.let { dateDans(fuseau, it, moment.debut) }
        else -> null
    }
}

private fun diviseur(suite: String): Long? = if (suite.isEmpty()) 1 else suite.toLongOrNull()?.takeIf { it > 0 }

/** Minutes entières qui couvrent la période. */
internal val Moment.minutes: Long get() = maxOf(1, (fin - debut + MINUTE - 1) / MINUTE)
