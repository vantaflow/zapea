package app.zapea.coeur.guide

import app.zapea.coeur.essai.GuideFabrique
import app.zapea.coeur.guide.Sens.BAS
import app.zapea.coeur.guide.Sens.DROITE
import app.zapea.coeur.guide.Sens.GAUCHE
import app.zapea.coeur.guide.Sens.HAUT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone
import kotlin.random.Random

private const val MIN = 60_000L
private const val H = 60 * MIN

class GrilleTest {
    private val cadre = Cadre(debut = 0, fin = 96 * H)

    /** Chaque ligne est une liste de (début, fin) en minutes ; nulle : pas encore chargée. */
    private class Source(
        vararg val lignes: List<Pair<Int, Int>>?,
    ) : SourceGuide {
        val lues = mutableListOf<Int>()
        override val nombre get() = lignes.size

        override fun nom(ligne: Int) = "Chaîne $ligne"

        override fun programmes(
            ligne: Int,
            debut: Long,
            fin: Long,
        ): List<Programme>? {
            lues += ligne
            return lignes[ligne]?.map { (d, f) -> Programme(d * MIN, f * MIN, "$d-$f") }
        }
    }

    private fun titre(
        source: SourceGuide,
        position: Position,
    ) = cadre.caseChoisie(source, position).programme?.titre

    private fun depart(
        source: SourceGuide,
        minute: Int,
        ligne: Int = 0,
    ) = cadre.ouvrir(source.nombre, ligne, minute * MIN)

    private fun suite(
        source: SourceGuide,
        position: Position,
        vararg sens: Sens,
    ) = sens.fold(position) { p, s -> cadre.deplacer(source, p, s) }

    @Test
    fun `le guide s'ouvre a l'heure actuelle, sur un repere rond`() {
        val position = cadre.ouvrir(nombre = 100, ligne = 50, maintenant = 605 * MIN)
        assertEquals(Position(ligne = 50, instant = 605 * MIN, premiereLigne = 47, fenetre = 600 * MIN), position)
        assertEquals(0, cadre.ouvrir(3, 2, 0).premiereLigne)
        assertEquals(94 * H, cadre.ouvrir(3, 2, 200 * H).fenetre)
    }

    @Test
    fun `une chaine verrouillee se parcourt heure par heure, sans aucun titre`() {
        val libre = Source(emptyList())
        val cachee =
            object : SourceGuide by libre {
                override fun motif(
                    ligne: Int,
                    debut: Long,
                    fin: Long,
                ) = Motif.MASQUE
            }
        val maintenant = 630 * MIN
        val position = cadre.ouvrir(1, 0, maintenant)
        assertEquals(Case(600 * MIN, 660 * MIN, null), cadre.caseChoisie(cachee, position))
        val avant = cadre.deplacer(cachee, position, GAUCHE)
        // Terminée : elle peut se revoir, une fois le code donné.
        assertEquals(Case(540 * MIN, 600 * MIN, null), cadre.caseChoisie(cachee, avant))
        val cases = cadre.cases(cachee, 0, position.fenetre)
        cases.zipWithNext().forEach { (a, b) -> assertEquals(a.fin, b.debut) }
        // Sans verrou, un vide reste d'un seul tenant.
        assertEquals(1, cadre.cases(libre, 0, position.fenetre).size)
    }

    @Test
    fun `les cases couvrent tout le temps sans trou ni chevauchement`() {
        val source = Source(listOf(130 to 150, 60 to 100, 90 to 120, 140 to 140, 170 to 160))
        val cases = cadre.cases(source, 0, 0)
        assertEquals(0L, cases.first().debut)
        assertEquals(4 * H, cases.last().fin)
        cases.zipWithNext().forEach { (a, b) -> assertEquals(a.fin, b.debut) }
        assertEquals(listOf(null, "60-100", "90-120", null, "130-150", null), cases.map { it.programme?.titre })
    }

    @Test
    fun `haut et bas gardent la meme heure, sans derive`() {
        val source = Source(listOf(0 to 60, 60 to 120), listOf(0 to 10, 10 to 110), listOf(0 to 75, 75 to 120))
        val position = depart(source, 70)
        assertEquals("60-120", titre(source, position))
        assertEquals("10-110", titre(source, suite(source, position, BAS)))
        assertEquals("0-75", titre(source, suite(source, position, BAS, BAS)))
        assertEquals(position, suite(source, position, BAS, BAS, HAUT, HAUT))
    }

