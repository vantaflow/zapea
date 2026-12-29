package app.zapea.coeur.enregistrement

/** Taille d'un paquet MPEG-TS. */
const val PAQUET = 188

/** Au-delà, le genre d'un contenu est tranché. */
const val DEBUT_MAX = 64 * 1024

private const val SYNCHRO: Byte = 0x47
private const val BROUILLAGE = 0xC0

/** Paquets qui doivent se suivre pour y croire : la valeur de synchronisation existe aussi dans les images. */
private const val CONFIRMES = 5
private const val ECART = (CONFIRMES - 1) * PAQUET

/** Paquets comptés avant de dire un flux brouillé. */
private const val FENETRE = 2_000

private val LISTE = "#EXTM3U".toByteArray()
private val MARQUE_UTF8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
private val BOITES_MP4 = listOf("ftyp", "styp", "moof")

enum class GenreFlux { MPEG_TS, HLS, AUTRE }

/**
 * Genre d'un contenu d'après ses premiers octets : ni l'adresse, ni ce qu'annonce le serveur ne sont sûrs. Nul : il en
 * faut plus. [complet] : rien ne suivra.
 */
fun genreDe(
    debut: ByteArray,
    taille: Int,
    complet: Boolean = false,
): GenreFlux? {
    val texte = if (debut.commencePar(MARQUE_UTF8, 0, taille)) MARQUE_UTF8.size else 0
    return when {
        debut.commencePar(LISTE, texte, taille) -> GenreFlux.HLS
        premierPaquet(debut, 0, taille) >= 0 -> GenreFlux.MPEG_TS
        complet && taille >= PAQUET && enPaquets(debut, taille) -> GenreFlux.MPEG_TS
        complet || taille >= DEBUT_MAX -> GenreFlux.AUTRE
        else -> null
    }
}

/** Morceau de MP4 : il ne se met pas bout à bout comme du MPEG-TS. */
fun estFmp4(
    debut: ByteArray,
    taille: Int,
): Boolean = taille >= 8 && String(debut, 4, 4, Charsets.ISO_8859_1) in BOITES_MP4

private fun ByteArray.commencePar(
    voulu: ByteArray,
    depuis: Int,
    taille: Int,
): Boolean = taille - depuis >= voulu.size && voulu.indices.all { this[depuis + it] == voulu[it] }

/** Vrai si tout se découpe en paquets depuis le début, le dernier pouvant être incomplet. */
private fun enPaquets(
    octets: ByteArray,
    fin: Int,
): Boolean = (0 until fin step PAQUET).all { octets[it] == SYNCHRO }

/** Place du premier paquet suivi d'assez d'autres, ou -1. */
private fun premierPaquet(
    octets: ByteArray,
    debut: Int,
    fin: Int,
): Int {
    for (place in debut until fin - ECART) {
        if (octets[place] == SYNCHRO && (1 until CONFIRMES).all { octets[place + it * PAQUET] == SYNCHRO }) return place
    }
    return -1
}

/**
 * Ne donne à [sortie] que des paquets entiers, dans l'ordre. Ce qui précède le premier est jeté, un paquet abîmé
 * aussi. Un paquet incomplet attend sa suite.
 */
class Paquets(
    private val sortie: (ByteArray, Int, Int) -> Unit,
) {
    private var tampon = ByteArray(DEBUT_MAX)
    private var fin = 0
    private var cale = false
    private var vus = 0
    private var brouilles = 0

    /** Vrai dès que plus de la moitié des paquets d'une même fenêtre sont brouillés. */
    var brouille = false
        private set

    /** Octets jetés depuis le dernier paquet valable. */
    var perdus = 0L
        private set

    fun passer(
        octets: ByteArray,
        debut: Int,
        longueur: Int,
    ) {
        if (tampon.size < fin + longueur) tampon = tampon.copyOf(fin + longueur)
        octets.copyInto(tampon, fin, debut, debut + longueur)
        fin += longueur
        var position = 0
        while (true) {
            if (!cale) {
                val trouvee = premierPaquet(tampon, position, fin)
                // Sans paquet en vue, seule la fin peut encore en commencer un.
                val gardee = if (trouvee >= 0) trouvee else maxOf(position, fin - ECART)
                perdus += gardee - position
                position = gardee
                if (trouvee < 0) break
                cale = true
            }
            position = envoyer(position)
            if (position == fin || tampon[position] == SYNCHRO) break
            cale = false
        }
        tampon.copyInto(tampon, 0, position, fin)
        fin -= position
    }

    /** Ce qui vient ne continue pas ce qui précède : un paquet incomplet est jeté. */
    fun oublierReste() {
        // Un contenu très court n'a pas eu de quoi se confirmer.
        if (!cale && enPaquets(tampon, fin)) envoyer(0)
        fin = 0
        cale = false
    }

    /** Envoie les paquets entiers à partir de [debut], et rend la place du suivant. */
    private fun envoyer(debut: Int): Int {
        var position = debut
        while (position + PAQUET <= fin && tampon[position] == SYNCHRO) {
            compter(tampon[position + 3])
            position += PAQUET
        }
        if (position > debut) {
            sortie(tampon, debut, position - debut)
            perdus = 0
        }
        return position
    }

    private fun compter(drapeaux: Byte) {
        if (drapeaux.toInt() and BROUILLAGE != 0) brouilles++
        if (++vus < FENETRE) return
        if (brouilles > FENETRE / 2) brouille = true
        vus = 0
        brouilles = 0
    }
}
