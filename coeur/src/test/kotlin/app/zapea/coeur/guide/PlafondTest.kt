package app.zapea.coeur.guide

import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.Historique
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HEURE = 3_600_000L

class PlafondTest {
    private val maintenant = 1_000 * JOUR_MS
    private val canal = Canal(setOf("i:a"), Periode(0, Long.MAX_VALUE))

    private fun a(heures: Int): ProgrammeLu {
        val debut = maintenant + heures * HEURE
        return ProgrammeLu(canal, debut, debut + HEURE, "x".repeat(10), null)
    }

    @Test
    fun `le plus lointain part d'abord, passe comme futur`() {
        // Cent vingt octets par programme ; de 7 jours avant à 3 jours après.
        val plafond = Plafond(10_000, maintenant)
        var gardee: Periode? = null
        (-168 until 72).forEach { heures ->
            val p = a(heures)
            if (plafond.accepte(p)) gardee = plafond.compter(p) ?: gardee
        }
        assertTrue("${plafond.occupes}", plafond.occupes <= 10_000)
        val periode = gardee!!
        val avant = (maintenant - periode.debut) / HEURE
        assertTrue("$avant h avant", avant in 6..100)
        assertTrue(plafond.accepte(a(0)) && plafond.accepte(a(11)))
        assertFalse(plafond.accepte(a(-168)))
    }

    @Test
    fun `les dernieres chaines gardent leurs heures proches`() {
        val plafond = Plafond(50_000, maintenant)
        val servies =
            (1..20).count { _ ->
                val acceptes = (0 until 72).filter { plafond.accepte(a(it)) }
                acceptes.forEach { plafond.compter(a(it)) }
                acceptes.containsAll((0 until 12).toList())
            }
        assertEquals(20, servies)
    }

    @Test
    fun `la place compte les octets, pas les lettres`() {
        fun place(titre: String): Long {
            val plafond = Plafond(1_000_000, maintenant)
            plafond.compter(ProgrammeLu(canal, maintenant, maintenant + HEURE, titre, null))
            return plafond.occupes
        }
        assertEquals(listOf(10L, 20L), listOf("é", "新").map { (place(it.repeat(10)) - place("a".repeat(10))) })
    }

    @Test
    fun `si meme l'indispensable deborde, le guide est refuse`() {
        val plafond = Plafond(1_000, maintenant)
        val erreur = assertThrows(EchecLecture::class.java) { repeat(50) { plafond.compter(a(it % 6)) } }
        assertEquals(CauseEchec.TROP_GROS, erreur.raison)
    }

    @Test
    fun `la fiche dit ce qui passe et ce qui suit`() {
        fun p(
            de: Long,
            a: Long,
        ) = ProgrammeDetaille(Programme(de, a, "$de"), null)
        val lus = listOf(p(30, 40), p(10, 20), p(15, 25))
        assertEquals("15", ficheDe(lus, 16).actuel!!.programme.titre)
        assertEquals("30", ficheDe(lus, 16).suivant!!.titre)
        val trou = ficheDe(lus, 27)
        assertNull(trou.actuel)
        assertEquals(30L, trou.finit)
        assertNull(ficheDe(lus, 35).suivant)
        assertEquals(Fiche(null, null), ficheDe(emptyList(), 5))
    }

    @Test
    fun `l'etat du guide est dit`() {
        fun etat(
            vararg guides: Historique,
            enCours: Boolean = false,
        ) = etatDesGuides(guides.toList(), enCours, maintenant)
        val echec = CauseEchec.SERVEUR
        assertEquals(EtatGuides.ABSENT, etat())
        assertEquals(EtatGuides.ABSENT, etat(Historique(null, maintenant, echec)))
        assertEquals(EtatGuides.CHARGEMENT, etat(enCours = true))
        assertEquals(EtatGuides.PRET, etat(Historique(maintenant - 30 * HEURE, null, null)))
        assertEquals(EtatGuides.ANCIEN, etat(Historique(maintenant - 30 * HEURE, maintenant, echec)))
        assertEquals(EtatGuides.ANCIEN, etat(Historique(maintenant - 50 * HEURE, null, null), enCours = true))
        assertEquals(EtatGuides.PRET, etat(Historique(maintenant + 50 * HEURE, null, null)))
    }
}
