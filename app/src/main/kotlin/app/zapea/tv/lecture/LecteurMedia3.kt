package app.zapea.tv.lecture

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import app.zapea.coeur.essai.Constat
import app.zapea.coeur.essai.Panne
import app.zapea.coeur.essai.Piste
import app.zapea.coeur.essai.TypePiste
import app.zapea.coeur.lecture.panneLecture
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
        sousTitres: (List<SousTitre>) -> Unit,
        changement: (Constat) -> Unit,
        depuisLeDebut: Boolean,
    ) {
        fermer()
        constat = Constat()
        ouvertA = SystemClock.elapsedRealtime()
        if (Uri.parse(adresse).scheme?.lowercase() !in PROTOCOLES) {
            // RTSP, UDP et autres : rien ne sert d'essayer.
            constat = Constat(panne = Panne.FORMAT)
            changement(constat)
            return
        }
        val sources = DefaultMediaSourceFactory(SourcesVideo(adresse)).setLoadErrorHandlingPolicy(SansNouvelEssai())
        val nouveau =
            ExoPlayer
                .Builder(contexte, fabrique)
                .setMediaSourceFactory(sources)
                // Aucune mesure de lecture transmise au système.
                .setUsePlatformDiagnostics(false)
                .build()
        moteur = nouveau
        nouveau.addListener(Ecoute(sousTitres, changement, depuisLeDebut))
        nouveau.setVideoSurfaceView(surface)
        nouveau.playWhenReady = true
        try {
            val video = MediaItem.fromUri(adresse)
            if (depuisLeDebut) nouveau.setMediaItem(video, 0) else nouveau.setMediaItem(video)
            nouveau.prepare()
        } catch (_: IllegalStateException) {
            // Genre de vidéo que le lecteur ne connaît pas, par exemple DASH.
            constat = Constat(panne = Panne.FORMAT)
            changement(constat)
        }
    }

    override fun pause(oui: Boolean) {
        moteur?.playWhenReady = !oui
    }

    override fun allerA(positionMs: Long): Boolean {
        val moteur = moteur?.takeIf { it.isCurrentMediaItemSeekable } ?: return false
        moteur.seekTo(positionMs)
        return true
    }

    override fun choisir(
        type: TypePiste,
        rang: Int?,
    ) {
        val moteur = moteur ?: return
        val groupe = rang?.let { groupes(moteur.currentTracks, type).getOrNull(it) ?: return }
        val genre = GENRES.getValue(type)
        val choix =
            moteur.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(genre, groupe == null)
                .clearOverridesOfType(genre)
        if (groupe != null) choix.addOverride(TrackSelectionOverride(groupe.mediaTrackGroup, 0))
        moteur.trackSelectionParameters = choix.build()
    }

    override fun constat(): Constat = constat.copy(positionMs = moteur?.currentPosition ?: 0)

    override fun fermer() {
        moteur?.release()
        moteur = null
    }

    private inner class Ecoute(
        private val sousTitres: (List<SousTitre>) -> Unit,
        private val changement: (Constat) -> Unit,
        private val relecture: Boolean,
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

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) observer(constat.copy(terminee = true))
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            val hauteur = videoSize.height
            if (hauteur > 0) observer(constat.copy(ratio = videoSize.width * videoSize.pixelWidthHeightRatio / hauteur))
        }

        override fun onRenderedFirstFrame() {
            observer(constat.copy(imageAffichee = true, imageMs = SystemClock.elapsedRealtime() - ouvertA))
        }

        override fun onCues(cueGroup: CueGroup) {
            val lus = cueGroup.cues.map { it.enSousTitre() }
            sousTitres(lus)
            if (lus.any { it.image != null || !it.texte.isNullOrBlank() }) observer(constat.copy(texteAffiche = true))
        }

        override fun onPlayerError(error: PlaybackException) {
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && !relecture) {
                // Simple retard sur le direct : on y revient, ce n'est pas une panne.
                moteur?.seekToDefaultPosition()
                moteur?.prepare()
                return
            }
            val http = error.reponseHttp()
            observer(constat.copy(panne = error.panne(http)))
            noter("Lecture : ${error.errorCodeName}${http?.let { " $it" }.orEmpty()}", error)
        }
    }
}

/** Une demande par ouverture : [Zappeur] compte les essais et ferme l'ancienne connexion avant chacun. */
@OptIn(UnstableApi::class)
private class SansNouvelEssai : DefaultLoadErrorHandlingPolicy(0) {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long = C.TIME_UNSET
}

private val GENRES =
    mapOf(
        TypePiste.IMAGE to C.TRACK_TYPE_VIDEO,
        TypePiste.SON to C.TRACK_TYPE_AUDIO,
        TypePiste.TEXTE to C.TRACK_TYPE_TEXT,
    )

/** Le journal de l'application retire lui-même toute adresse. */
private fun Context.notes(): (String, Throwable) -> Unit {
    val journal = (applicationContext as? Zapea)?.journal
    return { quoi, erreur -> journal?.noter(quoi, erreur) }
}

/** Même ordre que les pistes du constat. */
private fun groupes(
    pistes: Tracks,
    type: TypePiste,
): List<Tracks.Group> = pistes.groups.filter { it.piste()?.type == type }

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
    val langue = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }
    // Media3 annonce souvent des sous-titres américains sans savoir s'il y en a.
    if (format.sampleMimeType == MimeTypes.APPLICATION_CEA608 && langue == null && format.label == null) return null
    return Piste(
        type = type,
        codec = codec,
        lisible = lisible,
        largeur = maxOf(format.width, 0),
        hauteur = maxOf(format.height, 0),
        langue = langue,
        nom = format.label,
        choisie = isSelected,
        protegee = format.drmInitData != null,
    )
}

@OptIn(UnstableApi::class)
private fun Cue.enSousTitre(): SousTitre {
    val dessin = bitmap ?: return SousTitre(texte = text?.toString())
    val large = if (size == Cue.DIMEN_UNSET) 1f else size
    val haute = if (bitmapHeight == Cue.DIMEN_UNSET) large * dessin.height / dessin.width else bitmapHeight

    fun debut(
        place: Float,
        ancre: Int,
        taille: Float,
    ): Float {
        val part =
            when (ancre) {
                Cue.ANCHOR_TYPE_END -> 1f
                Cue.ANCHOR_TYPE_MIDDLE -> 0.5f
                else -> 0f
            }
        return if (place == Cue.DIMEN_UNSET) (1 - taille) / 2 else place - part * taille
    }
    return SousTitre(
        image = dessin,
        gauche = debut(position, positionAnchor, large).enPart(),
        haut = debut(line, lineAnchor, haute).enPart(),
        largeur = large.enPart(),
        hauteur = haute.enPart(),
    )
}

/** Une chaîne peut annoncer n'importe quoi, et une taille absurde fermerait l'application. */
private fun Float.enPart(): Float = if (this in 0f..1f) this else 0f

@OptIn(UnstableApi::class)
private fun PlaybackException.reponseHttp(): Int? =
    generateSequence<Throwable>(this) { it.cause }
        .take(16)
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()
        ?.responseCode

private fun PlaybackException.panne(http: Int?): Panne =
    if (certificatRefuse(this)) Panne.CERTIFICAT else panneLecture(errorCode, http)
