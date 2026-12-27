package app.zapea.tv.donnees

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.Key
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

private const val MAGASIN = "AndroidKeyStore"
private const val VERSION: Byte = 1
private const val NONCE = 12
private const val DEBUT = 1 + NONCE
private const val BITS_SCEAU = 128

/** Clé maîtresse gardée par Android, impossible à extraire de l'appareil. */
class EnveloppeKeystore(
    private val alias: String = "zapea-donnees",
) : Enveloppe {
    override fun proteger(cle: ByteArray): ByteArray =
        try {
            envelopper(maitresse() ?: creer(), cle)
        } catch (_: Exception) {
            // Appelé seulement quand l'ancienne clé est abandonnée : refaire la clé maîtresse ne perd rien.
            try {
                envelopper(creer(), cle)
            } catch (e: Exception) {
                throw CoffreIndisponible(e)
            }
        }

    override fun ouvrir(protegee: ByteArray): ByteArray? {
        if (protegee.size <= DEBUT || protegee[0] != VERSION) return null
        return try {
            val moteur = Cipher.getInstance(TRANSFORMATION)
            val nonce = GCMParameterSpec(BITS_SCEAU, protegee, 1, NONCE)
            moteur.init(Cipher.DECRYPT_MODE, maitresse() ?: return null, nonce)
            moteur.doFinal(protegee, DEBUT, protegee.size - DEBUT)
        } catch (_: AEADBadTagException) {
            // Autre clé, ou enveloppe abîmée : perdue.
            null
        } catch (_: KeyPermanentlyInvalidatedException) {
            null
        } catch (e: Exception) {
            // Les autres erreurs changent d'un Android à l'autre et peuvent être passagères.
            throw CoffreIndisponible(e)
        }
    }

    private fun envelopper(
        maitresse: Key,
        cle: ByteArray,
    ): ByteArray {
        val moteur = Cipher.getInstance(TRANSFORMATION)
        moteur.init(Cipher.ENCRYPT_MODE, maitresse)
        // Le Keystore choisit lui-même le nonce.
        return byteArrayOf(VERSION) + moteur.iv + moteur.doFinal(cle)
    }

    private fun maitresse(): Key? = KeyStore.getInstance(MAGASIN).apply { load(null) }.getKey(alias, null)

    private fun creer(): Key {
        val usages = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val reglage =
            KeyGenParameterSpec
                .Builder(alias, usages)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        val generateur = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, MAGASIN)
        generateur.init(reglage)
        return generateur.generateKey()
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
