package app.zapea.tv.listes

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import app.zapea.coeur.listes.CompteXtream
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Donnees
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

const val COTE_LOGO = 96
private const val COTE_MAX = 4_096
private const val CACHE_OCTETS = 8 * 1024 * 1024
private const val LOGO_MAX_OCTETS = 2_000_000L
private const val ATTENTE_ECHEC_MS = 300_000L
private const val EN_MEME_TEMPS = 3
private const val ECHECS_MAX = 2_000

/** Logos réduits, gardés en mémoire seulement : rien n'est écrit sur l'appareil. */
class Logos(
    private val donnees: Donnees,
    // Journal muet : des centaines de logos morts y cacheraient les vraies pannes.
    private val telechargement: Telechargement =
        Telechargement({ _, _ -> }, LOGO_MAX_OCTETS, Delais(connexionMs = 5_000, silenceMs = 5_000, totalMs = 10_000)),
) {
    private val images =
        object : LruCache<String, Bitmap>(CACHE_OCTETS) {
            override fun sizeOf(
                cle: String,
                image: Bitmap,
            ) = image.allocationByteCount
        }
    private val echecs = LruCache<String, Long>(ECHECS_MAX)
    private val file = Semaphore(EN_MEME_TEMPS)

    /** Nul s'il n'y a pas de logo, ou s'il ne peut pas être lu. */
    suspend fun charger(chaine: Chaine): Bitmap? {
        val adresse = donnees.details(chaine.id)?.logo ?: return null
        images.get(adresse)?.let { return it }
        val echec = echecs.get(adresse)
        if (echec != null && SystemClock.elapsedRealtime() - echec < ATTENTE_ECHEC_MS) return null
        val image = file.withPermit { images.get(adresse) ?: telecharger(chaine.liste, adresse) }
        if (image == null) echecs.put(adresse, SystemClock.elapsedRealtime()) else images.put(adresse, image)
        return image
    }

    private suspend fun telecharger(
        liste: Long,
        adresse: String,
    ): Bitmap? {
        val origine =
            when (val acces = donnees.acces(liste)) {
                is Acces.M3u -> acces.adresse
                is Acces.Xtream -> CompteXtream(acces).compte
                Acces.Fichier -> null
                null -> return null
            }
        return try {
            val octets = telechargement.lire(adresse, origine) { it.flux.readBytes() }
            withContext(Dispatchers.Default) { reduire(octets) }
        } catch (_: EchecLecture) {
            null
        }
    }
}

/** Dimensions lues d'abord : une image démesurée est refusée sans être ouverte. */
internal fun reduire(octets: ByteArray): Bitmap? {
    val reglage = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(octets, 0, octets.size, reglage)
    val cote = maxOf(reglage.outWidth, reglage.outHeight)
    if (reglage.outWidth <= 0 || reglage.outHeight <= 0 || cote > COTE_MAX) return null
    reglage.inJustDecodeBounds = false
    reglage.inSampleSize = Integer.highestOneBit(maxOf(1, cote / COTE_LOGO))
    val image = BitmapFactory.decodeByteArray(octets, 0, octets.size, reglage) ?: return null
    val echelle = COTE_LOGO.toFloat() / maxOf(image.width, image.height)
    if (echelle >= 1) return image
    val largeur = maxOf(1, (image.width * echelle).roundToInt())
    return Bitmap.createScaledBitmap(image, largeur, maxOf(1, (image.height * echelle).roundToInt()), true)
}
