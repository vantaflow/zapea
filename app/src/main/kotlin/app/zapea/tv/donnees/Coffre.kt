package app.zapea.tv.donnees

import app.zapea.coeur.secrets.Chiffre
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom

private const val OCTETS_CLE = 32
private const val ESSAIS = 3
private const val PAUSE_MS = 200L
private const val EMPREINTES = "empreintes"

/** Protège la clé de données. */
interface Enveloppe {
    fun proteger(cle: ByteArray): ByteArray

    /**
     * Nul seulement si la clé est perdue pour de bon.
     * Lève [CoffreIndisponible] dans le doute : l'appareil pourra peut-être la relire plus tard.
     */
    fun ouvrir(protegee: ByteArray): ByteArray?
}

/** Le coffre de l'appareil ne répond pas : mieux vaut refuser que perdre une clé ou garder un secret en clair. */
class CoffreIndisponible(
    cause: Throwable,
) : Exception(cause)

/** Clé de données, ouverte une seule fois puis gardée en mémoire. */
class Coffre(
    private val requetes: Requetes,
    private val enveloppe: Enveloppe,
) {
    private val verrou = Mutex()
    private var chiffre: Chiffre? = null
    private var cleOuverte: ByteArray? = null

    /** Nul si la clé manque ou ne s'ouvre pas : rien n'est effacé, un prochain essai reste possible. */
    suspend fun lire(): Chiffre? =
        verrou.withLock {
            try {
                chiffre ?: ouvrir()
            } catch (_: CoffreIndisponible) {
                null
            }
        }

    /**
     * Ne crée une clé que si l'ancienne est perdue. [ressaisie] : l'utilisateur redonne ses identifiants,
     * une clé qui ne s'ouvre toujours pas est alors abandonnée.
     */
    suspend fun ecrire(ressaisie: Boolean = false): Chiffre =
        verrou.withLock {
            try {
                chiffre ?: insister() ?: creer()
            } catch (e: CoffreIndisponible) {
                if (ressaisie) creer() else throw e
            }
        }

    /** Une panne du coffre d'Android est souvent brève. */
    private suspend fun insister(): Chiffre? {
        repeat(ESSAIS - 1) {
            try {
                return ouvrir()
            } catch (_: CoffreIndisponible) {
                delay(PAUSE_MS)
            }
        }
        return ouvrir()
    }

    private suspend fun ouvrir(): Chiffre? {
        val cle = requetes.cle()?.let(enveloppe::ouvrir) ?: return null
        return garder(cle, Chiffre(cle, empreintesDe(cle)))
    }

    private suspend fun empreintesDe(cle: ByteArray): ByteArray? {
        val texte = requetes.cleEmpreintes()?.let { Chiffre(cle).dechiffrer(EMPREINTES, it) }
        return texte?.chunked(2)?.map { it.toInt(16).toByte() }?.toByteArray()
    }

    /**
     * Prend la clé des empreintes d'une sauvegarde, si [ecrire] réussit. Personne ne calcule d'empreinte
     * pendant ce temps : la clé et les listes changent ensemble.
     */
    suspend fun adopter(
        empreintes: ByteArray,
        ecrire: suspend (LigneCoffre) -> Boolean,
    ): Boolean =
        verrou.withLock {
            val actuel = chiffre ?: ouvrir()
            val cle = checkNotNull(cleOuverte) { "clé absente" }
            val texte = empreintes.joinToString("") { "%02x".format(it) }
            val ligne = LigneCoffre(2, checkNotNull(actuel).chiffrer(EMPREINTES, texte))
            ecrire(ligne).also { if (it) garder(cle, Chiffre(cle, empreintes)) }
        }

    private fun garder(
        cle: ByteArray,
        nouveau: Chiffre,
    ): Chiffre {
        cleOuverte = cle
        chiffre = nouveau
        return nouveau
    }

    private suspend fun creer(): Chiffre {
        val cle = ByteArray(OCTETS_CLE).also(SecureRandom()::nextBytes)
        requetes.garderCle(LigneCoffre(1, enveloppe.proteger(cle)))
        return garder(cle, Chiffre(cle))
    }
}
