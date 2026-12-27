package app.zapea.coeur.essai

import java.io.InputStream

/** Flux produit au fur et à mesure, pour essayer de très grandes listes sans les garder en mémoire. */
class FluxFabrique(
    morceaux: Sequence<String>,
) : InputStream() {
    private val suite = morceaux.iterator()
    private var courant = ByteArray(0)
    private var position = 0

    /** Octets déjà fournis au lecteur. */
    var fournis = 0L
        private set

    override fun read(): Int {
        val un = ByteArray(1)
        return if (read(un, 0, 1) < 0) -1 else un[0].toInt() and 0xff
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        while (position == courant.size) {
            if (!suite.hasNext()) return -1
            courant = suite.next().toByteArray()
            position = 0
        }
        val nombre = minOf(len, courant.size - position)
        courant.copyInto(b, off, position, position + nombre)
        position += nombre
        fournis += nombre
        return nombre
    }
}
