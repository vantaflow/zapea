package app.zapea.coeur.listes

import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.coeur.secrets.Relecture
import java.io.InputStream

private const val DEBUT_EXAMINE = 64 * 1024
private const val ADRESSE_MAX = 8 * 1024
private const val GUIDES_MAX = 10
private const val JOURS_MAX = 365

/** Films gardés au plus : en nombre, puis en caractères, car une adresse peut en compter des milliers. */
private const val FILMS_MAX = 50_000
private const val CARACTERES_MAX = 16_000_000L

private val LISIBLE = Regex("(?:https?|rtsp|rtp|udp|rtmps?|mms)://\\S.*", RegexOption.IGNORE_CASE)
private val WEB = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
private val FILM = Regex("/(movie|series)/[^/]+/[^/]+/[^/]+$", RegexOption.IGNORE_CASE)
private val ENTRE_GUIDES = Regex(",(?=\\s*https?://)", RegexOption.IGNORE_CASE)
private val ETIQUETTES_VIDEO = listOf("#EXT-X-TARGETDURATION", "#EXT-X-STREAM-INF", "#EXT-X-MEDIA-SEQUENCE")
private val MODE = Regex("[a-z0-9-]{1,20}")
private val ATTRIBUTS_RELECTURE = setOf("catchup", "catchup-type", "catchup-days", "catchup-source")
private val ATTRIBUTS_JOURS = listOf("catchup-days", "tvg-rec", "timeshift")
private val ATTRIBUTS_GUIDE = listOf("url-tvg", "x-tvg-url", "tvg-url")

/**
 * Lit une liste M3U au fil de l'eau. [flux] vient de [ouvrirFlux] ; [adresses] sont celles de la liste,
 * redirections comprises. Une entrée illisible est comptée et sautée. Les films sont comptés, et gardés en mémoire
 * seulement si [garderFilms].
 */
