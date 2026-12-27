package app.zapea.tv.donnees

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class JournalTest {
    @get:Rule
    val dossier = TemporaryFolder()

    @Test
    fun `une erreur est notee sans adresse`() {
        val journal = Journal(File(dossier.root, "journal.txt"))
        assertEquals("", journal.lire())
        journal.noter("Lecture de http://exemple.invalid/SECRET", IOException("http://exemple.invalid/SECRET"))
        val texte = journal.lire()
        assertTrue(texte, texte.contains("Lecture de [retiré] : IOException"))
        assertFalse(texte, texte.contains("SECRET") || texte.contains("exemple"))
    }

    @Test
    fun `la taille reste bornee et les dernieres lignes sont gardees`() {
        val fichier = File(dossier.root, "journal.txt")
        val journal = Journal(fichier, tailleMax = 2_000)
        repeat(500) { journal.noter("événement $it") }
        assertTrue(fichier.length() < 2_200)
        val texte = journal.lire()
        assertTrue(texte.endsWith("événement 499\n"))
        assertTrue(texte.startsWith("20"))
    }

    @Test
    fun `un journal impossible a ecrire n'arrete rien`() {
        Journal(dossier.root).noter("perdu")
    }
}
