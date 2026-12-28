package app.zapea.coeur.essai

private const val JOUR = 24 * 60 * 60_000L

/** Guide XMLTV inventé, produit au fil de l'eau. [ids] : identifiant de chaque chaîne. */
fun guideXmltv(
    ids: List<String>,
    debut: Long,
    parChaine: Int,
    minutes: Int = 60,
    resume: String = "Un résumé inventé.",
): Sequence<String> =
    sequence {
        yield("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE tv SYSTEM \"xmltv.dtd\">\n<tv>\n")
        ids.forEach { yield("<channel id=\"$it\"><display-name>Nom $it</display-name></channel>\n") }
        for (n in 0 until parChaine) {
            val de = heure(debut + n * minutes * 60_000L)
            val a = heure(debut + (n + 1) * minutes * 60_000L)
            ids.forEach { id ->
                val textes = "<title lang=\"fr\">Émission $n de $id</title><desc>$resume</desc>"
                yield("<programme start=\"$de\" stop=\"$a\" channel=\"$id\">$textes</programme>\n")
            }
        }
        yield("</tv>\n")
    }

/** Heure au format des guides, en temps universel. */
fun heure(instant: Long): String {
    var jours = Math.floorDiv(instant, JOUR) + 719_468
    val siecles = Math.floorDiv(jours, 146_097L)
    jours -= siecles * 146_097
    val annees = (jours - jours / 1_460 + jours / 36_524 - jours / 146_096) / 365
    val rang = jours - (365 * annees + annees / 4 - annees / 100)
    val m = (5 * rang + 2) / 153
    val jour = rang - (153 * m + 2) / 5 + 1
    val mois = if (m < 10) m + 3 else m - 9
    val annee = annees + siecles * 400 + if (mois <= 2) 1 else 0
    val minutes = Math.floorMod(instant, JOUR) / 60_000
    val deux = { n: Long -> n.toString().padStart(2, '0') }
    return "$annee${deux(mois)}${deux(jour)}${deux(minutes / 60)}${deux(minutes % 60)}00 +0000"
}
