package app.zapea.tv.enregistrement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Où l'on enregistre. Jusqu'à Android 10, un explorateur de fichiers lit tout, sauf le dossier privé. */
class DossiersTest {
    private val prive = File("/data/user/0/app/files")
    private val interne = File("/storage/emulated/0/Android/data/app/files")
    private val cle = File("/storage/1234-ABCD/Android/data/app/files")

    private fun reperes(
        externes: List<File>,
        retirables: Set<File>,
        emulees: Set<File>,
    ) = dossiers(prive, externes, { it in retirables }, { it in emulees }).map { it.repere }

    private val sousPrive = File(prive, "enregistrements").path
    private val sousCle = File(cle, "enregistrements").path

    @Test
    fun laMemoireDeLaBoxEstToujoursLeDossierPrive() {
        assertEquals(listOf(sousPrive, sousCle), reperes(listOf(interne, cle), setOf(cle), setOf(interne)))
        // Le rang ne dit rien : la clé peut venir en premier.
        assertEquals(listOf(sousPrive, sousCle), reperes(listOf(cle, interne), setOf(cle), setOf(interne)))
        assertEquals(listOf(sousPrive), reperes(emptyList(), emptySet(), emptySet()))
        // Carte adoptée par Android : retirable, mais c'est la mémoire partagée de la box.
        assertEquals(listOf(sousPrive), reperes(listOf(interne), setOf(interne), setOf(interne)))
        // Vieille box : une partition fixe, lisible par toutes les applications.
        assertEquals(listOf(sousPrive), reperes(listOf(interne), emptySet(), emptySet()))
    }

    @Test
    fun unSupportQuiPartPendantLaQuestionNeSeProposePas() {
        val parti: (File) -> Boolean = { throw IllegalArgumentException("plus de support ici") }
        assertEquals(listOf(sousPrive), dossiers(prive, listOf(cle), parti, { false }).map { it.repere })
        assertEquals(listOf(sousPrive), dossiers(prive, listOf(cle), { true }, parti).map { it.repere })
    }

    @Test
    fun leDossierPriveEstToujoursPresent() {
        // Sans rien demander à Android, qui ne connaît que les supports.
        assertTrue(dossiers(prive, emptyList(), { true }, { false }).single().present())
    }
}
