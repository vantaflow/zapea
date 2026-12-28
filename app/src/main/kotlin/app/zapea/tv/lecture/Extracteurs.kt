package app.zapea.tv.lecture

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.mkv.MatroskaExtractor

/**
 * Lecteurs de fichiers de Media3, pour un film ou un programme passé. Si le serveur n'accepte pas les sauts, ils
 * lisent tout d'une traite : aucun ne va chercher un index à la fin, et la vidéo se dit incapable d'avancer.
 * Demandés après la première réponse du serveur.
 */
@OptIn(UnstableApi::class)
internal class Extracteurs(
    private val sources: SourcesVideo,
) : ExtractorsFactory {
    private val habituels = DefaultExtractorsFactory()

    override fun createExtractors(): Array<Extractor> = createExtractors(Uri.EMPTY, emptyMap())

    override fun createExtractors(
        uri: Uri,
        responseHeaders: Map<String, List<String>>,
    ): Array<Extractor> {
        if (!sources.sansSauts) return habituels.createExtractors(uri, responseHeaders)
        val suivis = DefaultExtractorsFactory()
        suivis.setMatroskaExtractorFlags(MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES)
        val lus = suivis.createExtractors(uri, responseHeaders)
        return Array(lus.size) { DUneTraite(lus[it]) }
    }
}

@OptIn(UnstableApi::class)
private class DUneTraite(
    private val vrai: Extractor,
) : Extractor by vrai {
    private var derniere: SansTaille? = null

    override fun init(output: ExtractorOutput) = vrai.init(SansIndex(output))

    override fun sniff(input: ExtractorInput): Boolean = vrai.sniff(taire(input))

    override fun read(
        input: ExtractorInput,
        seekPosition: PositionHolder,
    ): Int = vrai.read(taire(input), seekPosition)

    /** Appelé sans cesse pendant la lecture : un seul emballage par connexion. */
    private fun taire(input: ExtractorInput): ExtractorInput =
        derniere?.takeIf { it.vraie === input } ?: SansTaille(input).also { derniere = it }

    override fun getUnderlyingImplementation(): Extractor = vrai.underlyingImplementation
}

/** Taille tue : pour connaître la durée, le lecteur irait sinon lire la fin du fichier, et n'en reviendrait pas. */
@OptIn(UnstableApi::class)
private class SansTaille(
    val vraie: ExtractorInput,
) : ExtractorInput by vraie {
    override fun getLength(): Long = C.LENGTH_UNSET.toLong()
}

/** Garde la durée, et tait l'index. */
@OptIn(UnstableApi::class)
private class SansIndex(
    private val vraie: ExtractorOutput,
) : ExtractorOutput by vraie {
    override fun seekMap(seekMap: SeekMap) = vraie.seekMap(SeekMap.Unseekable(seekMap.durationUs))
}
