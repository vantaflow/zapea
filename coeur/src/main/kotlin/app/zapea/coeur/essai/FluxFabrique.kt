package app.zapea.coeur.essai

import app.zapea.coeur.listes.lireUn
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

    override fun read(): Int = lireUn()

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
