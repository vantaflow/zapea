package app.zapea.coeur.saisie

import app.zapea.coeur.listes.accesM3u
import app.zapea.coeur.listes.accesXtream
import app.zapea.coeur.secrets.Acces
import java.net.URLDecoder

private const val ADRESSE_MAX = 8 * 1024
private const val CHAMP_MAX = 500
private val CHAMPS = setOf("type", "adresse", "serveur", "utilisateur", "code")
private val POURCENT_INVALIDE = Regex("%(?![0-9A-Fa-f]{2})")

/** Accès à la liste envoyée par le téléphone, ou nul si un champ manque, est inconnu, double ou douteux. */
fun lireFormulaire(corps: String): Acces? {
    val champs = mutableMapOf<String, String>()
    for (morceau in corps.split('&')) {
        val nom = morceau.substringBefore('=')
        val valeur = decoder(morceau.substringAfter('=', "")) ?: return null
        val limite = if (nom == "adresse") ADRESSE_MAX else CHAMP_MAX
        val douteux = valeur.length > limite || valeur.any { it.isISOControl() }
        if (nom !in CHAMPS || douteux || champs.put(nom, valeur) != null) return null
    }
    return when (champs["type"]) {
        "M3U" -> accesM3u(champs["adresse"].orEmpty())
        "XTREAM" ->
            accesXtream(champs["serveur"].orEmpty(), champs["utilisateur"].orEmpty(), champs["code"].orEmpty())
        else -> null
    }
}

private fun decoder(texte: String): String? =
    if (POURCENT_INVALIDE.containsMatchIn(texte)) null else URLDecoder.decode(texte, "UTF-8")
