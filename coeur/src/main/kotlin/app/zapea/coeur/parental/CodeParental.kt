package app.zapea.coeur.parental

import app.zapea.coeur.secrets.pbkdf2
import java.security.MessageDigest

const val CHIFFRES_CODE = 4
private const val ITERATIONS = 20_000
private const val ITERATIONS_MAX = 1_000_000
private const val VERSION = "1"
private val FORME = Regex("\\d{$CHIFFRES_CODE}")
private val HEXA = Regex("([0-9a-f]{2}){16,64}")

/**
 * Ce qui est gardé à la place du code. Quatre chiffres ne font que 10 000 codes : cette empreinte évite
 * de garder le code lisible, elle n'arrête pas quelqu'un qui copierait la base de l'application.
 */
fun empreinteCode(
    code: String,
    sel: ByteArray,
    iterations: Int = ITERATIONS,
): String {
    require(code.matches(FORME))
    val empreinte = pbkdf2(code.toByteArray(), sel, iterations)
    return listOf(VERSION, iterations, sel.enHexa(), empreinte.enHexa()).joinToString(":")
}

/** Faux aussi si [garde] est illisible : un texte abîmé n'ouvre rien. */
fun codeJuste(
    code: String,
    garde: String,
): Boolean {
    val parties = garde.split(':')
    if (!code.matches(FORME) || parties.size != 4 || parties[0] != VERSION) return false
    val iterations = parties[1].toIntOrNull()?.takeIf { it in 1..ITERATIONS_MAX } ?: return false
    val (sel, attendue) = parties.drop(2).map { it.depuisHexa() ?: return false }
    return MessageDigest.isEqual(attendue, pbkdf2(code.toByteArray(), sel, iterations))
}

private fun ByteArray.enHexa() = joinToString("") { "%02x".format(it) }

private fun String.depuisHexa(): ByteArray? {
    if (!matches(HEXA)) return null
    return ByteArray(length / 2) { substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
