package app.zapea.tv.donnees

import app.zapea.coeur.secrets.Chiffre
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom

private const val OCTETS_CLE = 32

/** Protège la clé de données. [ouvrir] rend nul, sans exception, quand la clé ne peut pas être lue. */
interface Enveloppe {
    fun proteger(cle: ByteArray): ByteArray

    fun ouvrir(protegee: ByteArray): ByteArray?
}

/** L'appareil ne sait pas protéger une clé : mieux vaut refuser que garder un secret en clair. */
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

    /** Nul si la clé manque ou ne s'ouvre pas : rien n'est effacé, un prochain essai reste possible. */
    suspend fun lire(): Chiffre? = verrou.withLock { chiffre ?: ouvrir() }

    /** Une clé encore bonne n'est jamais remplacée. */
    suspend fun ecrire(): Chiffre = verrou.withLock { chiffre ?: ouvrir() ?: creer() }

    private suspend fun ouvrir(): Chiffre? {
        val cle = requetes.cle()?.let(enveloppe::ouvrir) ?: return null
        return Chiffre(cle).also { chiffre = it }
    }

    private suspend fun creer(): Chiffre {
        val cle = ByteArray(OCTETS_CLE).also(SecureRandom()::nextBytes)
        requetes.garderCle(LigneCoffre(1, enveloppe.proteger(cle)))
        return Chiffre(cle).also { chiffre = it }
    }
}
