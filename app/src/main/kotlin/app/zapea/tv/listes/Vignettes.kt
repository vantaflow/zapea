package app.zapea.tv.listes

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import app.zapea.coeur.listes.EchecLecture
import app.zapea.tv.donnees.Donnees
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val COTE_MAX = 4_096
private const val IMAGE_MAX_OCTETS = 2_000_000L
private const val ATTENTE_ECHEC_MS = 300_000L
private const val EN_MEME_TEMPS = 3
private const val ECHECS_MAX = 2_000

/** Plus grande qu'une affiche ordinaire : elle peut demander des dizaines de mégaoctets à elle seule. */
private const val GRANDE_IMAGE = 2_000_000L
private val uneGrandeALaFois = Any()

/** Journal muet : des centaines d'images mortes y cacheraient les vraies pannes. */
internal fun telechargementImages() =
    Telechargement({ _, _ -> }, IMAGE_MAX_OCTETS, Delais(connexionMs = 5_000, silenceMs = 5_000, totalMs = 10_000))

/** Images réduites, gardées en mémoire seulement : rien n'est écrit sur l'appareil. */
internal class Vignettes(
    private val donnees: Donnees,
    private val telechargement: Telechargement,
    cacheOctets: Int,
    private val reduire: (ByteArray) -> Bitmap?,
) {
    private val images =
        object : LruCache<String, Bitmap>(cacheOctets) {
            override fun sizeOf(
                cle: String,
                image: Bitmap,
            ) = image.allocationByteCount
        }
    private val echecs = LruCache<String, Long>(ECHECS_MAX)
    private val file = Semaphore(EN_MEME_TEMPS)

    /** Sans rien demander. */
    fun gardee(adresse: String): Bitmap? = images.get(adresse)

    /** Nul si l'image ne peut pas être lue. */
    suspend fun charger(
        liste: Long,
        adresse: String,
    ): Bitmap? {
        images.get(adresse)?.let { return it }
        val echec = echecs.get(adresse)
        if (echec != null && SystemClock.elapsedRealtime() - echec < ATTENTE_ECHEC_MS) return null
        val image = file.withPermit { images.get(adresse) ?: telecharger(liste, adresse) }
        if (image == null) echecs.put(adresse, SystemClock.elapsedRealtime()) else images.put(adresse, image)
        return image
    }

    private suspend fun telecharger(
        liste: Long,
        adresse: String,
    ): Bitmap? {
        // Identifiants illisibles : sans connaître l'origine, rien n'est demandé.
        if (donnees.acces(liste) == null) return null
        val origine = donnees.origine(liste)
        return try {
            val octets = telechargement.lire(adresse, origine) { it.flux.readBytes() }
            withContext(Dispatchers.Default) { reduire(octets) }
        } catch (_: EchecLecture) {
            null
        }
    }
}

/** Dimensions lues d'abord : une image démesurée est refusée sans être ouverte. [cote] : le plus grand, réduit. */
internal fun reduire(
    octets: ByteArray,
    cote: Int,
    couleurs: Bitmap.Config,
    ouvrir: (BitmapFactory.Options) -> Bitmap? = { BitmapFactory.decodeByteArray(octets, 0, octets.size, it) },
): Bitmap? {
    val reglage = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(octets, 0, octets.size, reglage)
    val lu = maxOf(reglage.outWidth, reglage.outHeight)
    if (reglage.outWidth <= 0 || reglage.outHeight <= 0 || lu > COTE_MAX) return null
    reglage.inJustDecodeBounds = false
    reglage.inPreferredConfig = couleurs
    reglage.inSampleSize = Integer.highestOneBit(maxOf(1, lu / cote))
    val grande = reglage.outWidth.toLong() * reglage.outHeight > GRANDE_IMAGE
    val image = (if (grande) synchronized(uneGrandeALaFois) { ouvrir(reglage) } else ouvrir(reglage)) ?: return null
    val echelle = cote.toFloat() / maxOf(image.width, image.height)
    if (echelle >= 1) return image
    val largeur = maxOf(1, (image.width * echelle).roundToInt())
    return Bitmap.createScaledBitmap(image, largeur, maxOf(1, (image.height * echelle).roundToInt()), true)
}
