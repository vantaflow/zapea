package app.zapea.coeur.guide

import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture

private const val TRANCHE = 6 * 60 * 60_000L

/** Heures, numéros et index compris. */
private const val LIGNE_OCTETS = 110L
private const val AVANT_MINIMUM = -1L
private const val APRES_MINIMUM = 1L

/** Place d'un texte dans la base : une lettre arabe y prend deux octets, un caractère chinois trois. */
private fun octetsDe(texte: String): Int = texte.sumOf(::octetsDe)

private fun octetsDe(lettre: Char): Int =
    when {
        lettre.code < 0x80 -> 1
        lettre.code < 0x800 -> 2
        else -> 3
    }

/** Borne la place d'un guide : ce qui est le plus loin de maintenant part d'abord, passé comme futur. */
class Plafond(
    private val max: Long,
    private val maintenant: Long,
) {
    private val octets = sortedMapOf<Long, Long>()
    private var total = 0L
    private var garde = Periode(Long.MIN_VALUE, Long.MAX_VALUE)

    /** Place occupée par ce qui est gardé, estimée. */
    val occupes: Long get() = total

    fun accepte(programme: ProgrammeLu): Boolean = programme.debut >= garde.debut && programme.debut < garde.fin

    /**
     * Compte un programme accepté. Rend la période à garder quand il faut purger, sinon nul.
     * Lève [EchecLecture] si même les heures proches ne tiennent pas.
     */
    fun compter(programme: ProgrammeLu): Periode? {
        val taille = LIGNE_OCTETS + octetsDe(programme.titre) + octetsDe(programme.resume.orEmpty())
        val tranche = Math.floorDiv(programme.debut - maintenant, TRANCHE)
        octets[tranche] = (octets[tranche] ?: 0) + taille
        total += taille
        if (total <= max) return null
        while (total > max / 5 * 4 && retirerLaPlusLoin()) Unit
        if (total > max) throw EchecLecture(CauseEchec.TROP_GROS)
        return garde
    }

    /** Faux s'il ne reste que l'indispensable : de six heures avant à douze heures après. */
    private fun retirerLaPlusLoin(): Boolean {
        val premiere = octets.firstKey()
        val derniere = octets.lastKey()
        val avant = AVANT_MINIMUM - premiere
        val apres = derniere - APRES_MINIMUM
        if (avant <= 0 && apres <= 0) return false
        val retiree = if (apres >= avant) derniere else premiere
        total -= octets.remove(retiree) ?: 0
        val limite = maintenant + retiree * TRANCHE
        garde =
            if (retiree == derniere) {
                garde.copy(fin = minOf(garde.fin, limite))
            } else {
                garde.copy(debut = maxOf(garde.debut, limite + TRANCHE))
            }
        return true
    }
}
