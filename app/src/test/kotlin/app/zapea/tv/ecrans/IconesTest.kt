package app.zapea.tv.ecrans

import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.addPathNodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IconesTest {
    @Test
    fun `chaque trace se lit en entier`() {
        Icone.entries.forEach { icone ->
            val noeuds = addPathNodes(icone.trace)
            // Une lettre mal placée arrête la lecture : chaque commande écrite doit donner au moins un trait.
            val commandes = icone.trace.count { it.isLetter() }
            assertTrue("$icone : ${noeuds.size} traits pour $commandes commandes", noeuds.size >= commandes)
            assertTrue("$icone", noeuds.first() is PathNode.MoveTo)
        }
    }

    @Test
    fun `vingt-neuf dessins differents, dans le meme carre`() {
        val traces = Icone.entries.map { it.trace }
        assertEquals(29, traces.distinct().size)
        Icone.entries.forEach { icone ->
            assertEquals("$icone", 24f to 24f, icone.image.viewportWidth to icone.image.viewportHeight)
            assertEquals("$icone", 1, icone.image.root.size)
        }
    }

    @Test
    fun `les initiales viennent des deux premiers mots`() {
        val attendues =
            mapOf(
                "Horizon 1" to "H1",
                "boréale" to "B",
                "Terre et Mer" to "TE",
                "|FR| Galerie" to "FG",
                "★ Vieux  Phare" to "VP",
                "★" to "",
                "" to "",
            )
        attendues.forEach { (nom, voulues) -> assertEquals(nom, voulues, initiales(nom)) }
    }
}
