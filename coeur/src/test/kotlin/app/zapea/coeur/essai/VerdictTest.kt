package app.zapea.coeur.essai

import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Piste
import app.zapea.coeur.lecture.TypePiste
import app.zapea.coeur.lecture.TypePiste.IMAGE
import app.zapea.coeur.lecture.TypePiste.SON
import app.zapea.coeur.lecture.TypePiste.TEXTE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerdictTest {
    private val image = Piste(IMAGE, "h264")
    private val son = Piste(SON, "aac")
    private val sain = Constat(listOf(image, son), imageAffichee = true, positionMs = 3_000)

    private fun verdict(
        constat: Constat,
        attendu: Set<TypePiste> = setOf(IMAGE, SON),
        confirme: Boolean? = true,
    ) = juger(constat, attendu, confirme).let { it.verdict to it.cause }

    @Test
    fun `mesure et vu par l'utilisateur, le format est lu`() {
        assertEquals(Verdict.LU to null, verdict(sain))
        assertEquals(Verdict.LU to null, verdict(sain, confirme = null))
    }

    @Test
    fun `mesure mais pas confirme, le format est a revoir`() {
        assertEquals(Verdict.A_REVOIR to null, verdict(sain, confirme = false))
    }

    @Test
    fun `un son non pris en charge n'est pas lu, meme sans erreur`() {
        val muet = sain.copy(pistes = listOf(image, son.copy(lisible = false)))
        assertEquals(Verdict.NON_LU to Cause.NON_PRIS_EN_CHARGE, verdict(muet))
    }

    @Test
    fun `une piste attendue mais absente n'est pas un succes`() {
        assertEquals(Verdict.NON_LU to Cause.PISTE_ABSENTE, verdict(sain.copy(pistes = listOf(image))))
        assertEquals(Verdict.NON_LU to Cause.PISTE_ABSENTE, verdict(Constat(), attendu = emptySet()))
    }

    @Test
    fun `ecran noir, image figee et texte jamais affiche sont reperes`() {
        assertEquals(Verdict.NON_LU to Cause.PAS_D_IMAGE, verdict(sain.copy(imageAffichee = false)))
        assertEquals(Verdict.NON_LU to Cause.FIGE, verdict(sain.copy(positionMs = 0)))
        val sousTitres = sain.copy(pistes = listOf(image, Piste(TEXTE, "srt")))
        assertEquals(Verdict.NON_LU to Cause.PAS_DE_TEXTE, verdict(sousTitres, setOf(IMAGE, TEXTE)))
        assertEquals(Verdict.LU to null, verdict(sousTitres.copy(texteAffiche = true), setOf(IMAGE, TEXTE)))
    }

    @Test
    fun `une panne de reseau n'est jamais un format non lu`() {
        assertEquals(Verdict.PAS_DE_REPONSE to Cause.RESEAU, verdict(sain.copy(panne = Panne.RESEAU)))
        assertEquals(Verdict.NON_LU to Cause.CERTIFICAT, verdict(sain.copy(panne = Panne.CERTIFICAT)))
        assertEquals(Verdict.NON_LU to Cause.NON_PRIS_EN_CHARGE, verdict(sain.copy(panne = Panne.FORMAT)))
        assertEquals(Verdict.NON_LU to Cause.AUTRE, verdict(sain.copy(panne = Panne.AUTRE)))
    }

    @Test
    fun `sans attente precise, toutes les pistes trouvees comptent`() {
        assertEquals(Verdict.LU to null, verdict(sain, attendu = emptySet()))
        val muet = sain.copy(pistes = listOf(image, son.copy(lisible = false)))
        assertEquals(Verdict.NON_LU to Cause.NON_PRIS_EN_CHARGE, verdict(muet, attendu = emptySet()))
    }

    @Test
    fun `l'attente s'arrete des que l'issue est connue`() {
        assertFalse(Constat().issueConnue(setOf(IMAGE)))
        assertTrue(sain.issueConnue(setOf(IMAGE, SON)))
        assertTrue(Constat(panne = Panne.AUTRE).issueConnue(setOf(IMAGE)))
        assertTrue(Constat(listOf(image.copy(lisible = false))).issueConnue(setOf(IMAGE)))
    }
}
