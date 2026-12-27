package app.zapea.coeur.journal

private const val CAUSES_MAX = 8
private val SUSPECT =
    Regex(
        listOf(
            "[a-z][a-z0-9+.-]*(?:://|%3A%2F%2F)",
            "\\S*\\b(?:user(?:name)?|pass(?:word)?|token|mac)=",
            "\\S+@\\S",
            "\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b",
            "\\[?[0-9a-f]{0,4}(?::[0-9a-f]{0,4}){3,}",
            "\\b(?:[a-z0-9-]+\\.)+[a-z]{2,}\\b",
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )

/** Coupe chaque ligne dès qu'une adresse, un serveur ou un identifiant peut commencer. */
fun sansAdresses(texte: String): String =
    texte.lines().joinToString("\n") { ligne ->
        SUSPECT.find(ligne)?.let { ligne.substring(0, it.range.first) + "[retiré]" } ?: ligne
    }

/** Genre et lieu d'une erreur et de ses causes. Jamais son message : il contient souvent l'adresse. */
fun decrire(erreur: Throwable): String =
    generateSequence(erreur) { it.cause }.take(CAUSES_MAX).joinToString(" < ") {
        val lieu = it.stackTrace.firstOrNull()
        val nom = it.javaClass.name.substringAfterLast('.')
        if (lieu == null) nom else "$nom (${lieu.className.substringAfterLast('.')}:${lieu.lineNumber})"
    }
