package app.zapea.coeur.listes

/** [REMPLI] et [ZOOM] : format d'image choisi pour la chaîne. */
enum class Genre { FAVORI, MASQUE, VERROU, REMPLI, ZOOM }

/** Ce qui reconnaît une chaîne d'un import à l'autre. [empreinte] est vide pour un compte Xtream. */
data class Trace(
    val cle: String,
    val empreinte: String,
) {
    /** La clé contient le nom d'une chaîne ou d'un film M3U, même verrouillé : elle ne s'écrit nulle part. */
    override fun toString(): String = "Trace"
}

/** Choix de l'utilisateur sur une chaîne. */
data class Marque(
    val genre: Genre,
    val trace: Trace,
)

/** Une liste fabriquée peut répéter le même nom des milliers de fois. */
private const val DOUBLONS_MAX = 500

/** Clé d'une marque posée sur un groupe entier. Celles des chaînes commencent autrement. */
fun cleGroupe(nom: String): String = "g:$nom"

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
    val anciennes = avant.distinct()
    val rangs = mutableMapOf<Trace, Int>()
    anciennes.groupBy { it.cle }.values.forEach { it.forEachIndexed { rang, trace -> rangs[trace] = rang } }
    val presentes = apres.toSet()
    val nouvelles = presentes - anciennes.toSet()
    val parCle = nouvelles.groupBy { it.cle }
    val parEmpreinte = nouvelles.filter { it.empreinte.isNotEmpty() }.groupBy { it.empreinte }

    /** Même clé d'abord, même adresse ensuite ; entre doublons, celui de même rang. */
    fun suite(
        trace: Trace,
        prises: Set<Trace>,
    ): Trace? {
        val memeCle = parCle[trace.cle].orEmpty().take(DOUBLONS_MAX).filter { it !in prises }
        val memeAdresse = parEmpreinte[trace.empreinte].orEmpty().take(DOUBLONS_MAX)
        val candidates = memeCle.ifEmpty { memeAdresse.filter { it !in prises } }
        return rangs[trace]?.let { candidates.getOrNull(it) } ?: candidates.firstOrNull()
    }
    return marques.groupBy { it.genre }.flatMap { (genre, duGenre) ->
        val traces = duGenre.map { it.trace }.distinct()
        val prises = traces.filterTo(mutableSetOf()) { it in presentes }
        val suivies =
            traces.map { trace ->
                val suite = if (trace in presentes) trace else suite(trace, prises)
                (suite ?: trace).also { prises += it }
            }
        val connues = traces + suivies
        val cles = connues.mapTo(mutableSetOf()) { it.cle }
        val adresses = connues.mapTo(mutableSetOf()) { it.empreinte }
        val doublons = cles.flatMap { parCle[it].orEmpty() } + adresses.flatMap { parEmpreinte[it].orEmpty() }
        (if (genre == Genre.VERROU) suivies + doublons else suivies).distinct().map { Marque(genre, it) }
    }
}

/** Traces de [parmi] liées à [depart], de proche en proche, par la clé ou par l'adresse. */
fun famille(
    depart: Set<Trace>,
    parmi: Collection<Trace>,
): Set<Trace> {
    val parCle = parmi.groupBy { it.cle }
    val parEmpreinte = parmi.filter { it.empreinte.isNotEmpty() }.groupBy { it.empreinte }
    val trouvees = depart.toMutableSet()
    val aSuivre = ArrayDeque(depart)
    while (aSuivre.isNotEmpty()) {
        val trace = aSuivre.removeFirst()
        val voisines = parCle[trace.cle].orEmpty() + parEmpreinte[trace.empreinte].orEmpty()
        aSuivre += voisines.filter { trouvees.add(it) }
    }
    return trouvees
}
