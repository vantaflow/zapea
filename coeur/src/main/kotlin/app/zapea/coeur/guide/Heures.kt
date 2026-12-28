package app.zapea.coeur.guide

private const val MINUTE = 60_000L
private const val HEURE = 60 * MINUTE
const val JOUR_MS = 24 * HEURE
private const val DECALAGE = "(?:([+-])(\\d{2}):?(\\d{2})|Z|UTC|GMT)?"
private val FORME = Regex("(\\d{4})(\\d{2})(\\d{2})(\\d{2})(\\d{2})(\\d{2})?\\s*$DECALAGE")
private val MOIS = intArrayOf(31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

/** Heure d'un guide, en millisecondes UTC, ou nul. Sans décalage : temps universel, comme le dit le format. */
fun heureXmltv(texte: String): Long? {
    val (a, mo, j, h, mi, s, signe, dh, dm) = FORME.matchEntire(texte.trim())?.destructured ?: return null
    val mois = mo.toInt()
    val jour = j.toInt()
    val valable = mois in 1..12 && jour in 1..MOIS[mois - 1] && h.toInt() < 24 && mi.toInt() < 60
    if (!valable) return null
    val secondes = s.ifEmpty { "0" }.toInt()
    val local = jours(a.toInt(), mois, jour) * JOUR_MS + h.toInt() * HEURE + mi.toInt() * MINUTE + secondes * 1_000L
    if (signe.isEmpty()) return local
    val decalage = dh.toInt() * HEURE + dm.toInt() * MINUTE
    return if (signe == "+") local - decalage else local + decalage
}

/** Jours depuis le 1er janvier 1970. Calcul à la main : les dates modernes de Java manquent avant Android 8. */
private fun jours(
    annee: Int,
    mois: Int,
    jour: Int,
): Long {
    // L'année commence en mars : le jour ajouté des années bissextiles tombe alors à la fin.
    val a = if (mois <= 2) annee - 1L else annee.toLong()
    val m = (mois + 9) % 12
    return 365 * a + a / 4 - a / 100 + a / 400 + (153 * m + 2) / 5 + jour - 1 - 719_468
}
