package app.zapea.coeur.listes

import java.net.URLDecoder
import java.text.Normalizer

private const val NOM_MAX = 200
private val CONTROLES = Regex("[\\p{Cntrl}\\p{Cf}\\s]+")
private val DANS_UN_NOM = Regex("://|%3A%2F%2F|username=|password=", RegexOption.IGNORE_CASE)
private val CHAINE_NUMEROTEE = Regex("\\d+(?:\\.\\w+)?")
private val PARAMETRES_SECRETS =
    setOf(
        "username",
        "user",
        "login",
        "password",
        "pass",
        "pwd",
        "token",
        "access_token",
        "play_token",
        "auth",
        "mac",
        "signature",
        "sig",
        "hash",
        "expires",
        "expire",
        "exp",
        "session",
        "sessionid",
    )

/** Identifiant et code écrits dans l'adresse d'une liste, pour les retirer de celles des chaînes. */
fun compteDe(adresse: String): Pair<String, String>? {
    val parametres = adresse.substringAfter('?', "").substringBefore('#').split('&')
    val valeurs = parametres.associate { it.substringBefore('=').lowercase() to decoderUrl(it.substringAfter('=', "")) }
    val utilisateur = valeurs["username"].orEmpty()
    val code = valeurs["password"].orEmpty()
    return if (utilisateur.isEmpty() || code.isEmpty()) null else utilisateur to code
}

/** Dossiers qui précèdent l'identifiant et le code. Ceux des chaînes ne changent plus : leurs repères sont gardés. */
private val DOSSIERS = setOf("live")
private val DOSSIERS_FILMS = setOf("movie", "series")

/**
 * Adresse sans ce qui change ou identifie, pour reconnaître une chaîne, ou un [film], d'un import à l'autre.
 * Dans le doute, un morceau est gardé : confondre deux chaînes serait pire que d'en perdre une.
 */
fun repere(
    adresse: String,
    compte: Pair<String, String>? = null,
    film: Boolean = false,
): String? {
    val utile = adresse.substringBefore('|').substringBefore('#').trim()
    val suite = utile.substringAfter("://", "")
    val coupe = suite.indexOfFirst { it == '/' || it == '?' }.let { if (it < 0) suite.length else it }
    val hote = suite.substring(0, coupe).substringAfterLast('@').lowercase()
    val serveur = hote.removeSuffix(":80").removeSuffix(":443")
    val reste = suite.substring(coupe)
    val morceaux = reste.substringBefore('?').split('/').filter { it.isNotEmpty() }
    val chemin = sansCompte(morceaux, compte, if (film) DOSSIERS_FILMS else DOSSIERS)
    val parametres =
        reste
            .substringAfter('?', "")
            .split('&')
            .filter { it.isNotEmpty() && it.substringBefore('=').lowercase() !in PARAMETRES_SECRETS }
            .sorted()
    if (serveur.isEmpty() || (chemin.isEmpty() && parametres.isEmpty())) return null
    return "$serveur/${chemin.joinToString("/")}?${parametres.joinToString("&")}"
}

/** Clé d'une chaîne de liste M3U ; le nom y reste entier. */
fun cleM3u(
    tvg: String,
    nom: String,
): String = "m:" + Normalizer.normalize("${tvg.replace('|', ' ')}|$nom", Normalizer.Form.NFC)

/** Nom affichable : une ligne, courte, et sans adresse ni identifiant glissé dedans. */
fun nettoyerNom(
    texte: String,
    max: Int = NOM_MAX,
): String {
    // Le mot entier part avec le motif ; cherché ainsi, le temps reste proportionnel à la longueur du texte.
    var fin = DANS_UN_NOM.find(texte)?.range?.first ?: texte.length
    if (fin < texte.length) {
        while (fin > 0 && !texte[fin - 1].isWhitespace()) fin--
    }
    val coupe = texte.substring(0, fin)
    return coupe.replace(CONTROLES, " ").trim().take(max)
}

private fun sansCompte(
    morceaux: List<String>,
    compte: Pair<String, String>?,
    dossiers: Set<String>,
): List<String> {
    val clairs = morceaux.map(::decoderUrl)
    val paires = clairs.zipWithNext()
    var debut = paires.indexOfFirst { it == compte }.takeIf { it >= 0 }
    if (debut == null && morceaux.size >= 4 && morceaux.last().matches(CHAINE_NUMEROTEE)) {
        debut = (morceaux.size - 3).takeIf { morceaux[it - 1].lowercase() in dossiers }
    }
    if (debut == null) return morceaux
    val gardes = morceaux.filterIndexed { i, _ -> i != debut && i != debut + 1 }
    val sansLive = gardes.filterNot { it.equals("live", ignoreCase = true) }
    return sansLive.dropLast(1) + sansLive.takeLast(1).map { it.substringBeforeLast('.') }
}

private fun decoderUrl(texte: String): String =
    try {
        URLDecoder.decode(texte.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        texte
    }
