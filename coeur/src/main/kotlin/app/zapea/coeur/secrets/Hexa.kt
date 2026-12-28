package app.zapea.coeur.secrets

fun ByteArray.enHexa(): String = joinToString("") { "%02x".format(it) }

/** À n'appeler que sur un texte déjà contrôlé : deux chiffres hexadécimaux par octet. */
fun String.octetsHexa(): ByteArray = ByteArray(length / 2) { substring(2 * it, 2 * it + 2).toInt(16).toByte() }
