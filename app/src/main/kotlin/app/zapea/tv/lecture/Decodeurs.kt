package app.zapea.tv.lecture

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.RenderersFactory

/**
 * Seul endroit où se choisissent les décodeurs. Ceux de la box passent en premier ;
 * un décodeur logiciel ajouté aux bibliothèques prend le relais sans autre changement.
 */
@OptIn(UnstableApi::class)
fun decodeurs(contexte: Context): RenderersFactory =
    DefaultRenderersFactory(contexte)
        .setEnableDecoderFallback(true)
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