class LecteurM3u(
    flux: InputStream,
    private val adresses: List<String> = emptyList(),
    private val garderFilms: Boolean = false,
) {
    private val lignes = Lignes(flux)
    private val guides = linkedSetOf<String>()
    private var defauts = emptyMap<String, String>()
    private var estUneListe = false
    private var lues = 0
    private var ignorees = 0
    private var films = 0
    private val gardes = mutableListOf<TitreImporte>()
    private var caracteres = 0L

    private var attente: Entree? = null
    private var groupeAnnonce: String? = null
    private var sauterAdresse = false

    /** Valable une fois [chaines] entièrement lue. */
    fun infos() = InfosListe(guides.toList(), null, ignorees, films)

    /** Complets une fois [chaines] entièrement lue. */
    val filmsGardes: List<TitreImporte> get() = gardes

    /** Lève [EchecLecture] si ce n'est pas une liste, ou si aucune chaîne n'est lisible. */
    fun chaines(): Sequence<ChaineImportee> =
        sequence {
            val compte = adresses.firstNotNullOfOrNull(::compteDe)
            while (true) {
                val ligne = lignes.lire()?.trim() ?: break
                verifierDebut(ligne)
                when {
                    lignes.tropLongue -> abandonner()
                    ligne.isEmpty() -> Unit
                    ligne.startsWith("#") -> etiquette(ligne)
                    else -> chaine(ligne, compte)?.let { yield(it) }
                }
            }
            if (attente != null) ignorees++
            verifierFin()
        }

    private fun verifierDebut(ligne: String) {
        if (estUneListe || ligne.isEmpty()) return
        val etrangere = ligne.first() in "<{[" || '\u0000' in ligne || lignes.tropLongue
        if (etrangere || lignes.octetsLus > 2 * DEBUT_EXAMINE) throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
    }

    private fun verifierFin() {
        if (lues > 0) return
        throw EchecLecture(
            when {
                !estUneListe && lignes.octetsLus > 0 -> CauseEchec.PAS_UNE_LISTE
                ignorees + films > 0 -> CauseEchec.AUCUNE_CHAINE
                else -> CauseEchec.VIDE
            },
        )
    }

    private fun etiquette(ligne: String) {
        when {
            ligne.startsWith("#EXTM3U", ignoreCase = true) -> entete(ligne)
            ligne.startsWith("#EXTINF", ignoreCase = true) -> {
                if (attente != null) ignorees++
                estUneListe = true
                sauterAdresse = false
                attente = lireEntree(ligne.substringAfter(':', ligne.drop(7)))
            }
            ligne.startsWith("#EXTGRP:", ignoreCase = true) -> groupeAnnonce = ligne.drop(8)
            lues == 0 && ETIQUETTES_VIDEO.any { ligne.startsWith(it, ignoreCase = true) } ->
                throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
        }
    }

    private fun entete(ligne: String) {
        estUneListe = true
        val attributs = lireEntree(ligne.drop(7)).attributs
        defauts = defauts + attributs.filterKeys { it in ATTRIBUTS_RELECTURE }
        val annonces = ATTRIBUTS_GUIDE.mapNotNull { attributs[it] }.flatMap { it.split(ENTRE_GUIDES) }
        val lisibles = annonces.map { it.trim() }.filter { it.length <= ADRESSE_MAX && it.matches(WEB) }
        guides += lisibles.take(GUIDES_MAX - guides.size)
    }

    private fun abandonner() {
        ignorees++
        attente = null
        groupeAnnonce = null
        sauterAdresse = true
    }

    private fun chaine(
        adresse: String,
        compte: Pair<String, String>?,
    ): ChaineImportee? {
        val entree = attente
        val groupe = groupeAnnonce
        attente = null
        groupeAnnonce = null
        if (sauterAdresse) {
            sauterAdresse = false
            return null
        }
        val attributs = entree?.attributs.orEmpty()
        val genreFilm = FILM.find(adresse.substringBefore('?'))?.groupValues?.get(1)
        if (genreFilm != null) {
            films++
            if (garderFilms) garder(film(adresse, compte, entree, groupe, genreFilm))
            return null
        }
        val tvg = nettoyerNom(attributs["tvg-id"].orEmpty())
        val nom = nomDe(entree, tvg)
        if (nom == null || !estLisible(adresse)) {
            ignorees++
            return null
        }
        lues++
        return ChaineImportee(
            nom = nom,
            groupe = groupeDe(attributs, groupe),
            cle = cleM3u(tvg, nom),
            repere = repere(adresse, compte),
            adresse = adresse,
            numero = attributs["tvg-chno"]?.trim()?.toIntOrNull(),
            logo = logoDe(attributs),
            tvg = tvg,
            relecture = relecture(attributs),
        )
    }

    private fun film(
        adresse: String,
        compte: Pair<String, String>?,
        entree: Entree?,
        groupe: String?,
        genre: String,
    ): TitreImporte? {
        val attributs = entree?.attributs.orEmpty()
        val tvg = nettoyerNom(attributs["tvg-id"].orEmpty())
        val nom = nomDe(entree, tvg)
        if (nom == null || !estLisible(adresse)) return null
        val sorte = if (genre.equals("series", ignoreCase = true)) Sorte.SERIE else Sorte.FILM
        val fichier = adresse.substringBefore('?').substringBefore('|').substringAfterLast('/')
        return TitreImporte(
            cle = cleM3u(tvg, nom),
            nom = nom,
            conteneur = conteneurDe(fichier.substringAfterLast('.', "")),
            affiche = logoDe(attributs),
            groupe = groupeDe(attributs, groupe),
            sorte = sorte,
            repere = repere(adresse, compte),
            adresse = adresse,
            episode = if (sorte == Sorte.SERIE) lireNomEpisode(nom) else null,
        )
    }

    /** Un film inutilisable ou de trop n'est pas gardé : la différence avec [infos] le dit. */
    private fun garder(film: TitreImporte?) {
        if (film == null || gardes.size >= FILMS_MAX) return
        val textes = listOf(film.cle, film.nom, film.groupe, film.affiche, film.repere, film.adresse)
        val taille = textes.sumOf { it?.length ?: 0 }
        if (caracteres + taille > CARACTERES_MAX) return
        caracteres += taille
        gardes += film
    }

    private fun relecture(attributs: Map<String, String>): Relecture? {
        val tous = defauts + attributs
        val jours = ATTRIBUTS_JOURS.firstNotNullOfOrNull { tous[it]?.trim()?.toIntOrNull() }
        val duree = (jours ?: 0).coerceIn(0, JOURS_MAX)
        val annonce = (tous["catchup"] ?: tous["catchup-type"])?.trim()?.lowercase()
        val mode = annonce?.ifEmpty { null } ?: if (duree > 0) "shift" else return null
        if (!mode.matches(MODE)) return null
        val source = tous["catchup-source"]?.takeIf { it.isNotBlank() && it.length <= ADRESSE_MAX }
        // Ces deux façons ne veulent rien dire sans adresse : le programme serait marqué « à revoir » à tort.
        if (source == null && mode in AVEC_SOURCE) return null
        return Relecture(mode, duree, source)
    }
}

