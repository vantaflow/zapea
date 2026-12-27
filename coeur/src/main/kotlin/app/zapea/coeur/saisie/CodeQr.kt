package app.zapea.coeur.saisie

/** Texte le plus long que ce code peut porter : assez pour une adresse locale et son code. */
const val QR_MAX = 42
private const val COTE = 29
private const val DONNEES = 44
private const val CORRECTION = 26
private const val ALIGNEMENT = 22

/** Protection du format, fixée par la norme. */
private const val MASQUE_FORMAT = 0x5412
private const val MASQUES = 8

/** Plus grave que tous les autres défauts réunis. */
private const val FAUX_CENTRE = 100_000

/** Suite qui ressemble à un coin, et tromperait un lecteur. */
private val FAUX_COINS = listOf("10111010000", "00001011101")

/**
 * Code à scanner de version 3, en octets, correction moyenne. Rend les modules noirs, ligne par ligne, sans marge.
 * Parmi les huit motifs de la norme, garde le plus facile à lire.
 */
fun codeQr(texte: String): Array<BooleanArray> {
    val octets = texte.toByteArray(Charsets.ISO_8859_1)
    require(octets.size <= QR_MAX) { "texte trop long" }
    val donnees = remplir(octets)
    val tout = donnees + correction(donnees)
    return List(MASQUES) { Dessin(it).tracer(tout) }.minBy { fauxCentres(it) * FAUX_CENTRE + penalite(it) }
}

private fun remplir(octets: ByteArray): IntArray {
    val bits = StringBuilder("0100")
    bits.append(octets.size.enBits())
    octets.forEach { bits.append((it.toInt() and 0xff).enBits()) }
    bits.append("0".repeat(minOf(4, DONNEES * 8 - bits.length)))
    while (bits.length % 8 != 0) bits.append('0')
    val pleins = bits.chunked(8).map { it.toInt(2) }
    return IntArray(DONNEES) { pleins.getOrNull(it) ?: if ((it - pleins.size) % 2 == 0) 0xEC else 0x11 }
}

private fun Int.enBits() = toString(2).padStart(8, '0')

/** Octets de correction de Reed-Solomon. */
private fun correction(donnees: IntArray): IntArray {
    val diviseur = IntArray(CORRECTION).also { it[CORRECTION - 1] = 1 }
    var racine = 1
    repeat(CORRECTION) {
        for (j in diviseur.indices) {
            diviseur[j] = produit(diviseur[j], racine) xor (diviseur.getOrNull(j + 1) ?: 0)
        }
        racine = produit(racine, 2)
    }
    var reste = IntArray(CORRECTION)
    for (octet in donnees) {
        val facteur = octet xor reste[0]
        reste = IntArray(CORRECTION) { (reste.getOrNull(it + 1) ?: 0) xor produit(diviseur[it], facteur) }
    }
    return reste
}

private fun produit(
    a: Int,
    b: Int,
): Int {
    var total = 0
    for (i in 7 downTo 0) {
        total = (total shl 1) xor ((total ushr 7) * 0x11D)
        total = total xor (((b ushr i) and 1) * a)
    }
    return total
}

/**
 * Endroits qu'un lecteur prendrait pour le centre d'un coin : bandes 1-1-3-1-1, dans les deux sens, à moitié près.
 * Les trois vrais coins y sont comptés aussi, donc de la même façon pour chaque motif.
 */
private fun fauxCentres(noirs: Array<BooleanArray>): Int {
    var total = 0
    for (y in 0 until COTE) {
        for (x in 0 until COTE) {
            if (noirs[y][x] && bandes(x) { noirs[y][it] } && bandes(y) { noirs[it][x] }) total++
        }
    }
    return total
}

/** Longueurs des cinq bandes autour de [centre], sur une ligne ou une colonne, comparées à celles d'un coin. */
private fun bandes(
    centre: Int,
    noir: (Int) -> Boolean,
): Boolean {
    fun compter(
        depart: Int,
        sens: Int,
        couleur: Boolean,
    ): Int {
        var i = depart
        while (i in 0 until COTE && noir(i) == couleur) i += sens
        return (i - depart) * sens
    }
    val avant = compter(centre, -1, true)
    val apres = compter(centre, 1, true)
    val blancAvant = compter(centre - avant, -1, false)
    val blancApres = compter(centre + apres, 1, false)
    val bordAvant = compter(centre - avant - blancAvant, -1, true)
    val bordApres = compter(centre + apres + blancApres, 1, true)
    val cotes = listOf(blancAvant, blancApres, bordAvant, bordApres)
    val milieu = avant + apres - 1
    val unite = (cotes.sum() + milieu) / 7.0
    return cotes.all { it > unite / 2 && it < unite * 3 / 2 } && milieu > unite * 3 / 2 && milieu < unite * 9 / 2
}

