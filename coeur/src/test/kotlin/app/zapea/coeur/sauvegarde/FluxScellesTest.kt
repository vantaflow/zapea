package app.zapea.coeur.sauvegarde

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import javax.crypto.spec.SecretKeySpec

private const val SCELLE = BLOC + SCEAU

class FluxScellesTest {
    private val cle = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val enTete = ByteArray(30) { (it * 7).toByte() }

    private fun hexa(texte: String) = texte.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Octets variés, reproductibles. */
    private fun clair(taille: Int) = ByteArray(taille) { (it * 31 + it / 251).toByte() }

    private fun sceller(clair: ByteArray): ByteArray {
        val sortie = ByteArrayOutputStream()
        val scelle = SortieScellee(sortie, cle, enTete)
        // Par morceaux irréguliers, comme le ferait la compression.
        clair.toList().chunked(10_007).forEach { scelle.write(it.toByteArray()) }
        scelle.terminer()
        return sortie.toByteArray()
    }

    private fun lire(
        scelle: ByteArray,
        avec: ByteArray = enTete,
    ) = EntreeScellee(scelle.inputStream(), cle, avec).readBytes()

    /** Rend ce qui a été livré avant le refus. */
    private fun refuse(
        quoi: String,
        scelle: ByteArray,
        avec: ByteArray = enTete,
    ): ByteArray {
        val livre = ByteArrayOutputStream()
        val erreur = runCatching { EntreeScellee(scelle.inputStream(), cle, avec).copyTo(livre) }.exceptionOrNull()
        assertNotNull(quoi, erreur)
        assertEquals(quoi, CauseSauvegarde.REFUSE, (erreur as EchecSauvegarde).raison)
        return livre.toByteArray()
    }

    private fun blocs(scelle: ByteArray) = scelle.toList().chunked(SCELLE).map { it.toByteArray() }

    private fun coller(vararg blocs: ByteArray) = blocs.fold(ByteArray(0)) { tout, bloc -> tout + bloc }

    /** Cas de test 16 publié avec la définition de GCM. */
    @Test
    fun `le vecteur public est retrouve`() {
        val vecteur = "feffe9928665731c6d6a8f9467308308".repeat(2)
        val texte =
            "d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a72" +
                "1c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b39"
        val attendu =
            "522dc1f099567d07f47f37a32a84427d643a8cdcbfe5c0c97598a2bd2555d1aa" +
                "8cb08e48590dbb3da7b08b1056828838c5f61e6393ba7a0abcc9f662" +
                "76fc6ece0f4e1768cddf8853bb2d551b"
        val authentifie = hexa("feedfacedeadbeeffeedfacedeadbeefabaddad2")
        val clef = SecretKeySpec(hexa(vecteur), "AES")
        assertArrayEquals(hexa(attendu), sceller(clef, hexa("cafebabefacedbaddecaf888"), authentifie, hexa(texte)))
    }

    @Test
    fun `le nonce porte le numero et la fin`() {
        assertArrayEquals(ByteArray(12), nonce(0, false))
        assertArrayEquals(hexa("000000000000000102030401"), nonce(0x01020304, true))
    }

    @Test
    fun `toutes les tailles se relisent, autour des blocs aussi`() {
        listOf(0, 1, BLOC - 1, BLOC, BLOC + 1, 3 * BLOC, 3 * BLOC + 5).forEach { taille ->
            val scelle = sceller(clair(taille))
            val nombre = maxOf(1, (taille + BLOC - 1) / BLOC)
            assertEquals(taille + nombre * SCEAU, scelle.size)
            assertArrayEquals("$taille", clair(taille), lire(scelle))
        }
    }

    @Test
    fun `chaque octet change et chaque coupure sont refuses`() {
        val scelle = sceller(clair(200))
        scelle.indices.forEach { i ->
            val abime = scelle.copyOf().also { it[i] = (it[i] + 1).toByte() }
            assertEquals(0, refuse("octet $i", abime).size)
            assertEquals(0, refuse("coupure $i", scelle.copyOf(i)).size)
        }
        refuse("octet ajouté", scelle + 0)
        enTete.indices.forEach { i ->
            val autre = enTete.copyOf().also { it[i] = (it[i] + 1).toByte() }
            refuse("en-tête $i", scelle, autre)
        }
    }

    @Test
    fun `un bloc deplace, repete, retire ou en trop est refuse`() {
        val (a, b, c, d) = blocs(sceller(clair(3 * BLOC + 5)))
        // Coupé exactement entre deux blocs : rien d'abîmé, mais la fin manque.
        (1..3).forEach { refuse("coupé après $it", coller(a, b, c).copyOf(it * SCELLE)) }
        refuse("échangés", coller(b, a, c, d))
        refuse("répété", coller(a, b, b, c, d))
        refuse("retiré", coller(a, c, d))
        refuse("suivi d'un autre", coller(a, b, c, d, d))
        refuse("fin seule", d)
        val autre = blocs(sceller(ByteArray(3 * BLOC + 5)))
        assertTrue(refuse("d'un autre rang", coller(a, b, autre[0], d)).size <= 2 * BLOC)
    }

    @Test
    fun `rien n'est livre d'un bloc abime`() {
        val scelle = sceller(clair(3 * BLOC + 5))
        scelle[2 * SCELLE + 100]++
        assertArrayEquals(clair(3 * BLOC + 5).copyOf(2 * BLOC), refuse("troisième bloc", scelle))
    }

    @Test
    fun `sans terminer, le fichier reste sans fin`() {
        val sortie = ByteArrayOutputStream()
        SortieScellee(sortie, cle, enTete).use { it.write(clair(2 * BLOC + 5)) }
        refuse("pas terminé", sortie.toByteArray())
    }

    @Test
    fun `un fichier demesure est arrete`() {
        val scelle = sceller(clair(2 * BLOC))
        val erreur = runCatching { EntreeScellee(scelle.inputStream(), cle, enTete, 100_000).readBytes() }
        assertEquals(CauseSauvegarde.TROP_GROS, (erreur.exceptionOrNull() as EchecSauvegarde).raison)
    }
}
