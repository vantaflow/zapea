package app.zapea.coeur.lecture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce qu'un fichier vidéo écrit lui-même n'est pas digne de confiance : ni sa longueur, ni son nombre. */
class TextesTest {
    private fun piste(
        nom: String?,
        type: TypePiste = TypePiste.SON,
    ) = Piste(type, "aac", nom = nom)

    @Test
    fun `un nom de piste tient sur une ligne courte, sans adresse ni signe cache`() {
        assertEquals("Français, version longue", piste("  Français,\n version\u202E longue ").nomClair)
        assertEquals(40, piste("a".repeat(5_000)).nomClair!!.length)
        assertEquals("Son", piste("Son http://exemple.invalid/code").nomClair)
        listOf(null, "", " \n\u0000", "http://exemple.invalid").forEach { assertNull(piste(it).nomClair) }
    }

    @Test
    fun `les pistes proposees sont en nombre raisonnable et gardent leur rang`() {
        val sons = List(5_000) { piste("Son $it") }
        val melees = listOf(piste("Texte", TypePiste.TEXTE)) + sons
        val lues = melees.proposees(TypePiste.SON)
        assertEquals(40, lues.size)
        assertEquals(sons.take(40), lues)
        assertEquals(1, melees.proposees(TypePiste.TEXTE).size)
    }

    @Test
    fun `des sous-titres ne couvrent jamais l'image`() {
        assertEquals("— Où vas-tu ?\n— Au phare.", sousTitresClairs(listOf("— Où vas-tu ?\r\n\n— Au phare. ")))
        val enorme = sousTitresClairs(List(1_000) { "mot ".repeat(1_000) })
        assertEquals(6, enorme.lines().size)
        assertTrue(enorme.lines().all { it.length <= 120 })
        assertEquals("", sousTitresClairs(listOf("\u0000", " \n ")))
    }
}
