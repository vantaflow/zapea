package app.zapea.coeur.lecture

import app.zapea.coeur.guide.JOUR_MS
import app.zapea.coeur.listes.Episode

private const val SECONDE = 1_000L
private const val MINUTE = 60 * SECONDE
private const val HEURE = 60 * MINUTE

/** En dessous, revenir au début ne coûte rien. */
private const val REPRISE_MIN = 30 * SECONDE
private const val PART_VUE = 95

/** Les durées annoncées par un fournisseur sont approximatives : seul un écart énorme prouve quelque chose. */
private const val PART_MEME = 4

/** Une durée plus courte, ou un visionnage plus court, ne prouve rien : un fichier abîmé ou piégé annonce tout. */
const val FILM_MIN_MS = MINUTE
private const val REPETITIONS_LENTES = 8
private const val REPETITIONS_VITES = 20
private const val MIO = 1024 * 1024L
private const val TAMPON_MIN = 16 * MIO
private const val TAMPON_MAX = 64 * MIO
private const val PART_TAMPON = 4

/** Durée annoncée par un fichier, ou 0 si elle ne peut pas être vraie : vide, sans fin, ou déjà dépassée. */
fun dureeSure(
    dureeMs: Long,
    positionMs: Long,
): Long = if (dureeMs in 1..JOUR_MS && positionMs <= dureeMs + MINUTE) dureeMs else 0

/** Au plus près de [positionMs], entre le début et la fin du film. [dureeMs] à 0 : inconnue. */
fun positionSure(
    positionMs: Long,
    dureeMs: Long,
): Long = positionMs.coerceIn(0, if (dureeMs > 0) dureeMs else JOUR_MS)

fun estVu(
    positionMs: Long,
    dureeMs: Long,
): Boolean = dureeMs >= FILM_MIN_MS && positionMs * 100 >= dureeMs * PART_VUE

/** [finie] : le lecteur est arrivé au bout. Sans durée connue, il faut aussi en avoir assez vu. */
fun aMarquerVu(
    positionMs: Long,
    dureeMs: Long,
    finie: Boolean,
): Boolean = estVu(positionMs, dureeMs) || (finie && dureeMs == 0L && positionMs >= FILM_MIN_MS)

/**
 * Faux si le fournisseur envoie autre chose à la place du film, comme un court message « abonnement expiré ».
 * [prevueMs] : durée de sa fiche. L'une ou l'autre à 0 : inconnue, et rien ne le prouve.
 */
fun memeFilm(
    dureeMs: Long,
    prevueMs: Long,
): Boolean = dureeMs <= 0 || prevueMs < FILM_MIN_MS || dureeMs * PART_MEME >= prevueMs

/** Faux si le film s'arrête bien avant la fin annoncée par sa fiche : il a été coupé, ou remplacé. */
fun finCroyable(
    positionMs: Long,
    prevueMs: Long,
): Boolean = prevueMs < FILM_MIN_MS || positionMs * 2 >= prevueMs

/** Faut-il proposer « Reprendre à… » ? */
fun aReprendre(
    positionMs: Long,
    dureeMs: Long,
): Boolean {
    val assezLong = dureeMs == 0L || dureeMs >= FILM_MIN_MS
    return positionMs >= REPRISE_MIN && assezLong && !estVu(positionMs, dureeMs)
}

/** Un flux qui s'arrête là est arrivé au bout ; plus tôt, il a été coupé. */
fun Constat.filmFini(): Boolean = terminee && (dureeMs == 0L || positionMs * 100 >= dureeMs * PART_VUE)

/** Pas d'un appui sur gauche ou droite. Une touche maintenue finit par aller plus vite. */
fun pasFilm(repetitions: Int): Long =
    when {
        repetitions < REPETITIONS_LENTES -> 10 * SECONDE
        repetitions < REPETITIONS_VITES -> MINUTE
        else -> 5 * MINUTE
    }

/** « 2:03 », ou « 1:02:03 » au-delà d'une heure. */
fun dureeEcrite(ms: Long): String {
    val secondes = maxOf(0, ms) / SECONDE
    val (heures, minutes) = secondes / 3_600 to secondes / 60 % 60
    val fin = surDeux(secondes % 60)
    return if (ms < HEURE) "$minutes:$fin" else "$heures:${surDeux(minutes)}:$fin"
}

private fun surDeux(nombre: Long) = "$nombre".padStart(2, '0')

/**
 * Épisode qui suit celui-ci, d'une saison à l'autre, dans une liste déjà rangée. Les épisodes spéciaux ne sont la
 * suite d'aucune saison. Nul s'il n'y en a pas, ou si l'épisode a disparu de la liste.
 */
fun List<Episode>.suivant(
    cle: String,
    empreinte: String = "",
): Episode? {
    val rang = indexOfFirst { it.cle == cle && it.empreinte == empreinte }
    val suite = if (rang < 0) null else getOrNull(rang + 1)
    return suite?.takeIf { (it.saison == 0) == (this[rang].saison == 0) }
}

/**
 * Mémoire que la vidéo peut occuper d'avance, d'après celle accordée à l'application. Par défaut, le lecteur en
 * prendrait plus de 100 Mo pour un film très détaillé : plus que ce qu'ont certaines box.
 */
fun tamponFilm(memoireOctets: Long): Int {
    val part = memoireOctets / PART_TAMPON
    return part.coerceIn(TAMPON_MIN, TAMPON_MAX).toInt()
}
