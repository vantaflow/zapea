package app.zapea.coeur.listes

import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.coeur.secrets.Relecture
import java.io.InputStream
import java.net.URLEncoder

private const val JOURS_MAX = 365
private const val GROUPES_MAX = 10_000
internal val IDENTIFIANT = Regex("[A-Za-z0-9._-]{1,64}")
private val FUSEAU = Regex("[A-Za-z0-9_+/-]{1,64}")
private val ETATS_REFUSES = setOf("expired", "banned", "disabled")
private val PAGES = listOf("/player_api.php", "/get.php", "/xmltv.php", "/panel_api.php")

/** Adresses d'appel d'un compte Xtream. Elles contiennent les identifiants : à ne jamais garder en clair. */
class CompteXtream(
    acces: Acces.Xtream,
) {
    private val serveur = serveurDe(acces.serveur)
    private val utilisateur = acces.utilisateur
    private val identifiants =
        "username=${URLEncoder.encode(acces.utilisateur, "UTF-8")}" +
            "&password=${URLEncoder.encode(acces.motDePasse, "UTF-8")}"

    private val chemin = "${enChemin(acces.utilisateur)}/${enChemin(acces.motDePasse)}"

    val compte get() = "$serveur/player_api.php?$identifiants"
    val groupes get() = "$compte&action=get_live_categories"
    val chaines get() = "$compte&action=get_live_streams"
    val categoriesFilms get() = "$compte&action=get_vod_categories"
    val categoriesSeries get() = "$compte&action=get_series_categories"
    val guide get() = "$serveur/xmltv.php?$identifiants"

    /** Vrai si seul le mot de passe peut différer : les mêmes numéros désignent alors les mêmes titres. */
    fun memeCompte(autre: CompteXtream): Boolean =
        serveur.equals(autre.serveur, ignoreCase = true) && utilisateur == autre.utilisateur

    /** Titres d'une seule catégorie, ou nul si son identifiant n'a pas sa place dans une adresse. */
    fun titres(
        sorte: Sorte,
        categorie: String,
    ): String? {
        if (!categorie.matches(IDENTIFIANT)) return null
        val action = if (sorte == Sorte.FILM) "get_vod_streams" else "get_series"
        return "$compte&action=$action&category_id=$categorie"
    }

    /** Adresse de lecture en direct de la chaîne [cle], ou nul si ce n'est pas une chaîne de ce genre de compte. */
    fun direct(cle: String): String? {
        val numero = numeroDe(cle) ?: return null
        return "$serveur/live/$chemin/$numero.ts"
    }

    /** Seul contrôle de ce qui entre dans une adresse. [genre] : « x: » chaîne, « f: » film, « s: » série, « e: ». */
    private fun numeroDe(
        cle: String,
        genre: String = "x:",
    ): String? = cle.removePrefix(genre).takeIf { it != cle && it.matches(IDENTIFIANT) }

    /** Fiche du film ou de la série [cle], ou nul si ce n'est ni l'un ni l'autre. */
    fun fiche(cle: String): String? {
        val film = numeroDe(cle, "f:")
        val serie = numeroDe(cle, "s:")
        return when {
            film != null -> "$compte&action=get_vod_info&vod_id=$film"
            serie != null -> "$compte&action=get_series_info&series_id=$serie"
            else -> null
        }
    }

    /** Adresse de lecture du film ou de l'épisode [cle], ou nul. */
    fun video(
        cle: String,
        conteneur: String,
    ): String? {
        val film = numeroDe(cle, "f:")
        val episode = numeroDe(cle, "e:")
        return when {
            film != null -> "$serveur/movie/$chemin/$film.${conteneurDe(conteneur)}"
            episode != null -> "$serveur/series/$chemin/$episode.${conteneurDe(conteneur)}"
            else -> null
        }
    }

    /** Adresse pour revoir la chaîne [cle]. Les heures sont dans le [fuseau] annoncé par le serveur. */
    fun relecture(
        cle: String,
        moment: Moment,
        fuseau: String?,
    ): String? {
        val numero = numeroDe(cle) ?: return null
        val debut = dateDans(fuseauDe(fuseau), "yyyy-MM-dd:HH-mm", moment.debut)
        val minutes = moment.minutes
        return if (moment.forme == 0) {
            "$serveur/timeshift/$chemin/$minutes/$debut/$numero.ts"
        } else {
            "$serveur/streaming/timeshift.php?$identifiants&stream=$numero&start=$debut&duration=$minutes"
        }
    }
}

/** Dans un chemin, un espace s'écrit %20 : « + » y serait un vrai plus. */
private fun enChemin(texte: String) = URLEncoder.encode(texte, "UTF-8").replace("+", "%20")

/** Accepte ce qu'un fournisseur donne souvent : sans « http », avec une page ou une barre en trop. */
internal fun serveurDe(saisi: String): String {
    val texte = saisi.trim().substringBefore('?').substringBefore('#')
    val complet = if ("://" in texte) texte else "http://$texte"
    val page = PAGES.firstOrNull { complet.trimEnd('/').endsWith(it, ignoreCase = true) }.orEmpty()
    return complet.trimEnd('/').dropLast(page.length).trimEnd('/')
}

private fun lireObjet(flux: InputStream): Map<*, *>? =
    try {
        lireJson(flux) as? Map<*, *>
    } catch (_: JsonInvalide) {
        null
    }

