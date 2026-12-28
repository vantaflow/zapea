package app.zapea.coeur.secrets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChiffreTest {
    private val chiffre = Chiffre(ByteArray(32) { it.toByte() })
    private val clair = "adresse avec accents : é à ç"

    @Test
    fun `un secret se relit, meme vide`() {
        listOf(clair, "", "x".repeat(10_000)).forEach {
            assertEquals(it, chiffre.dechiffrer("acces", chiffre.chiffrer("acces", it)))
        }
    }

    @Test
    fun `le meme texte ne donne jamais deux fois le meme secret`() {
        assertEquals(500, List(500) { chiffre.chiffrer("acces", clair).toList() }.toSet().size)
        assertEquals(500, List(500) { chiffre.chiffrer("acces", clair).slice(1..12) }.toSet().size)
    }

    @Test
    fun `chaque octet abime est refuse`() {
        val secret = chiffre.chiffrer("acces", clair)
        secret.indices.forEach { i ->
            val abime = secret.copyOf().also { it[i] = (it[i] + 1).toByte() }
            assertNull("octet $i", chiffre.dechiffrer("acces", abime))
        }
        listOf(0, 1, 13, 28, secret.size - 1).forEach { assertNull(chiffre.dechiffrer("acces", secret.copyOf(it))) }
    }

    @Test
    fun `un autre usage ou une autre cle ne lit rien`() {
        val secret = chiffre.chiffrer("acces", clair)
        assertNull(chiffre.dechiffrer("adresse", secret))
        assertNull(Chiffre(ByteArray(32)).dechiffrer("acces", secret))
    }

    @Test
    fun `l'empreinte est stable et propre a la cle`() {
        assertEquals(chiffre.empreinte("repere"), chiffre.empreinte("repere"))
        assertEquals(64, chiffre.empreinte("repere").length)
        assertNotEquals(chiffre.empreinte("repere"), chiffre.empreinte("reperé"))
        assertNotEquals(chiffre.empreinte("repere"), Chiffre(ByteArray(32)).empreinte("repere"))
    }

    @Test
    fun `la cle des empreintes voyage d'un appareil a l'autre`() {
        val autre = Chiffre(ByteArray(32), chiffre.cleEmpreinte)
        assertEquals(chiffre.empreinte("repere"), autre.empreinte("repere"))
        assertNull(autre.dechiffrer("acces", chiffre.chiffrer("acces", clair)))
    }

    @Test
    fun `un acces se relit et ne s'affiche jamais`() {
        val m3u = Acces.depuis(Acces.M3u("adresse-secrete").enTexte()) as Acces.M3u
        assertEquals("adresse-secrete", m3u.adresse)
        val xtream = Acces.depuis(Acces.Xtream("serveur", "moi", "mot secret").enTexte()) as Acces.Xtream
        val champs = listOf(xtream.serveur, xtream.utilisateur, xtream.motDePasse)
        assertEquals(listOf("serveur", "moi", "mot secret"), champs)
        assertEquals(Acces.Fichier, Acces.depuis(Acces.Fichier.enTexte()))
        listOf("", "AUTRE", "M3U", "XTREAM\u0000a").forEach { assertNull(Acces.depuis(it)) }
        val affiches = listOf(m3u, xtream, ChaineImportee("Une", "", "cle", "secret-1", "secret-2")).toString()
        listOf("adresse-secrete", "serveur", "moi", "secret").forEach { assertFalse(affiches.contains(it)) }
    }
}