    @Test
    fun `gauche et droite vont a la case voisine`() {
        val source = Source(listOf(0 to 20, 20 to 21, 21 to 100, 100 to 200, 200 to 300))
        val position = depart(source, 5)
        assertEquals("20-21", titre(source, suite(source, position, DROITE)))
        assertEquals("21-100", titre(source, suite(source, position, DROITE, DROITE)))
        assertEquals("20-21", titre(source, suite(source, position, DROITE, DROITE, GAUCHE)))
        // 100-200 dépasse l'écran : un appui de plus la fait défiler.
        val loin = suite(source, position, DROITE, DROITE, DROITE, DROITE, DROITE)
        assertEquals("200-300", titre(source, loin))
        assertTrue(loin.fenetre + cadre.duree >= 230 * MIN)
    }

    @Test
    fun `un programme tres long reste choisi pendant que la fenetre avance`() {
        val source = Source(listOf(0 to 1_440, 1_440 to 1_500))
        val position = suite(source, depart(source, 10), DROITE)
        assertEquals("0-1440", titre(source, position))
        assertEquals(30 * MIN, position.fenetre)
        val arrivee = generateSequence(position) { cadre.deplacer(source, it, DROITE) }.take(60)
        assertTrue(arrivee.any { titre(source, it) == "1440-1500" })
        assertEquals("0-1440", titre(source, suite(source, position, GAUCHE)))
    }

    @Test
    fun `une chaine vide ou pas encore chargee se parcourt aussi`() {
        val source = Source(emptyList(), null)
        listOf(0, 1).forEach { ligne ->
            val position = depart(source, 300, ligne)
            assertNull(titre(source, position))
            assertEquals(position.fenetre + cadre.pas, suite(source, position, DROITE).fenetre)
            assertEquals(position.fenetre - cadre.pas, suite(source, position, GAUCHE).fenetre)
        }
    }

    @Test
    fun `aux bords, la position ne change pas`() {
        val source = Source(listOf(0 to 60), listOf(5_700 to 5_760))
        val debut = depart(source, 10)
        assertEquals(debut, suite(source, debut, HAUT))
        assertEquals(debut, suite(source, debut, GAUCHE))
        val fin = depart(source, 5_750, ligne = 1)
        assertEquals(fin, suite(source, fin, BAS))
        assertEquals(fin, suite(source, fin, DROITE))
    }

    @Test
    fun `un deplacement ne lit que la ligne utile, quel que soit le nombre de chaines`() {
        val lignes = Array(10_000) { listOf(0 to 60, 60 to 120) }
        listOf(5, 9_990).forEach { ligne ->
            val source = Source(*lignes)
            val position = depart(source, 10, ligne)
            Sens.entries.forEach { cadre.deplacer(source, position, it) }
            assertTrue(source.lues.size <= Sens.entries.size)
            assertEquals(setOf(ligne), source.lues.toSet())
        }
    }

    @Test
    fun `la souris choisit la case visee`() {
        val source = Source(listOf(0 to 60, 60 to 65, 65 to 200))
        val position = depart(source, 10)
        cadre.cases(source, 0, position.fenetre).filter { it.debut < 2 * H }.forEach {
            assertEquals(it, cadre.caseChoisie(source, cadre.viser(position, 0, it)))
        }
    }

    @Test
    fun `apres deux mille deplacements au hasard, la selection reste juste et visible`() {
        val guide = GuideFabrique(cadre.debut, cadre.fin)
        val hasard = Random(7)
        var position = cadre.ouvrir(guide.nombre, 5_000, 30 * H)
        repeat(2_000) {
            val sens = Sens.entries.random(hasard)
            val suivante = cadre.deplacer(guide, position, sens)
            val case = cadre.caseChoisie(guide, suivante)
            assertTrue(suivante.instant in case.debut until case.fin)
            assertTrue(suivante.instant in suivante.fenetre until suivante.fenetre + cadre.duree)
            assertTrue(suivante.fenetre in cadre.debut..cadre.fin - cadre.duree)
            assertTrue(suivante.ligne in suivante.premiereLigne until suivante.premiereLigne + cadre.lignes)
            if (sens == HAUT || sens == BAS) assertEquals(position.instant, suivante.instant)
            position = suivante
        }
    }

    @Test
    fun `le changement d'heure ne touche que l'etiquette`() {
        val paris = TimeZone.getTimeZone("Europe/Paris")
        val automne = 1_792_886_400_000L // 25/10/2026 00:00 UTC
        val printemps = 1_806_192_000_000L // 28/03/2027 00:00 UTC
        assertEquals(listOf("02:00", "02:30", "02:00", "02:30"), List(4) { repere(automne + it * 30 * MIN, paris) })
        assertEquals(listOf("01:00", "01:30", "03:00"), List(3) { repere(printemps + it * 30 * MIN, paris) })
    }
}
