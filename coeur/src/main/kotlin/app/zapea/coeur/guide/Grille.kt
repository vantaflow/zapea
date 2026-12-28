package app.zapea.coeur.guide

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private const val MINUTE = 60_000L

/** Heures en millisecondes UTC, fin exclue. */
data class Programme(
    val debut: Long,
    val fin: Long,
    val titre: String,
)

/** Morceau de temps d'une ligne ; [programme] nul : rien n'est communiqué pour ce moment. */
data class Case(
    val debut: Long,
    val fin: Long,
    val programme: Programme?,
)

/** Pourquoi un moment est sans titre : rien n'est communiqué, pas encore chargé, ou chaîne verrouillée. */
private const val HEURE_MS = 3_600_000L

enum class Motif { ABSENT, ATTENTE, MASQUE }

interface SourceGuide {
    val nombre: Int

    fun nom(ligne: Int): String

    /** Programmes qui touchent la période, ou nul s'ils ne sont pas encore chargés. */
    fun programmes(
        ligne: Int,
        debut: Long,
        fin: Long,
    ): List<Programme>?

    fun motif(
        ligne: Int,
        debut: Long,
        fin: Long,
    ): Motif = Motif.ABSENT

    /** Programme passé que le fournisseur permet de revoir. */
    fun aRevoir(
        ligne: Int,
        case: Case,
    ): Boolean = false
}

enum class Sens { HAUT, BAS, GAUCHE, DROITE }

/** La sélection est une ligne et une heure, jamais un numéro de case : elle survit à l'arrivée des programmes. */
data class Position(
    val ligne: Int,
    val instant: Long,
    val premiereLigne: Int,
    val fenetre: Long,
)

