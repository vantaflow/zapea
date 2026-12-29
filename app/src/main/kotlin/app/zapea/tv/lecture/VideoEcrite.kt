package app.zapea.tv.lecture

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import app.zapea.coeur.listes.Trace
import app.zapea.tv.donnees.Chaine
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

/** Ne mène nulle part. Sa fin dit seulement au moteur vidéo d'attendre du MPEG-TS. */
internal const val ADRESSE_ECRITE = "enregistrement:///video.ts"

/**
 * Vidéo lue dans ce qui est déjà écrit, même si l'écriture continue. Une position compte les octets depuis le tout
 * premier, et ne change jamais. Une « couture » est l'endroit où le flux ne continue pas ce qui précède : le lecteur
 * s'y arrête, puis repart juste après.
 */
interface VideoEcrite {
    /**
     * Attend au moins un octet. Négatif : fin, ou première couture après [depart], là où la lecture a commencé.
     * S'interrompt avec le fil qui l'appelle.
     */
    fun lire(
        depart: Long,
        position: Long,
        tampon: ByteArray,
        debut: Int,
        longueur: Int,
    ): Int

    /** Où reprendre pour voir le direct : quelques secondes avant la fin, jamais avant la dernière couture. */
    fun direct(): Long

    /** Couture qui suit [depart], d'où repartir. Nulle : plus rien ne viendra. */
    fun suiteDe(depart: Long): Long?
}

/** Chaîne en train d'être enregistrée. L'enregistreur a sa connexion : elle ne se regarde que par [video]. */
class EnCours(
    val id: Long,
    private val liste: Long,
    private val trace: Trace,
    /** Vrai tant que la connexion est perdue et que l'enregistreur essaie de la retrouver. */
    val coupee: StateFlow<Boolean>,
    /** Prête au premier octet écrit. Nulle : refusé avant. */
    val video: Deferred<VideoEcrite?>,
) {
    /** Vrai aussi si une mise à jour de la liste a renommé la chaîne, ou changé son adresse. */
    fun concerne(chaine: Chaine): Boolean {
        val memeAdresse = trace.empreinte.isNotEmpty() && trace.empreinte == chaine.empreinte
        return liste == chaine.liste && (trace.cle == chaine.cle || memeAdresse)
    }
}

/** Donne au moteur vidéo ce qui s'écrit à partir de [depart], comme une chaîne : sans taille, et sans connexion. */
@OptIn(UnstableApi::class)
internal class SourcesEcrites(
    private val video: VideoEcrite,
    private val depart: Long,
) : DataSource.Factory {
    override fun createDataSource(): DataSource = SourceEcrite(video, depart)
}

@OptIn(UnstableApi::class)
private class SourceEcrite(
    private val video: VideoEcrite,
    private val depart: Long,
) : BaseDataSource(false) {
    private var demande: DataSpec? = null
    private var position = 0L
    private var reste = C.LENGTH_UNSET.toLong()

    override fun open(demande: DataSpec): Long {
        transferInitializing(demande)
        position = depart + demande.position
        reste = demande.length
        this.demande = demande
        transferStarted(demande)
        return reste
    }

    /** Attend la suite tant que l'écriture continue. L'arrêt du lecteur interrompt cette attente. */
    override fun read(
        tampon: ByteArray,
        debut: Int,
        longueur: Int,
    ): Int {
        if (longueur == 0) return 0
        if (reste == 0L) return C.RESULT_END_OF_INPUT
        val borne = if (reste < 0) longueur else minOf(longueur.toLong(), reste).toInt()
        val lus = video.lire(depart, position, tampon, debut, borne)
        if (lus < 0) return C.RESULT_END_OF_INPUT
        position += lus
        if (reste > 0) reste -= lus
        bytesTransferred(lus)
        return lus
    }

    override fun getUri(): Uri? = demande?.uri

    override fun close() {
        if (demande == null) return
        demande = null
        transferEnded()
    }
}
