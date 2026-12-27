package app.zapea.coeur

import kotlin.random.Random

/** Code court gardé par l'application, pour prouver qu'une mise à jour ne perd rien. */
object Temoin {
    const val LETTRES = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private const val LONGUEUR = 6

    fun creer(hasard: Random = Random.Default): String {
        val debut = String(CharArray(LONGUEUR - 1) { LETTRES[hasard.nextInt(LETTRES.length)] })
        return debut + controle(debut)
    }

    fun estValide(texte: String?): Boolean =
        texte != null &&
            texte.length == LONGUEUR &&
            texte.all { it in LETTRES } &&
            texte.last() == controle(texte.dropLast(1))

    private fun controle(debut: String): Char = LETTRES[debut.sumOf { LETTRES.indexOf(it) } % LETTRES.length]
}
