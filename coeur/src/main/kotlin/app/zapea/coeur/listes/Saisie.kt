package app.zapea.coeur.listes

import app.zapea.coeur.secrets.Acces
import java.net.URLDecoder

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

/**
 * Compte caché dans un lien « get.php » de fournisseur, ou nul. Certains refusent ce lien mais acceptent le compte,
 * qui donne aussi l'état de l'abonnement et la relecture.
 */
fun compteDansLien(adresse: String): Acces.Xtream? {
    val lien = accesM3u(adresse)?.adresse ?: return null
    if (!lien.substringBefore('?').endsWith("/get.php", ignoreCase = true)) return null
    val suite = lien.substringAfter('?', "").substringBefore('#')
    val champs = suite.split('&').associate { it.substringBefore('=') to decoder(it.substringAfter('=', "")) }
    return accesXtream(
        lien.substringBefore('?').dropLast("/get.php".length),
        champs["username"].orEmpty(),
        champs["password"].orEmpty(),
    )
}

private fun decoder(texte: String): String =
    try {
        URLDecoder.decode(texte, "UTF-8")
    } catch (_: IllegalArgumentException) {
        texte
    }
