package app.zapea.coeur.lecture

import app.zapea.coeur.guide.JOUR_MS

private const val MINUTE = 60_000L
private const val HEURE = 60 * MINUTE

/** Marge demandée après l'heure prévue : beaucoup de programmes finissent en retard. */
private const val MARGE_FIN = 5 * MINUTE
private const val PRES_DE_LA_FIN = 2 * MINUTE
private const val PRES_DU_DIRECT = 2 * MINUTE
private const val DEJA_COMMENCE = 2 * MINUTE
private const val REPETITIONS_LENTES = 8
private val MODES = setOf("xtream", "default", "append", "shift")

/** Façons d'écrire l'adresse d'une relecture chez un fournisseur Xtream. */
const val FORMES_RELECTURE = 2

/**
 * Programme revu. [instant] : moment choisi, qui sert à retrouver le programme ; [depuis] : heure demandée
 * au fournisseur, qui change quand on avance ; [forme] : écriture d'adresse essayée ; [commencee] : choisi pendant
 * qu'il passait encore, pour le voir depuis son début.
 */
data class Revue(
    val instant: Long,
    val debut: Long = instant,
    val fin: Long = instant + HEURE,
    val titre: String? = null,
    val depuis: Long = debut,
    val forme: Int = 0,
    val commencee: Boolean = false,
)

enum class Disponible { OUI, PAS_FINI, TROP_ANCIEN, SANS_RELECTURE }

/** [mode] et [jours] : ce que la chaîne annonce. Zéro jour : durée inconnue, un jour est supposé. */
fun disponible(
    mode: String?,
    jours: Int,
    debut: Long,
    fin: Long,
    maintenant: Long,
): Disponible =
    when {
        mode !in MODES -> Disponible.SANS_RELECTURE
        fin > maintenant -> Disponible.PAS_FINI
        debut < maintenant - maxOf(1, jours) * JOUR_MS -> Disponible.TROP_ANCIEN
        else -> Disponible.OUI
    }

/** Vrai si le programme qui passe, commencé à [debut], peut se voir depuis son début. */
fun depuisLeDebut(
    mode: String?,
    jours: Int,
    debut: Long,
    maintenant: Long,
): Boolean {
    val passe = disponible(mode, jours, debut, maintenant, maintenant)
    return passe == Disponible.OUI && maintenant - debut >= DEJA_COMMENCE
}

/** Au plus près de [heure], dans ce qui peut déjà se revoir. */
fun Revue.borner(
    heure: Long,
    maintenant: Long,
): Long = heure.coerceIn(debut, maxOf(debut, minOf(fin, maintenant) - MINUTE))

/** Reprend à [heure], à la minute : c'est la précision des fournisseurs. */
fun Revue.vers(
    heure: Long,
    maintenant: Long,
): Revue {
    val bornee = borner(heure, maintenant)
    return copy(depuis = maxOf(debut, bornee - Math.floorMod(bornee, MINUTE)))
}

/** Fin à demander, jamais dans le futur. */
fun Revue.finDemandee(maintenant: Long): Long = minOf(fin + MARGE_FIN, maintenant)

/** Un flux qui s'arrête là est arrivé au bout ; plus tôt, il a été coupé. */
fun Revue.finie(heure: Long): Boolean = heure >= fin - PRES_DE_LA_FIN

/** Il passe encore, et le flux s'arrête à l'heure présente : la suite est le direct. */
fun Revue.rejointLeDirect(
    heure: Long,
    maintenant: Long,
): Boolean = commencee && heure >= maintenant - PRES_DU_DIRECT

/** Pas d'un appui sur gauche ou droite. Une touche maintenue finit par aller plus vite. */
fun saut(repetitions: Int): Long = if (repetitions < REPETITIONS_LENTES) MINUTE else 5 * MINUTE
