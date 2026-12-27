package app.zapea.tv.lecture

import android.content.Context
import android.os.SystemClock
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.zapea.coeur.essai.Constat
import app.zapea.coeur.essai.Panne
import app.zapea.coeur.essai.Piste
import app.zapea.coeur.essai.TypePiste
import app.zapea.coeur.listes.certificatRefuse
import app.zapea.tv.Zapea

@OptIn(UnstableApi::class)
class LecteurMedia3(
    private val contexte: Context,
    private val noter: (String, Throwable) -> Unit = contexte.notes(),
    private val fabrique: RenderersFactory = decodeurs(contexte),
) : Lecteur {
    private var moteur: ExoPlayer? = null
    private var constat = Constat()
    private var ouvertA = 0L

    init {
        // Le journal de Media3 peut contenir des adresses.
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
    }

    override fun ouvrir(
        adresse: String,
        surface: SurfaceView,
        sousTitres: (String) -> Unit,
        changement: (Constat) -> Unit,
    ) {
        fermer()
        constat = Constat()
        ouvertA = SystemClock.elapsedRealtime()
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
        val nouveau =
            ExoPlayer
                .Builder(contexte, fabrique)
                .setMediaSourceFactory(DefaultMediaSourceFactory(http))
                // Aucune mesure de lecture transmise au système.
                .setUsePlatformDiagnostics(false)
                .build()
        moteur = nouveau
        nouveau.addListener(Ecoute(sousTitres, changement))
        nouveau.setVideoSurfaceView(surface)
        nouveau.playWhenReady = true
        try {
            nouveau.setMediaItem(MediaItem.fromUri(adresse))
            nouveau.prepare()
        } catch (_: IllegalStateException) {
            // Genre d'adresse que le lecteur ne connaît pas, par exemple RTSP ou DASH.
            constat = Constat(panne = Panne.FORMAT)
            changement(constat)
        }
    }

    override fun constat(): Constat = constat.copy(positionMs = moteur?.currentPosition ?: 0)

    override fun fermer() {
        moteur?.release()
        moteur = null
    }

    private inner class Ecoute(
        private val sousTitres: (String) -> Unit,
        private val changement: (Constat) -> Unit,
    ) : Player.Listener {
        private fun observer(nouveau: Constat) {
            constat = nouveau
            changement(nouveau)
        }

        override fun onTracksChanged(tracks: Tracks) {
            observer(constat.copy(pistes = tracks.groups.mapNotNull { it.piste() }))
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            observer(constat.copy(enLecture = isPlaying))
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            val hauteur = videoSize.height
            if (hauteur > 0) observer(constat.copy(ratio = videoSize.width * videoSize.pixelWidthHeightRatio / hauteur))
        }

        override fun onRenderedFirstFrame() {
            observer(constat.copy(imageAffichee = true, imageMs = SystemClock.elapsedRealtime() - ouvertA))
        }

        override fun onCues(cueGroup: CueGroup) {
            val texte = cueGroup.cues.mapNotNull { it.text }.joinToString("\n")
            sousTitres(texte)
            if (texte.isNotEmpty()) observer(constat.copy(texteAffiche = true))
        }

        override fun onPlayerError(error: PlaybackException) {
            observer(constat.copy(panne = error.panne()))
            noter("Lecture : ${error.errorCodeName}", error)
        }
    }
}

/** Le journal de l'application retire lui-même toute adresse. */
private fun Context.notes(): (String, Throwable) -> Unit {
    val journal = (applicationContext as? Zapea)?.journal
    return { quoi, erreur -> journal?.noter(quoi, erreur) }
}

@OptIn(UnstableApi::class)
private fun Tracks.Group.piste(): Piste? {
    val type =
        when (type) {
            C.TRACK_TYPE_VIDEO -> TypePiste.IMAGE
            C.TRACK_TYPE_AUDIO -> TypePiste.SON
            C.TRACK_TYPE_TEXT -> TypePiste.TEXTE
            else -> return null
        }
    val format = getTrackFormat(0)
    val codec = format.sampleMimeType.orEmpty().substringAfter('/')
    // Au-dessus des capacités annoncées, un appareil lit souvent quand même : seule la lecture réelle tranche.
    val lisible = isSupported(true)
    return Piste(type, codec, lisible, maxOf(format.width, 0), maxOf(format.height, 0))
}

private fun PlaybackException.panne(): Panne =
    when {
        certificatRefuse(this) -> Panne.CERTIFICAT
        errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED until ERREURS_FORMAT.first -> Panne.RESEAU
        errorCode in ERREURS_FORMAT -> Panne.FORMAT
        else -> Panne.AUTRE
    }

/** Conteneur illisible (3000) et décodeur (4000), avant le son (5000). */
private val ERREURS_FORMAT = 3_000 until 5_000
