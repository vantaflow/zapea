package app.zapea.coeur.lecture

import app.zapea.coeur.essai.Constat
import app.zapea.coeur.essai.Panne
import app.zapea.coeur.essai.Piste
import app.zapea.coeur.essai.TypePiste
import app.zapea.coeur.listes.EtatCompte
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepriseTest {
    private val rythme = Rythme()

    /** Attentes accordées à une suite de pannes, jusqu'au premier refus de continuer. */
    private fun attentes(
        vararg pannes: Panne,
        commencee: Boolean = false,
    ): List<Long> {
        var essais = Essais()
        val accordees = mutableListOf<Long>()
        for (panne in pannes) {
            val (suite, essai) = essais.suivant(panne, commencee, rythme) ?: break
            essais = suite
            accordees += essai.attenteMs
        }
        return accordees
    }

    @Test
    fun `une coupure a trois essais, un refus un seul`() {
        val reseau = Panne.RESEAU
        assertEquals(listOf(1_000L, 3_000L, 5_000L), attentes(reseau, reseau, reseau, reseau))
        assertEquals(listOf(1_000L, 3_000L, 5_000L), attentes(Panne.AUTRE, reseau, Panne.AUTRE, reseau))
        listOf(Panne.REFUS, Panne.COMPLET).forEach { assertEquals(listOf(2_500L), attentes(it, it)) }
        listOf(Panne.FORMAT, Panne.PROTEGE, Panne.CERTIFICAT).forEach { assertEquals(emptyList<Long>(), attentes(it)) }
    }

    @Test
    fun `apres une coupure, un refus garde son essai, et le total reste a trois`() {
        val reseau = Panne.RESEAU
        assertEquals(listOf(1_000L, 2_500L), attentes(reseau, Panne.REFUS, Panne.REFUS))
        assertEquals(listOf(1_000L, 2_500L, 5_000L), attentes(reseau, Panne.REFUS, reseau, reseau))
        assertEquals(listOf(1_000L, 3_000L, 5_000L), attentes(reseau, reseau, reseau, Panne.REFUS))
    }

    @Test
    fun `un flux abime en cours de route est repris, pas un format illisible des le depart`() {
        assertEquals(1, attentes(Panne.FORMAT, commencee = true).size)
        assertEquals(0, attentes(Panne.PROTEGE, commencee = true).size)
    }

    @Test
    fun `l'annonce donne le numero de l'essai`() {
        val (suite, premier) = Essais().suivant(Panne.RESEAU, false, rythme)!!
        assertEquals(Essai(1, 3, 1_000, refus = false), premier)
        assertEquals(2, suite.suivant(Panne.RESEAU, false, rythme)!!.second.numero)
        assertEquals(Essai(1, 1, 2_500, refus = true), suite.suivant(Panne.REFUS, false, rythme)!!.second)
    }

    @Test
    fun `chaque code d'erreur a son genre`() {
        val sansReponse = mapOf(1_000 to Panne.AUTRE, 2_001 to Panne.RESEAU, 3_001 to Panne.FORMAT)
        val suite = mapOf(4_003 to Panne.FORMAT, 5_001 to Panne.AUTRE, 6_004 to Panne.PROTEGE)
        (sansReponse + suite).forEach { (code, panne) -> assertEquals("$code", panne, panneLecture(code, null)) }
        val refus = listOf(400, 401, 402, 403, 451, 511, 884).associateWith { Panne.REFUS }
        val passagers = listOf(404, 408, 410, 416, 500, 502, 503, 509).associateWith { Panne.RESEAU }
        (refus + passagers + (429 to Panne.COMPLET)).forEach { (http, panne) ->
            assertEquals("$http", panne, panneLecture(2_004, http))
        }
    }

    @Test
    fun `le compte precise la cause d'un refus seulement`() {
        listOf(Panne.REFUS, Panne.COMPLET).forEach {
            assertEquals(CauseArret.PEUT_ETRE_COMPLET, causeArret(it, null))
            assertEquals(CauseArret.COMPLET, causeArret(it, EtatCompte.COMPLET))
            assertEquals(CauseArret.EXPIRE, causeArret(it, EtatCompte.INACTIF))
            assertEquals(CauseArret.REFUS, causeArret(it, EtatCompte.ACTIF))
        }
        assertEquals(CauseArret.MUETTE, causeArret(Panne.RESEAU, EtatCompte.COMPLET))
        assertEquals(CauseArret.PROTEGE, causeArret(Panne.PROTEGE, null))
    }

    @Test
    fun `une chaine s'arrete seulement si aucune image n'est lisible`() {
        val bonne = Piste(TypePiste.IMAGE, "avc")
        val mauvaise = Piste(TypePiste.IMAGE, "av1", lisible = false)
        val protegee = mauvaise.copy(protegee = true)
        assertNull(Constat(listOf(mauvaise, bonne)).arret)
        assertNull(Constat(listOf(Piste(TypePiste.SON, "ac4", lisible = false), bonne)).arret)
        assertEquals(Panne.FORMAT, Constat(listOf(mauvaise)).arret)
        assertEquals(Panne.PROTEGE, Constat(listOf(protegee)).arret)
        assertEquals(Panne.RESEAU, Constat(listOf(bonne), terminee = true).arret)
        assertEquals(Panne.REFUS, Constat(listOf(bonne), panne = Panne.REFUS, terminee = true).arret)
    }
}
