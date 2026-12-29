package app.zapea.tv.lecture

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Piste
import app.zapea.coeur.lecture.TypePiste
import app.zapea.coeur.lecture.panneLecture
import app.zapea.coeur.lecture.tamponFilm
import app.zapea.coeur.listes.PROTOCOLES
import app.zapea.coeur.listes.certificatRefuse
import kotlinx.coroutines.CompletableDeferred
import kotlin.concurrent.thread

@OptIn(UnstableApi::class)
class LecteurMedia3(
    private val contexte: Context,
    /** Le journal de l'application retire lui-même toute adresse. */
    private val noter: (String, Throwable) -> Unit,
    private val fabrique: RenderersFactory = decodeurs(contexte),
) : Lecteur {
    private var moteur: ExoPlayer? = null
    private var sources: SourcesVideo? = null
    private var constat = Constat()
    private var ouvertA = 0L

    /** Finie quand la dernière connexion fermée est vraiment coupée. */
    private var coupure = CompletableDeferred(Unit)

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
        departMs: Long,
        origine: String?,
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
        val reseau = SourcesVideo(adresse, fichier = depuisLeDebut, origineListe = origine)
        sources = reseau
        val fabriqueMoteur = ExoPlayer.Builder(contexte, fabrique)
        // Le direct garde les réglages de Media3 : rien à aller chercher à la fin, ni des minutes d'avance à garder.
        val fabriqueSources =
            if (depuisLeDebut) {
                fabriqueMoteur.setLoadControl(avanceBornee())
                DefaultMediaSourceFactory(reseau, Extracteurs(reseau))
            } else {
                DefaultMediaSourceFactory(reseau)
            }
        val depart = departMs.takeIf { depuisLeDebut }
        val ecoute = Ecoute(adresse, reseau, sousTitres, changement, depart)
        lancer(MediaItem.fromUri(adresse), depart, surface, fabriqueMoteur, fabriqueSources, ecoute)
    }

    override fun suivre(
        video: VideoEcrite,
        depuis: Long,
        surface: SurfaceView,
        sousTitres: (List<SousTitre>) -> Unit,
        changement: (Constat) -> Unit,
    ) {
        fermer()
        constat = Constat()
        ouvertA = SystemClock.elapsedRealtime()
        val fabriqueMoteur = ExoPlayer.Builder(contexte, fabrique)
        val fabriqueSources = DefaultMediaSourceFactory(SourcesEcrites(video, depuis))
        val ecoute = Ecoute(ADRESSE_ECRITE, null, sousTitres, changement, null)
        lancer(MediaItem.fromUri(ADRESSE_ECRITE), null, surface, fabriqueMoteur, fabriqueSources, ecoute)
    }

    /** [departMs] nul : du direct, sans endroit où commencer. */
    private fun lancer(
        video: MediaItem,
        departMs: Long?,
        surface: SurfaceView,
        fabriqueMoteur: ExoPlayer.Builder,
        fabriqueSources: DefaultMediaSourceFactory,
        ecoute: Ecoute,
    ) {
        fabriqueSources.setLoadErrorHandlingPolicy(SansNouvelEssai())
        val nouveau =
            fabriqueMoteur
                .setMediaSourceFactory(fabriqueSources)
                // La musique d'une autre application s'arrête, comme pour toute vidéo.
                .setAudioAttributes(SON_DE_VIDEO, true)
                // Aucune mesure de lecture transmise au système.
                .setUsePlatformDiagnostics(false)
                .build()
        moteur = nouveau
        nouveau.addListener(ecoute)
        nouveau.setVideoSurfaceView(surface)
        nouveau.playWhenReady = true
        try {
            if (departMs == null) nouveau.setMediaItem(video) else nouveau.setMediaItem(video, departMs)
            nouveau.prepare()
        } catch (_: IllegalStateException) {
            // Genre de vidéo que le lecteur ne connaît pas, par exemple DASH.
            ecoute.observer(Constat(panne = Panne.FORMAT))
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

    override fun constat(): Constat {
        val moteur = moteur ?: return constat
        // Un flux sans durée connue en annonce une négative.
        val duree = maxOf(0, moteur.duration)
        val deplacable = moteur.isCurrentMediaItemSeekable
        return constat.copy(positionMs = moteur.currentPosition, dureeMs = duree, deplacable = deplacable)
    }

    override fun fermer() {
        // Avant le moteur, qui attendrait la réponse d'un serveur lent.
        sources?.let(::couper)
        sources = null
        moteur?.release()
        moteur = null
    }

    /** Couper une connexion est un accès au réseau : jamais sur le fil principal. */
    private fun couper(ouvertes: SourcesVideo) {
        val finie = CompletableDeferred<Unit>()
        coupure = finie
        thread(name = "fermer-video") {
            try {
                ouvertes.fermer()
            } finally {
                finie.complete(Unit)
            }
        }
    }

    override suspend fun attendreCoupure() = coupure.await()

    private inner class Ecoute(
        private val adresse: String,
        /** Nul pour ce qui est déjà écrit. */
        private val reseau: SourcesVideo?,
        private val sousTitres: (List<SousTitre>) -> Unit,
        private val changement: (Constat) -> Unit,
        /** Nul pour une chaîne en direct. */
        private val departMs: Long?,
    ) : Player.Listener {
        private var enHls = false

        /** Une liste HLS sans « .m3u8 » est d'abord lue comme un fichier. Rouverte une fois sous son vrai genre. */
        private fun relireEnHls(erreur: PlaybackException): Boolean {
            val inconnu = erreur.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
            val moteur = moteur
            if (!inconnu || reseau?.listeHls != true || enHls || moteur == null) return false
            enHls = true
            val video = MediaItem.Builder().setUri(adresse).setMimeType(MimeTypes.APPLICATION_M3U8)
            if (departMs == null) moteur.setMediaItem(video.build()) else moteur.setMediaItem(video.build(), departMs)
            moteur.prepare()
            return true
        }

        fun observer(nouveau: Constat) {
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
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && departMs == null) {
                // Simple retard sur le direct : on y revient, ce n'est pas une panne.
                moteur?.seekToDefaultPosition()
                moteur?.prepare()
                return
            }
            if (relireEnHls(error)) return
            val http = error.reponseHttp()
            observer(constat.copy(panne = error.panne(http)))
            noter("Lecture : ${error.errorCodeName}${http?.let { " $it" }.orEmpty()}", error)
        }
    }
}

/** Mémoire d'avance d'un film, d'après celle que cette box accorde à l'application. */
@OptIn(UnstableApi::class)
private fun avanceBornee(): LoadControl {
    val accordee = Runtime.getRuntime().maxMemory()
    return DefaultLoadControl.Builder().setTargetBufferBytes(tamponFilm(accordee)).build()
}

/** Une demande par ouverture : [Zappeur] compte les essais et ferme l'ancienne connexion avant chacun. */
@OptIn(UnstableApi::class)
private class SansNouvelEssai : DefaultLoadErrorHandlingPolicy(0) {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long = C.TIME_UNSET
}

private val SON_DE_VIDEO =
    AudioAttributes
        .Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

private val GENRES =
    mapOf(
        TypePiste.IMAGE to C.TRACK_TYPE_VIDEO,
        TypePiste.SON to C.TRACK_TYPE_AUDIO,
        TypePiste.TEXTE to C.TRACK_TYPE_TEXT,
    )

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
