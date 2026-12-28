package app.zapea.coeur.listes

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class ReseauTest {
    private fun adresses(vararg textes: String) = textes.map(InetAddress::getByName)

    @Test
    fun `un nom n'est de la maison que si toutes ses adresses le sont`() {
        assertTrue(estMaison(adresses("192.168.1.9")))
        assertTrue(estMaison(adresses("127.0.0.1", "::1")))
        assertFalse(estMaison(adresses("192.168.1.9", "203.0.113.5")))
        assertFalse(estMaison(adresses("203.0.113.5")))
        // Nom inconnu : aucun droit.
        assertFalse(estMaison(emptyList()))
    }
}
