package app.zapea.coeur.listes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EcheanceTest {
    private val jour = 24 * HEURE_MS
    private val maintenant = 1_000 * jour

    private fun echue(
        importeeDepuis: Long?,
        essaiDepuis: Long? = importeeDepuis,
        echec: CauseEchec? = null,
    ): Boolean {
        val importee = importeeDepuis?.let { maintenant - it }
        val essai = essaiDepuis?.let { maintenant - it }
        return estEchue(maintenant, Historique(importee, essai, echec), jour)
    }

    @Test
    fun `une liste est echue apres son delai, pas avant`() {
        assertFalse(echue(jour - 1))
        assertTrue(echue(jour))
        assertTrue(echue(null))
    }

    @Test
    fun `chaque cause d'echec a son attente`() {
        CauseEchec.entries.forEach { cause ->
            val attente =
                when (cause) {
                    CauseEchec.HORS_LIGNE -> 0
                    CauseEchec.SANS_REPONSE, CauseEchec.COUPEE, CauseEchec.SERVEUR -> HEURE_MS
                    CauseEchec.INTROUVABLE, CauseEchec.A_RESSAISIR -> HEURE_MS
                    // Insister ne rouvre pas un abonnement terminé.
                    CauseEchec.EXPIRE -> jour
                    else -> jour
                }
            assertTrue("$cause", echue(3 * jour, attente, cause))
            if (attente > 0) assertFalse("$cause", echue(3 * jour, attente - 1, cause))
        }
        assertEquals(15, CauseEchec.entries.size)
    }

    @Test
    fun `une horloge qui recule ne bloque pas les mises a jour`() {
        assertTrue(echue(-jour))
        assertTrue(echue(3 * jour, -HEURE_MS, CauseEchec.REFUSE))
    }
}
