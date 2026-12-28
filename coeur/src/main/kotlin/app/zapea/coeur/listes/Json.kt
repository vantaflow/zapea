package app.zapea.coeur.listes

import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader

private const val BLOC_MAX = 256 * 1024
private const val PROFONDEUR_MAX = 32
private const val NOMBRE_MAX = 40

class JsonInvalide : Exception()

/** Réponse lue en entier, de [limite] caractères au plus. */
fun lireJson(
    flux: InputStream,
    limite: Int = BLOC_MAX,
): Any? {
    val texte = StringBuilder()
    val lecteur = InputStreamReader(flux, Charsets.UTF_8)
    val tampon = CharArray(8 * 1024)
    while (true) {
        val lus = lecteur.read(tampon)
        if (lus < 0) break
        texte.append(tampon, 0, lus)
        if (texte.length > limite) throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
    }
    if (texte.isBlank()) throw EchecLecture(CauseEchec.VIDE)
    return analyserJson(texte.toString().removePrefix("\uFEFF"))
}

/**
 * Objets d'un grand tableau JSON, rendus un par un sans le charger en entier ; nul : objet abîmé.
 * Un objet indexé (`{"0":{…}}`) est lu comme un tableau. Racine jamais refermée : réponse coupée.
 */
fun objetsJson(flux: InputStream): Sequence<Map<String, Any?>?> =
    sequence {
        val lecteur = InputStreamReader(flux, Charsets.UTF_8).buffered(32 * 1024)
        ouvrirRacine(lecteur)
        val bloc = StringBuilder()
        var profondeur = 1
        var chaine = false
        var echappe = false
        while (profondeur > 0) {
            val lu = lecteur.read()
            if (lu < 0) throw EchecLecture(CauseEchec.COUPEE)
            val c = lu.toChar()
            if (profondeur == 1 && !chaine && c == '{') bloc.setLength(0)
            if (bloc.length <= BLOC_MAX) bloc.append(c)
            when {
                echappe -> echappe = false
                chaine && c == '\\' -> echappe = true
                c == '"' -> chaine = !chaine
                chaine -> Unit
                c == '{' || c == '[' -> profondeur++
                c == '}' || c == ']' -> {
                    profondeur--
                    if (profondeur == 1 && c == '}') yield(objet(bloc))
                }
            }
            if (profondeur == 1 && !chaine) bloc.setLength(0)
        }
    }

private fun ouvrirRacine(lecteur: Reader) {
    while (true) {
        val c = lecteur.read()
        if (c < 0) throw EchecLecture(CauseEchec.VIDE)
        if (c.toChar().isWhitespace() || c == 0xFEFF) continue
        if (c != '['.code && c != '{'.code) throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
        return
    }
}

@Suppress("UNCHECKED_CAST")
private fun objet(bloc: StringBuilder): Map<String, Any?>? {
    if (bloc.length > BLOC_MAX) return null
    return try {
        analyserJson(bloc.toString()) as? Map<String, Any?>
    } catch (_: JsonInvalide) {
        null
    }
}

/** Objets en `Map`, tableaux en `List`, nombres en `Long` ou `Double`. */
fun analyserJson(texte: String): Any? = Analyseur(texte).tout()

/** Objet sur une seule ligne. Les champs nuls sont omis ; textes, entiers, booléens et listes de textes seulement. */
fun ecrireJson(champs: Map<String, Any?>): String =
    champs.entries
        .filter { it.value != null }
        .joinToString(",", "{", "}") { "${texteJson(it.key)}:${valeurJson(it.value)}" }

private fun valeurJson(valeur: Any?): String =
    when (valeur) {
        is String -> texteJson(valeur)
        is Boolean, is Int, is Long -> valeur.toString()
        is List<*> -> valeur.joinToString(",", "[", "]") { valeurJson(it) }
        else -> throw IllegalArgumentException("valeur imprévue")
    }

