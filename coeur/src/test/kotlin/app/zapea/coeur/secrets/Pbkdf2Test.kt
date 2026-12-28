package app.zapea.coeur.secrets

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class Pbkdf2Test {
    private fun hexa(
        secret: String,
        sel: String,
        iterations: Int,
        taille: Int,
    ): String {
        val octets = pbkdf2(secret.toByteArray(), sel.toByteArray(), iterations, taille)
        return octets.joinToString("") { "%02x".format(it) }
    }

    /** Vecteurs publiés dans la RFC 7914, chapitre 11. */
    @Test
    fun `les vecteurs publics sont retrouves`() {
        val un =
            "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc" +
                "49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783"
        assertEquals(un, hexa("passwd", "salt", 1, 64))
        assertEquals(un.take(80), hexa("passwd", "salt", 1, 40))
        val deux =
            "4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56" +
                "a1d425a1225833549adb841b51c9b3176a272bdebba1d078478f62b397f33c8d"
        assertEquals(deux, hexa("Password", "NaCl", 80_000, 64))
    }

    @Test
    fun `le calcul de Java donne la meme chose`() {
        val reglages = PBEKeySpec("mot secret".toCharArray(), "un sel".toByteArray(), 20_000, 256)
        val attendu = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(reglages).encoded
        var pas = 0
        val obtenu = pbkdf2("mot secret".toByteArray(), "un sel".toByteArray(), 20_000) { pas++ }
        assertArrayEquals(attendu, obtenu)
        assertEquals(5, pas)
    }

    @Test
    fun `des reglages absurdes sont refuses`() {
        assertThrows(IllegalArgumentException::class.java) { hexa("a", "b", 0, 32) }
        assertThrows(IllegalArgumentException::class.java) { hexa("a", "b", 1, 0) }
    }
}