private val AVEC_SOURCE = setOf("default", "append")

private fun nomDe(
    entree: Entree?,
    tvg: String,
): String? {
    val noms = listOf(entree?.nom, entree?.attributs?.get("tvg-name"), tvg)
    return noms.firstNotNullOfOrNull { texte -> nettoyerNom(texte.orEmpty()).ifEmpty { null } }
}

private fun groupeDe(
    attributs: Map<String, String>,
    annonce: String?,
) = nettoyerNom(attributs["group-title"]?.ifBlank { null } ?: annonce.orEmpty())

private fun logoDe(attributs: Map<String, String>) = (attributs["tvg-logo"] ?: attributs["logo"])?.takeIf(::estWeb)

private fun estLisible(adresse: String) = adresse.length <= ADRESSE_MAX && adresse.matches(LISIBLE)

private fun estWeb(adresse: String) = adresse.length <= ADRESSE_MAX && adresse.matches(WEB)

/** Attributs, sans casse, et texte après la virgule. */
internal class Entree(
    val attributs: Map<String, String>,
    val nom: String,
)

/** Lecture tolérante de « durée cle="valeur" cle=valeur,Nom », guillemets oubliés compris. */
internal fun lireEntree(texte: String): Entree {
    val attributs = mutableMapOf<String, String>()
    var i = 0
    while (i < texte.length && texte[i] != ',') {
        val finCle = finDeCle(texte, i)
        if (finCle == i || texte.getOrNull(finCle) != '=') {
            i = maxOf(finCle, i + 1)
            continue
        }
        val debut = finCle + 1
        val guillemet = texte.getOrNull(debut)?.takeIf { it == '"' || it == '\'' }
        val fin = if (guillemet == null) finSimple(texte, debut) else finGuillemets(texte, debut + 1, guillemet)
        val cle = texte.substring(i, finCle).lowercase()
        if (fin < 0) {
            // Guillemet jamais fermé : le nom suit la dernière virgule.
            val virgule = texte.lastIndexOf(',')
            if (virgule < debut) return Entree(attributs, "")
            attributs[cle] = texte.substring(debut + 1, virgule).trim('"', '\'')
            return Entree(attributs, texte.substring(virgule + 1).trim())
        }
        attributs[cle] = texte.substring(if (guillemet == null) debut else debut + 1, fin)
        i = if (guillemet == null) fin else fin + 1
    }
    return Entree(attributs, texte.drop(i + 1).trim())
}

private fun estDeCle(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_'

private fun finDeCle(
    texte: String,
    debut: Int,
): Int {
    var i = debut
    while (i < texte.length && estDeCle(texte[i])) i++
    return i
}

private fun finSimple(
    texte: String,
    debut: Int,
): Int {
    var i = debut
    while (i < texte.length && texte[i] != ',' && !texte[i].isWhitespace()) i++
    return i
}

/** Un guillemet ne ferme que devant un espace, une virgule, la fin ou un nouvel attribut. */
private fun finGuillemets(
    texte: String,
    debut: Int,
    guillemet: Char,
): Int {
    var i = texte.indexOf(guillemet, debut)
    while (i >= 0) {
        val suivant = texte.getOrNull(i + 1)
        if (suivant == null || suivant == ',' || suivant.isWhitespace()) return i
        val finCle = finDeCle(texte, i + 1)
        if (finCle > i + 1 && texte.getOrNull(finCle) == '=') return i
        i = texte.indexOf(guillemet, i + 1)
    }
    return -1
}
