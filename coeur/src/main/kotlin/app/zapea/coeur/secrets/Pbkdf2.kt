package app.zapea.coeur.secrets

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.xor

private const val BLOC = 32
private const val PAS = 4_096

/**
 * PBKDF2-HMAC-SHA256 (RFC 8018), que les Android d'avant la version 8 ne connaissent pas.
 * [secret] ne doit pas être vide. [avancer] est appelé régulièrement : y lever une erreur arrête le calcul.
 */
fun pbkdf2(
    secret: ByteArray,
    sel: ByteArray,
    iterations: Int,
    taille: Int = BLOC,
    avancer: () -> Unit = {},
): ByteArray {
    require(iterations > 0 && taille > 0)
    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
    val sortie = ByteArray(taille)
    for (bloc in 0..(taille - 1) / BLOC) {
        val numero = bloc + 1
        mac.update(sel)
        val tour = mac.doFinal(ByteArray(4) { (numero ushr (24 - 8 * it)).toByte() })
        val cumul = tour.copyOf()
        repeat(iterations - 1) {
            if (it % PAS == 0) avancer()
            // Même tableau à chaque passage : des centaines de milliers d'autres ne partent pas à la poubelle.
            mac.update(tour)
            mac.doFinal(tour, 0)
            for (i in cumul.indices) cumul[i] = cumul[i] xor tour[i]
        }
        cumul.copyInto(sortie, bloc * BLOC, 0, minOf(BLOC, taille - bloc * BLOC))
    }
    return sortie
}
