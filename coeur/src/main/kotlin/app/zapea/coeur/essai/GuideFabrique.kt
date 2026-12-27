package app.zapea.coeur.essai

import app.zapea.coeur.guide.Programme
import app.zapea.coeur.guide.Sens
import app.zapea.coeur.guide.SourceGuide

private const val MINUTE = 60_000L
private const val FAMILLES = 10

/** Guide inventé, calculé à la demande : rien n'est gardé en mémoire. */
class GuideFabrique(
    private val debut: Long,
    private val fin: Long,
    override val nombre: Int = 10_000,
) : SourceGuide {
    override fun nom(ligne: Int): String = "Chaîne d'essai ${ligne + 1}"

    override fun programmes(
        ligne: Int,
        debut: Long,
        fin: Long,
    ): List<Programme> {
        val durees = durees(ligne)
        val tour = durees.sum() * MINUTE
        if (tour == 0L) return emptyList()
        val de = maxOf(debut, this.debut)
        val a = minOf(fin, this.fin)
        val trouves = mutableListOf<Programme>()
        var tours = (de - this.debut) / tour
        var instant = this.debut + tours * tour
        while (instant < a) {
            durees.forEachIndexed { i, minutes ->
                val suivant = instant + minutes * MINUTE
                val trou = ligne % FAMILLES == 3 && i % 2 == 1
                if (!trou && suivant > de && instant < a) {
                    trouves += Programme(instant, suivant, "Émission ${ligne + 1}-${tours * durees.size + i + 1}")
                }
                instant = suivant
            }
            tours++
        }
        return trouves
    }

    /** Une famille sur dix : très courts, très longs, vide, avec des trous ; le reste, des durées courantes. */
    private fun durees(ligne: Int): List<Int> =
        when (ligne % FAMILLES) {
            0 -> listOf(1, 2, 5, 3, 1, 4)
            1 -> listOf(24 * 60, 180, 7 * 60)
            2 -> emptyList()
            else -> List(5) { COURANTES[(ligne / FAMILLES + ligne + it * 3) % COURANTES.size] }
        }

    private companion object {
        val COURANTES = listOf(30, 55, 90, 15, 120, 26, 45, 10)
    }
}

/** Descend plus qu'il ne monte, pour traverser beaucoup de chaînes, et va dans les quatre sens. */
fun sensDuParcours(i: Int): Sens =
    when (i % 100) {
        in 0 until 50 -> Sens.BAS
        in 50 until 65 -> Sens.DROITE
        in 65 until 85 -> Sens.HAUT
        else -> Sens.GAUCHE
    }