/** Période couverte par le guide et taille de ce qui est visible. */
data class Cadre(
    val debut: Long,
    val fin: Long,
    val lignes: Int = 7,
    val duree: Long = 120 * MINUTE,
    val pas: Long = 30 * MINUTE,
) {
    fun ouvrir(
        nombre: Int,
        ligne: Int,
        maintenant: Long,
    ): Position {
        val instant = maintenant.coerceIn(debut, fin - 1)
        val premiere = (ligne - lignes / 2).coerceIn(0, maxOf(0, nombre - lignes))
        return Position(ligne, instant, premiere, borner(instant - Math.floorMod(instant, pas)))
    }

    /** Cases de la fenêtre et d'une fenêtre de marge de chaque côté, sans trou ni chevauchement. */
    fun cases(
        source: SourceGuide,
        ligne: Int,
        fenetre: Long,
    ): List<Case> {
        val de = maxOf(debut, fenetre - duree)
        val a = minOf(fin, fenetre + 2 * duree)
        val cases = mutableListOf<Case>()
        var atteint = de
        for (p in source.programmes(ligne, de, a).orEmpty().sortedBy { it.debut }) {
            val d = maxOf(p.debut, atteint)
            val f = minOf(p.fin, a)
            if (f <= d) continue
            if (d > atteint) cases += vides(source, ligne, atteint, d)
            cases += Case(d, f, p)
            atteint = f
        }
        if (atteint < a) cases += vides(source, ligne, atteint, a)
        return cases
    }

    /**
     * Un vide sans programme tient en une case. Une chaîne verrouillée, elle, est coupée d'heure en heure :
     * rien n'est dit de ses programmes, mais un moment passé peut se choisir, puis se revoir avec le code.
     */
    private fun vides(
        source: SourceGuide,
        ligne: Int,
        de: Long,
        a: Long,
    ): List<Case> {
        if (source.motif(ligne, de, a) != Motif.MASQUE) return listOf(Case(de, a, null))
        val premiere = de - Math.floorMod(de, HEURE_MS) + HEURE_MS
        val coupes = listOf(de) + (premiere until a step HEURE_MS) + a
        return coupes.zipWithNext { d, f -> Case(d, f, null) }
    }

    fun caseChoisie(
        source: SourceGuide,
        position: Position,
    ): Case = cases(source, position.ligne, position.fenetre).first { position.instant < it.fin }

    /** Rend la même position quand le bord est atteint. */
    fun deplacer(
        source: SourceGuide,
        position: Position,
        sens: Sens,
    ): Position =
        when (sens) {
            Sens.HAUT -> changerLigne(source.nombre, position, -1)
            Sens.BAS -> changerLigne(source.nombre, position, 1)
            Sens.GAUCHE -> reculer(source, position)
            Sens.DROITE -> avancer(source, position)
        }

    /** Choisit une case visible, pour la souris. */
    fun viser(
        position: Position,
        ligne: Int,
        case: Case,
    ): Position = position.copy(ligne = ligne, instant = instantDans(case, position.fenetre))

    private fun changerLigne(
        nombre: Int,
        position: Position,
        ecart: Int,
    ): Position {
        val ligne = position.ligne + ecart
        if (ligne !in 0 until nombre) return position
        val premiere = position.premiereLigne.coerceIn(maxOf(0, ligne - lignes + 1), ligne)
        return position.copy(ligne = ligne, premiereLigne = premiere)
    }

    private fun avancer(
        source: SourceGuide,
        position: Position,
    ): Position {
        val cases = cases(source, position.ligne, position.fenetre)
        val i = cases.indexOfFirst { position.instant < it.fin }
        val suivante = cases.getOrNull(i + 1)
        val finVisible = position.fenetre + duree
        val reste = cases[i].fin - finVisible
        if (reste > pas || (suivante == null && reste > 0)) {
            // Case plus longue que l'écran : elle reste choisie, mais chaque appui avance.
            val fenetre = borner(position.fenetre + pas)
            return position.copy(fenetre = fenetre, instant = maxOf(position.instant, fenetre))
        }
        if (suivante == null) return position
        val aMontrer = minOf(suivante.fin, suivante.debut + pas)
        val fenetre = borner(position.fenetre + pasEntiers(aMontrer - finVisible))
        return position.copy(fenetre = fenetre, instant = instantDans(suivante, fenetre))
    }

    private fun reculer(
        source: SourceGuide,
        position: Position,
    ): Position {
        val cases = cases(source, position.ligne, position.fenetre)
        val i = cases.indexOfFirst { position.instant < it.fin }
        val precedente = cases.getOrNull(i - 1)
        val reste = position.fenetre - cases[i].debut
        if (reste > pas || (precedente == null && reste > 0)) {
            val fenetre = borner(position.fenetre - pas)
            return position.copy(fenetre = fenetre, instant = minOf(position.instant, fenetre + duree - 1))
        }
        if (precedente == null) return position
        val aMontrer = maxOf(precedente.debut, precedente.fin - pas)
        val fenetre = borner(position.fenetre - pasEntiers(position.fenetre - aMontrer))
        return position.copy(fenetre = fenetre, instant = instantDans(precedente, fenetre))
    }

    /** Un quart d'heure après le début visible, pour ne pas viser un programme qui finit à 20:01. */
    private fun instantDans(
        case: Case,
        fenetre: Long,
    ): Long {
        val de = maxOf(case.debut, fenetre)
        val a = minOf(case.fin, fenetre + duree)
        return if (a - de < pas) de + (a - de) / 2 else de + pas / 2
    }

    private fun pasEntiers(manque: Long): Long = if (manque <= 0) 0 else (manque + pas - 1) / pas * pas

    private fun borner(fenetre: Long): Long = fenetre.coerceIn(debut, maxOf(debut, fin - duree))
}

/** Étiquette d'heure ; les calculs restent en temps universel, donc sûrs les jours de changement d'heure. */
fun repere(
    instant: Long,
    fuseau: TimeZone,
): String = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = fuseau }.format(Date(instant))
