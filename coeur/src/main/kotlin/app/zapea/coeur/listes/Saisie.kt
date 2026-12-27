package app.zapea.coeur.listes

import app.zapea.coeur.secrets.Acces

/** Nul si le champ est vide. « http:// » est ajouté s'il manque. */
fun accesM3u(adresse: String): Acces.M3u? {
    val texte = adresse.trim()
    if (texte.isEmpty()) return null
    return Acces.M3u(if ("://" in texte) texte else "http://$texte")
}

/** Nul si un champ est vide. Les espaces copiés avec le texte sont retirés. */
fun accesXtream(
    serveur: String,
    utilisateur: String,
    motDePasse: String,
): Acces.Xtream? {
    val champs = listOf(serveur, utilisateur, motDePasse).map { it.trim() }
    return if (champs.any { it.isEmpty() }) null else Acces.Xtream(champs[0], champs[1], champs[2])
}
