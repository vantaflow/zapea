package app.zapea.coeur.listes

import java.io.InputStream

/** Mesurée entre 3 et 10 Ko : un film n'a pas besoin de plus. Une longue série, si. */
private const val FICHE_FILM_MAX = 200_000
private const val FICHE_SERIE_MAX = 2_000_000
private const val TEXTE_MAX = 2_000
private const val GENRE_MAX = 100

/** Saisons et épisodes : une année au plus, pour les journaux quotidiens. */
private const val NUMERO_MAX = 9_999
private const val HEURE_S = 3_600L
private const val JOUR_S = 86_400L
private val DUREE = Regex("(\\d{1,2}):(\\d{1,2}):(\\d{1,2})")

/** [dureeMs] à 0 : inconnue. */
class FicheFilm(
    val resume: String?,
    val genre: String?,
    val annee: String?,
    val note: String?,
    val dureeMs: Long,
    val conteneur: String?,
)

/** [cle] : « e: » et son numéro pour un compte ; pour une liste M3U, celle de son titre, avec son [empreinte]. */
class Episode(
    val cle: String,
    val saison: Int,
    val numero: Int,
    val nom: String,
    val conteneur: String,
    val dureeMs: Long,
    val empreinte: String = "",
)

/** [episodes] : par saison puis par numéro, les épisodes spéciaux (saison 0) à la fin. */
class FicheSerie(
    val resume: String?,
    val genre: String?,
    val annee: String?,
    val episodes: List<Episode>,
)

/** Lève [EchecLecture] si la réponse n'est pas une fiche. */
fun lireFicheFilm(flux: InputStream): FicheFilm {
    val fiche = lireFiche(flux, FICHE_FILM_MAX, "info", "movie_data")
    val info = fiche.objet("info")
    return FicheFilm(
        resume = texteLong(info.texte("plot") ?: info.texte("description")),
        genre = info.texte("genre")?.let { nettoyerNom(it, GENRE_MAX) }?.ifEmpty { null },
        annee = anneeDe(info.texte("releasedate") ?: info.texte("releaseDate")),
        note = info.texte("rating")?.takeIf(::estUneNote),
        dureeMs = dureeDe(info),
        conteneur = fiche.objet("movie_data").texte("container_extension")?.let(::conteneurDe),
    )
}

/** Lève [EchecLecture] si la réponse n'est pas une fiche. */
fun lireFicheSerie(flux: InputStream): FicheSerie {
    val fiche = lireFiche(flux, FICHE_SERIE_MAX, "info", "episodes")
    val info = fiche.objet("info")
    val episodes = parSaison(fiche["episodes"]).mapNotNull { (saison, rang, objet) -> episode(objet, saison, rang) }
    return FicheSerie(
        resume = texteLong(info.texte("plot")),
        genre = info.texte("genre")?.let { nettoyerNom(it, GENRE_MAX) }?.ifEmpty { null },
        annee = anneeDe(info.texte("releaseDate") ?: info.texte("releasedate")),
        episodes = ranger(episodes),
    )
}

/** Dans l'ordre où ils se regardent, sans doublon. */
fun ranger(episodes: List<Episode>): List<Episode> {
    val uniques = episodes.distinctBy { it.cle to it.empreinte }
    return uniques.sortedWith(compareBy<Episode>({ it.saison == 0 }, { it.saison }, { it.numero }))
}

private fun lireFiche(
    flux: InputStream,
    limite: Int,
    vararg attendus: String,
): Map<*, *> {
    val lue =
        try {
            lireJson(flux, limite) as? Map<*, *>
        } catch (_: JsonInvalide) {
            null
        }
    if (lue == null) throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
    if (attendus.none { it in lue }) {
        verifierCompte(lue.objet("user_info"))
        throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
    }
    return lue
}

/** Un objet vide est souvent écrit comme un tableau vide. */
private fun Map<*, *>.objet(cle: String): Map<*, *> = this[cle] as? Map<*, *> ?: emptyMap<Any, Any>()

private fun Map<*, *>.nombre(cle: String): Int? = texte(cle)?.toIntOrNull()?.takeIf { it in 0..NUMERO_MAX }

private fun texteLong(texte: String?): String? = texte?.let { nettoyerNom(it, TEXTE_MAX) }?.ifEmpty { null }

/** Secondes, ou « 01:42:00 ». Plus d'un jour ne veut rien dire. */
private fun dureeDe(info: Map<*, *>): Long {
    val secondes = info.texte("duration_secs")?.toLongOrNull()?.takeIf { it > 0 }
    val lue = secondes ?: info.texte("duration")?.let(DUREE::matchEntire)?.let { enSecondes(it.groupValues) } ?: 0
    return if (lue in 1..JOUR_S) lue * 1_000 else 0
}

private fun enSecondes(morceaux: List<String>): Long =
    morceaux[1].toLong() * HEURE_S + morceaux[2].toLong() * 60 + morceaux[3].toLong()

/** Saison annoncée par la forme de la réponse, place dans sa saison, et l'épisode lui-même. */
private data class Range(
    val saison: Int,
    val rang: Int,
    val objet: Map<*, *>,
)

/** Trois formes : un objet par saison, une liste de saisons, ou une simple liste d'épisodes. */
private fun parSaison(episodes: Any?): List<Range> {
    val saisons =
        when (episodes) {
            is Map<*, *> -> episodes.entries.map { (it.key as? String)?.toIntOrNull() to it.value }
            is List<*> ->
                if (episodes.any { it is List<*> }) {
                    episodes.mapIndexed { place, saison -> place to saison }
                } else {
                    listOf(1 to episodes)
                }
            else -> emptyList()
        }
    return saisons.flatMap { (saison, contenu) ->
        val objets = (contenu as? List<*>) ?: (contenu as? Map<*, *>)?.values?.toList().orEmpty()
        objets.mapIndexedNotNull { rang, objet -> (objet as? Map<*, *>)?.let { Range(saison ?: 1, rang, it) } }
    }
}

private fun episode(
    objet: Map<*, *>,
    saison: Int,
    rang: Int,
): Episode? {
    val id = objet.texte("id")?.takeIf { it.matches(IDENTIFIANT) } ?: return null
    return Episode(
        cle = "e:$id",
        saison = objet.nombre("season") ?: saison.coerceIn(0, NUMERO_MAX),
        numero = objet.nombre("episode_num") ?: (rang + 1),
        nom = nettoyerNom(objet.texte("title").orEmpty()),
        conteneur = conteneurDe(objet.texte("container_extension")),
        dureeMs = dureeDe(objet.objet("info")),
    )
}
