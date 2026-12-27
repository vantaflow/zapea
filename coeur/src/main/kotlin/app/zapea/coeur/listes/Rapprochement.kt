package app.zapea.coeur.listes

enum class Genre { FAVORI, MASQUE, VERROU }

/** Ce qui reconnaît une chaîne d'un import à l'autre. [empreinte] est vide pour un compte Xtream. */
data class Trace(
    val cle: String,
    val empreinte: String,
)

/** Choix de l'utilisateur sur une chaîne. */
data class Marque(
    val genre: Genre,
    val trace: Trace,
)

/**
 * Suit les chaînes marquées quand la liste change. [avant] et [apres] sont dans l'ordre des listes.
 * Une marque ne passe jamais à un doublon déjà présent ; sans chaîne correspondante, elle attend son retour.
 * Un verrou s'étend aux nouveaux doublons : ils ne doivent pas contourner le code parental.
 */
fun rapprocher(
    marques: List<Marque>,
    avant: List<Trace>,
    apres: List<Trace>,
): List<Marque> {
    val anciennes = avant.toSet()
    val presentes = apres.toSet()
    val nouvelles = presentes.filter { it !in anciennes }
    return marques.groupBy { it.genre }.flatMap { (genre, duGenre) ->
        val traces = duGenre.map { it.trace }.distinct()
        val prises = traces.filterTo(mutableSetOf()) { it in presentes }
        val suivies =
            traces.map { trace ->
                val suite = if (trace in presentes) trace else suite(trace, avant, nouvelles - prises)
                (suite ?: trace).also { prises += it }
            }
        val cles = (traces + suivies).mapTo(mutableSetOf()) { it.cle }
        val empreintes = (traces + suivies).mapTo(mutableSetOf()) { it.empreinte } - ""
        val voisines = nouvelles.filter { it.cle in cles || it.empreinte in empreintes }
        val doublons = if (genre == Genre.VERROU) voisines else emptyList()
        (suivies + doublons).distinct().map { Marque(genre, it) }
    }
}

/** Même clé d'abord, même adresse ensuite ; entre doublons, celui de même rang. */
private fun suite(
    trace: Trace,
    avant: List<Trace>,
    libres: List<Trace>,
): Trace? {
    val memeCle = libres.filter { it.cle == trace.cle }
    val candidates = memeCle.ifEmpty { libres.filter { it.empreinte.isNotEmpty() && it.empreinte == trace.empreinte } }
    val rang = avant.distinct().filter { it.cle == trace.cle }.indexOf(trace)
    return candidates.getOrNull(rang) ?: candidates.firstOrNull()
}