/** Une moitié de caractère isolée ne survivrait pas à UTF-8 : elle est écrite en chiffres. */
private fun texteJson(texte: String): String {
    val sortie = StringBuilder(texte.length + 2).append('"')
    texte.forEachIndexed { i, c ->
        val isolee =
            when {
                c.isHighSurrogate() -> texte.getOrNull(i + 1)?.isLowSurrogate() != true
                c.isLowSurrogate() -> texte.getOrNull(i - 1)?.isHighSurrogate() != true
                else -> false
            }
        when {
            c == '"' || c == '\\' -> sortie.append('\\').append(c)
            c < ' ' || isolee -> sortie.append("\\u%04x".format(c.code))
            else -> sortie.append(c)
        }
    }
    return sortie.append('"').toString()
}

private class Analyseur(
    private val texte: String,
) {
    private var i = 0

    fun tout(): Any? {
        val valeur = valeur(0)
        blancs()
        if (i != texte.length) throw JsonInvalide()
        return valeur
    }

    private fun valeur(profondeur: Int): Any? {
        if (profondeur > PROFONDEUR_MAX) throw JsonInvalide()
        blancs()
        return when (courant()) {
            '{' -> objet(profondeur)
            '[' -> tableau(profondeur)
            '"' -> chaine()
            't' -> mot("true", true)
            'f' -> mot("false", false)
            'n' -> mot("null", null)
            else -> nombre()
        }
    }

    private fun objet(profondeur: Int): Map<String, Any?> {
        val champs = linkedMapOf<String, Any?>()
        i++
        blancs()
        if (passer('}')) return champs
        do {
            blancs()
            val cle = chaine()
            blancs()
            if (!passer(':')) throw JsonInvalide()
            champs[cle] = valeur(profondeur + 1)
            blancs()
        } while (passer(','))
        if (!passer('}')) throw JsonInvalide()
        return champs
    }

    private fun tableau(profondeur: Int): List<Any?> {
        val valeurs = mutableListOf<Any?>()
        i++
        blancs()
        if (passer(']')) return valeurs
        do {
            valeurs += valeur(profondeur + 1)
            blancs()
        } while (passer(','))
        if (!passer(']')) throw JsonInvalide()
        return valeurs
    }

    private fun chaine(): String {
        if (!passer('"')) throw JsonInvalide()
        val sortie = StringBuilder()
        while (true) {
            val c = courant()
            i++
            when (c) {
                '"' -> return sortie.toString()
                '\\' -> sortie.append(echappement())
                else -> sortie.append(c)
            }
        }
    }

    private fun echappement(): Char {
        val c = courant()
        i++
        return when (c) {
            'n' -> '\n'
            't' -> '\t'
            'r' -> '\r'
            'b' -> '\b'
            'f' -> '\u000C'
            'u' -> {
                val code = texte.substring(i, minOf(i + 4, texte.length)).toIntOrNull(16) ?: throw JsonInvalide()
                i += 4
                code.toChar()
            }
            '"', '\\', '/' -> c
            else -> throw JsonInvalide()
        }
    }

    private fun nombre(): Any {
        val debut = i
        while (i < texte.length && (texte[i].isDigit() || texte[i] in "+-.eE")) i++
        if (i - debut > NOMBRE_MAX) throw JsonInvalide()
        val brut = texte.substring(debut, i)
        return brut.toLongOrNull() ?: brut.toDoubleOrNull() ?: throw JsonInvalide()
    }

    private fun <T> mot(
        attendu: String,
        valeur: T,
    ): T {
        if (!texte.startsWith(attendu, i)) throw JsonInvalide()
        i += attendu.length
        return valeur
    }

    private fun courant(): Char = texte.getOrNull(i) ?: throw JsonInvalide()

    private fun passer(c: Char): Boolean = (texte.getOrNull(i) == c).also { if (it) i++ }

    private fun blancs() {
        while (i < texte.length && texte[i].isWhitespace()) i++
    }
}
