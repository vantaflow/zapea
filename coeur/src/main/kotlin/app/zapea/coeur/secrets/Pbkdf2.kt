package app.zapea.coeur.secrets

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.xor

private const val BLOC = 32

/**
 * PBKDF2-HMAC-SHA256 (RFC 8018), que les Android d'avant la version 8 ne connaissent pas.
 * [secret] ne doit pas être vide.
 */
fun pbkdf2(
    secret: ByteArray,
    sel: ByteArray,
    iterations: Int,
    taille: Int = BLOC,
): ByteArray {
    require(iterations > 0 && taille > 0)
    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
    val sortie = ByteArray(taille)
    for (bloc in 0..(taille - 1) / BLOC) {
        val numero = bloc + 1
        mac.update(sel)
        var tour = mac.doFinal(ByteArray(4) { (numero ushr (24 - 8 * it)).toByte() })
        val cumul = tour.copyOf()
        repeat(iterations - 1) {
            tour = mac.doFinal(tour)
            for (i in cumul.indices) cumul[i] = cumul[i] xor tour[i]
        }
        cumul.copyInto(sortie, bloc * BLOC, 0, minOf(BLOC, taille - bloc * BLOC))
    }
    return sortie
}