/** Défauts de lisibilité, selon les quatre règles de la norme. */
private fun penalite(noirs: Array<BooleanArray>): Int {
    val lignes = noirs.map { ligne -> ligne.joinToString("") { if (it) "1" else "0" } }
    val colonnes = noirs.indices.map { x -> lignes.joinToString("") { it[x].toString() } }
    val suites = (lignes + colonnes).sumOf { penaliteLigne(it) }
    var carres = 0
    for (y in 1 until COTE) {
        for (x in 1 until COTE) {
            val c = noirs[y][x]
            if (c == noirs[y - 1][x] && c == noirs[y][x - 1] && c == noirs[y - 1][x - 1]) carres += 3
        }
    }
    val part = lignes.sumOf { ligne -> ligne.count { it == '1' } } * 100 / (COTE * COTE)
    val ecart = if (part < 50) 50 - part else part - 50
    return suites + carres + ecart / 5 * 10
}

private fun penaliteLigne(ligne: String): Int {
    val longues = Regex("0{5,}|1{5,}").findAll(ligne).sumOf { it.value.length - 2 }
    val coins = FAUX_COINS.sumOf { coin -> ligne.indices.count { ligne.startsWith(coin, it) } }
    return longues + coins * 40
}

private class Dessin(
    private val masque: Int,
) {
    private val noirs = Array(COTE) { BooleanArray(COTE) }
    private val reserves = Array(COTE) { BooleanArray(COTE) }

    fun tracer(octets: IntArray): Array<BooleanArray> {
        for (i in 0 until COTE) {
            poser(6, i, i % 2 == 0)
            poser(i, 6, i % 2 == 0)
        }
        reperer(3, 3)
        reperer(COTE - 4, 3)
        reperer(3, COTE - 4)
        for (dx in -2..2) {
            for (dy in -2..2) poser(ALIGNEMENT + dx, ALIGNEMENT + dy, maxOf(absolu(dx), absolu(dy)) != 1)
        }
        format()
        remplir(octets)
        return noirs
    }

    private fun poser(
        x: Int,
        y: Int,
        noir: Boolean,
    ) {
        noirs[y][x] = noir
        reserves[y][x] = true
    }

    /** Grand carré d'un coin, avec sa bordure blanche. */
    private fun reperer(
        x: Int,
        y: Int,
    ) {
        for (dx in -4..4) {
            for (dy in -4..4) {
                val distance = maxOf(absolu(dx), absolu(dy))
                val dedans = x + dx in 0 until COTE && y + dy in 0 until COTE
                if (dedans) poser(x + dx, y + dy, distance != 2 && distance != 4)
            }
        }
    }

    private fun format() {
        var reste = masque
        repeat(10) { reste = (reste shl 1) xor ((reste ushr 9) * 0x537) }
        val format = (masque shl 10 or reste) xor MASQUE_FORMAT

        fun bit(i: Int) = (format ushr i) and 1 == 1
        for (i in 0..5) poser(8, i, bit(i))
        poser(8, 7, bit(6))
        poser(8, 8, bit(7))
        poser(7, 8, bit(8))
        for (i in 9..14) poser(14 - i, 8, bit(i))
        for (i in 0..7) poser(COTE - 1 - i, 8, bit(i))
        for (i in 8..14) poser(8, COTE - 15 + i, bit(i))
        poser(8, COTE - 8, true)
    }

    /** Remonte et redescend par bandes de deux colonnes, de droite à gauche. */
    private fun remplir(octets: IntArray) {
        var i = 0
        val bandes = (COTE - 1 downTo 8 step 2) + (5 downTo 1 step 2)
        for (droite in bandes) {
            val monte = (droite + 1) and 2 == 0
            for (pas in 0 until COTE) {
                val y = if (monte) COTE - 1 - pas else pas
                for (x in listOf(droite, droite - 1)) {
                    if (reserves[y][x]) continue
                    val bit = i < octets.size * 8 && (octets[i / 8] ushr (7 - i % 8)) and 1 == 1
                    noirs[y][x] = bit != inverse(x, y)
                    i++
                }
            }
        }
    }

    private fun inverse(
        x: Int,
        y: Int,
    ): Boolean =
        when (masque) {
            0 -> (x + y) % 2
            1 -> y % 2
            2 -> x % 3
            3 -> (x + y) % 3
            4 -> (x / 3 + y / 2) % 2
            5 -> x * y % 2 + x * y % 3
            6 -> (x * y % 2 + x * y % 3) % 2
            else -> ((x + y) % 2 + x * y % 3) % 2
        } == 0

    private fun absolu(n: Int) = if (n < 0) -n else n
}
