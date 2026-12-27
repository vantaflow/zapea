package app.zapea.coeur.lecture

import app.zapea.coeur.essai.Piste
import app.zapea.coeur.listes.Genre

/** Place de l'image dans l'écran. [genre] : marque qui retient ce choix pour une chaîne. */
enum class FormatImage(
    val genre: Genre?,
) {
    /** Image entière. */
    AJUSTE(null),

    /** Étirée jusqu'aux bords. */
    REMPLI(Genre.REMPLI),

    /** Proportions gardées, bords coupés. */
    ZOOM(Genre.ZOOM),
    ;

    companion object {
        fun depuis(genres: Collection<Genre>): FormatImage =
            when {
                Genre.ZOOM in genres -> ZOOM
                Genre.REMPLI in genres -> REMPLI
                else -> AJUSTE
            }
    }
}

/** Largeur et hauteur de l'image dans un écran donné. [ratio] absurde ou inconnu : plein écran. */
fun cadre(
    format: FormatImage,
    ratio: Float,
    largeur: Float,
    hauteur: Float,
): Pair<Float, Float> {
    if (format == FormatImage.REMPLI || ratio !in RATIOS) return largeur to hauteur
    val parLaLargeur = largeur to largeur / ratio
    val parLaHauteur = hauteur * ratio to hauteur
    val pleineLargeurTient = parLaLargeur.second <= hauteur
    return if (pleineLargeurTient == (format == FormatImage.AJUSTE)) parLaLargeur else parLaHauteur
}

/** Une vidéo fabriquée peut annoncer un rapport infini, ou qui n'est pas un nombre. */
private val RATIOS = 0.1f..10f

/** Rang, parmi [pistes], de celle choisie avant une reconnexion ; nul si elle n'existe plus. */
fun retrouverPiste(
    pistes: List<Piste>,
    voulue: Piste,
    rang: Int,
): Int? {
    fun pareille(piste: Piste?) = piste != null && piste.langue == voulue.langue && piste.nom == voulue.nom
    if (pareille(pistes.getOrNull(rang))) return rang
    return pistes.indexOfFirst(::pareille).takeIf { it >= 0 }
}
