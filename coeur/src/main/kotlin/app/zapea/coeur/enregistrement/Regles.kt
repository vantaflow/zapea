package app.zapea.coeur.enregistrement

import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Pourquoi un enregistrement n'a pas commencé, ou s'est arrêté. Gardée en base par son nom. */
enum class CauseFin {
    /** Demandé par la personne. */
    ARRETE,

    /** La chaîne a annoncé sa fin. */
    TERMINEE,
    DUREE,

    PLACE,

    /** Clé retirée, ou dossier qui n'est plus là. */
    SUPPORT,
    ECRITURE,

    CONNEXION,

    /** Accès refusé par le fournisseur, ou trop de connexions. */
    REFUS,
    CERTIFICAT,

    PROTEGE,
    FMP4,
    SON_SEPARE,

    /** Ni MPEG-TS, ni HLS, ou contenu démesuré. */
    FORMAT,

    VERROUILLEE,

    /** Chaîne disparue, ou identifiants à saisir de nouveau. */
    ABSENTE,
    DEJA_EN_COURS,

    /** Android n'a pas permis de commencer. */
    ANDROID,

    /** Application fermée pendant l'enregistrement. */
    INTERROMPU,
}

/** Contenu que l'on ne doit pas, ou ne sait pas, enregistrer : essayer de nouveau n'y changerait rien. */
class RefusEnregistrement(
    val raison: CauseFin,
) : IOException()

internal fun refuser(raison: CauseFin): Nothing = throw RefusEnregistrement(raison)

/** Une clé USB en FAT32 n'accepte pas plus de 4 Go par fichier. Un nombre entier de paquets. */
const val PARTIE_MAX = 2_000_000_000L / PAQUET * PAQUET

/** Toujours laissée libre, même par un flux démesuré. */
const val PLACE_GARDEE = 500_000_000L
private const val MARGE_DEPART = 200_000_000L

/** Vrai s'il reste de quoi enregistrer plus que quelques instants. */
fun placePourCommencer(libre: Long): Boolean = libre >= PLACE_GARDEE + MARGE_DEPART

/** L'enregistrement le plus long. Android 15 n'en permet pas plus par jour à une application derrière une autre. */
const val DUREE_MAX_MS = 21_600_000L

/** Arrêts dus au contenu, d'ordinaire dès les premiers octets. */
private val CONTENUS_REFUSES = setOf(CauseFin.PROTEGE, CauseFin.FMP4, CauseFin.SON_SEPARE, CauseFin.FORMAT)
private const val DEBUT_REFUSE = 1_000_000L

/** Faux s'il ne reste rien à regarder : ni ses fichiers, ni sa trace ne se gardent. */
fun seGarde(
    cause: CauseFin,
    octets: Long,
): Boolean = octets > 0 && (cause !in CONTENUS_REFUSES || octets >= DEBUT_REFUSE)

/** Temps laissé, sans rien recevoir, à une connexion perdue. */
const val PATIENCE_MS = 600_000L

/** Entre deux essais, une fois passés les premiers, rapprochés. */
const val RELANCE_MS = 30_000L

/** Le plus gros morceau HLS accepté. */
const val MORCEAU_MAX = 200_000_000L

private const val ATTENTE_MIN_MS = 1_000L
private const val ATTENTE_MAX_MS = 30_000L

/** Temps entre deux lectures d'une liste HLS. [neuve] : la dernière proposait quelque chose à prendre. */
fun attenteListe(
    annonceMs: Long,
    neuve: Boolean,
): Long = (if (neuve) annonceMs else annonceMs / 2).coerceIn(ATTENTE_MIN_MS, ATTENTE_MAX_MS)

/** Bouts de suite, d'une couture à l'autre, qui peuvent ne rien montrer avant de ralentir. */
private const val BOUTS_SANS_IMAGE = 3

/**
 * Temps à laisser avant le bout suivant quand [bouts] de suite n'ont donné aucune image : un flux peut être fait de
 * milliers de ruptures, et le lecteur se referait à chacune.
 */
fun pauseSansImage(bouts: Int): Long {
    if (bouts < BOUTS_SANS_IMAGE) return 0
    // Au-delà de cinq doublements, la limite est atteinte.
    val doublements = minOf(bouts - BOUTS_SANS_IMAGE, 5)
    return minOf(ATTENTE_MIN_MS shl doublements, ATTENTE_MAX_MS)
}

private val NOM_PARTIE = Regex("zapea-\\d{8}-\\d{6}-\\d{1,19}-\\d{2,6}\\.ts")

/** Rien de la liste ni du guide n'entre dans un nom de fichier : un numéro et une date suffisent. */
fun nomEnregistrement(
    id: Long,
    debut: Date,
    fuseau: TimeZone = TimeZone.getDefault(),
): String {
    val date = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).apply { timeZone = fuseau }
    return "zapea-${date.format(debut)}-$id"
}

/** [rang] : 1 pour la première partie. */
fun nomPartie(
    enregistrement: String,
    rang: Int,
): String = "$enregistrement-${rang.toString().padStart(2, '0')}.ts"

/** Faux pour tout ce que [nomPartie] n'a pas fabriqué, dont un chemin vers un autre dossier. */
fun estNomDePartie(nom: String): Boolean = NOM_PARTIE.matches(nom)