internal fun Map<*, *>.estInactif() = texte("status")?.lowercase() in ETATS_REFUSES

internal fun Map<*, *>.estRefuse() = texte("auth") in setOf("0", "false") || estInactif()

enum class EtatCompte { ACTIF, COMPLET, INACTIF }

/** [connexions] : vidéos permises à la fois ; nul si le fournisseur ne le dit pas, ou dit zéro. */
class InfosCompte(
    val etat: EtatCompte,
    val fuseau: String?,
    val connexions: Int?,
)

private fun infosDe(
    reponse: Map<*, *>,
    compte: Map<*, *>,
): InfosCompte {
    val ouvertes = compte.texte("active_cons")?.toIntOrNull() ?: 0
    val permises = compte.texte("max_connections")?.toIntOrNull()?.takeIf { it > 0 }
    val etat =
        when {
            compte.estRefuse() -> EtatCompte.INACTIF
            permises != null && ouvertes >= permises -> EtatCompte.COMPLET
            else -> EtatCompte.ACTIF
        }
    val fuseau = (reponse["server_info"] as? Map<*, *>)?.texte("timezone")?.takeIf { it.matches(FUSEAU) }
    return InfosCompte(etat, fuseau, permises)
}

/** Ce que le fournisseur dit du compte, ou nul si sa réponse n'en dit rien. */
fun lireInfosCompte(flux: InputStream): InfosCompte? {
    val reponse = lireObjet(flux)
    val compte = reponse?.get("user_info") as? Map<*, *> ?: return null
    return infosDe(reponse, compte)
}

fun lireEtatCompte(flux: InputStream): EtatCompte? = lireInfosCompte(flux)?.etat

/** Pour importer sa liste. Lève [EchecLecture] si le compte est refusé. */
fun lireCompte(flux: InputStream): InfosCompte {
    val reponse = lireObjet(flux)
    val compte = reponse?.get("user_info") as? Map<*, *> ?: throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
    // Dit en premier : ressaisir ses identifiants ne rouvre pas un abonnement terminé.
    if (compte.estInactif()) throw EchecLecture(CauseEchec.EXPIRE)
    if (compte.estRefuse()) throw EchecLecture(CauseEchec.REFUSE)
    return infosDe(reponse, compte)
}

/** Nom de chaque groupe, par identifiant. Une réponse sans aucun groupe valable est refusée, sauf si elle est vide. */
fun lireGroupes(flux: InputStream): Map<String, String> {
    val groupes = mutableMapOf<String, String>()
    var lus = 0
    for (objet in objetsJson(flux)) {
        lus++
        val id = objet?.texte("category_id")?.takeIf { it.matches(IDENTIFIANT) } ?: continue
        if (groupes.size >= GROUPES_MAX) throw EchecLecture(CauseEchec.TROP_GROS)
        groupes[id] = nettoyerNom(objet.texte("category_name").orEmpty())
    }
    if (lus > 0 && groupes.isEmpty()) throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
    return groupes
}

class LecteurXtream(
    private val flux: InputStream,
    private val groupes: Map<String, String>,
    private val guide: String,
    private val fuseau: String?,
) {
    private var lues = 0
    private var ignorees = 0

    /** Valable une fois [chaines] entièrement lue. */
    fun infos() = InfosListe(listOf(guide), fuseau, ignorees)

    /** Lève [EchecLecture] si la réponse n'est pas une liste de chaînes. */
    fun chaines(): Sequence<ChaineImportee> =
        sequence {
            for (objet in objetsJson(flux)) {
                val chaine = objet?.let(::chaine)
                if (chaine == null) {
                    ignorees++
                } else {
                    lues++
                    yield(chaine)
                }
            }
            if (ignorees > lues) throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
            if (lues == 0) throw EchecLecture(CauseEchec.VIDE)
        }

    private fun chaine(objet: Map<String, Any?>): ChaineImportee? {
        val id = objet.texte("stream_id")?.takeIf { it.matches(IDENTIFIANT) } ?: return null
        val nom = nettoyerNom(objet.texte("name").orEmpty()).ifEmpty { return null }
        val groupe = objet.texte("category_id") ?: (objet["category_ids"] as? List<*>)?.firstOrNull()?.enTexte()
        val jours = objet.texte("tv_archive_duration")?.toIntOrNull() ?: 0
        val relecture = Relecture("xtream", jours.coerceIn(0, JOURS_MAX))
        return ChaineImportee(
            nom = nom,
            groupe = groupes[groupe].orEmpty(),
            cle = "x:$id",
            numero = objet.texte("num")?.toIntOrNull(),
            logo = objet.texte("stream_icon")?.takeIf(::estUneImage),
            tvg = nettoyerNom(objet.texte("epg_channel_id").orEmpty()),
            relecture = relecture.takeIf { objet.texte("tv_archive") == "1" },
        )
    }
}

internal fun estUneImage(adresse: String) =
    adresse.length <= 8 * 1024 && (adresse.startsWith("http://") || adresse.startsWith("https://"))

internal fun Map<*, *>.texte(cle: String): String? = this[cle]?.enTexte()?.ifBlank { null }

/** Les serveurs écrivent les nombres tantôt en nombres, tantôt en texte. */
internal fun Any.enTexte(): String = if (this is Double && this % 1.0 == 0.0) toLong().toString() else toString().trim()
