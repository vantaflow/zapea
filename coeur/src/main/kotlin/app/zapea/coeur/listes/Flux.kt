package app.zapea.coeur.listes

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException

const val LIMITE_LISTE = 100_000_000L
private const val LIGNE_MAX = 64 * 1024
private const val TAMPON = 32 * 1024
private const val BOM = "\uFEFF"

/** Décompresse au besoin, et arrête la lecture à [limite] octets une fois décompressés. */
fun ouvrirFlux(
    brut: InputStream,
    limite: Long = LIMITE_LISTE,
): InputStream {
    val flux = PushbackInputStream(brut.buffered(TAMPON), 2)
    val premier = flux.read()
    val second = if (premier < 0) -1 else flux.read()
    if (second >= 0) flux.unread(second)
    if (premier >= 0) flux.unread(premier)
    val gzip = premier == 0x1f && second == 0x8b
    return try {
        FluxLimite(if (gzip) GZIPInputStream(flux, TAMPON).buffered(TAMPON) else flux, limite)
    } catch (_: EOFException) {
        throw EchecLecture(CauseEchec.COUPEE)
    }
}

private class FluxLimite(
    flux: InputStream,
    private var reste: Long,
) : FilterInputStream(flux) {
    override fun read(): Int = compter({ super.read() }) { if (it < 0) 0 else 1 }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int = compter({ super.read(b, off, len) }) { maxOf(it, 0) }

    private inline fun compter(
        lire: () -> Int,
        octets: (Int) -> Int,
    ): Int {
        val lu =
            try {
                lire()
            } catch (_: EOFException) {
                throw EchecLecture(CauseEchec.COUPEE)
            } catch (_: ZipException) {
                throw EchecLecture(CauseEchec.COUPEE)
            }
        reste -= octets(lu)
        if (reste < 0) throw EchecLecture(CauseEchec.TROP_GROS)
        return lu
    }
}

/** Lecture d'un octet pour un flux qui ne sait lire que par paquets. */
fun InputStream.lireUn(): Int {
    val un = ByteArray(1)
    return if (read(un, 0, 1) < 0) -1 else un[0].toInt() and 0xff
}

/** Lit ligne par ligne, sans jamais garder plus d'une ligne en mémoire. */
class Lignes(
    private val flux: InputStream,
    private val ligneMax: Int = LIGNE_MAX,
) {
    private val tampon = ByteArray(TAMPON)
    private var position = 0
    private var fin = 0
    private var apresRetour = false

    /** La dernière ligne dépassait la limite : son contenu est perdu. */
    var tropLongue = false
        private set
    var octetsLus = 0L
        private set

    /** Nul à la fin. */
    fun lire(): String? {
        val ligne = ByteArrayOutputStream()
        tropLongue = false
        var commencee = false
        while (true) {
            val c = octet()
            if (c < 0) return if (commencee) rendre(ligne) else null
            if (c == '\n'.code && apresRetour) {
                apresRetour = false
                continue
            }
            apresRetour = c == '\r'.code
            if (c == '\n'.code || c == '\r'.code) return rendre(ligne)
            commencee = true
            if (ligne.size() < ligneMax) ligne.write(c) else tropLongue = true
        }
    }

    private fun octet(): Int {
        if (position == fin) {
            fin = flux.read(tampon, 0, TAMPON)
            position = 0
            if (fin <= 0) {
                fin = 0
                return -1
            }
            octetsLus += fin
        }
        return tampon[position++].toInt() and 0xff
    }

    private fun rendre(ligne: ByteArrayOutputStream): String = decoder(ligne.toByteArray()).removePrefix(BOM)
}

/** UTF-8 s'il est valable, sinon le [codage] annoncé, sinon l'ancien codage de Windows, encore courant. */
internal fun decoder(
    octets: ByteArray,
    codage: String? = null,
): String =
    try {
        val strict = Charsets.UTF_8.newDecoder()
        strict.decode(ByteBuffer.wrap(octets)).toString()
    } catch (_: CharacterCodingException) {
        String(octets, charsetDe(codage) ?: Charset.forName("windows-1252"))
    }

/** UTF-8 annoncé à tort ne compte pas : le texte vient d'être refusé en UTF-8. */
private fun charsetDe(codage: String?): Charset? =
    try {
        codage?.let { Charset.forName(it) }?.takeIf { it != Charsets.UTF_8 }
    } catch (_: IllegalArgumentException) {
        null
    }
