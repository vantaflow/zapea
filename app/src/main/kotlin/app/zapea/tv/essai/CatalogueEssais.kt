package app.zapea.tv.essai

import android.content.Context
import android.view.SurfaceView
import androidx.annotation.StringRes
import app.zapea.coeur.essai.Cause
import app.zapea.coeur.essai.Jugement
import app.zapea.coeur.essai.Verdict
import app.zapea.coeur.essai.issueConnue
import app.zapea.coeur.essai.juger
import app.zapea.coeur.lecture.Constat
import app.zapea.coeur.lecture.TypePiste
import app.zapea.coeur.lecture.TypePiste.IMAGE
import app.zapea.coeur.lecture.TypePiste.SON
import app.zapea.coeur.lecture.TypePiste.TEXTE
import app.zapea.tv.R
import app.zapea.tv.lecture.Lecteur
import kotlinx.coroutines.delay
import java.io.Closeable
import java.io.IOException

enum class Reseau { DIRECT, VERS_HTTPS, VERS_HTTP, MAUVAIS_CERTIFICATS }

/** [consigne] nulle : l'essai se juge sans geste. */
enum class Essai(
    @param:StringRes val nom: Int,
    val fichier: String,
    val attendu: Set<TypePiste>,
    @param:StringRes val consigne: Int?,
    val reseau: Reseau = Reseau.DIRECT,
) {
    H264(R.string.essai_h264, "h264.ts", setOf(IMAGE), R.string.consigne_mire),
    HEVC(R.string.essai_hevc, "hevc.ts", setOf(IMAGE), R.string.consigne_mire),
    MPEG2(R.string.essai_mpeg2, "mpeg2.ts", setOf(IMAGE), R.string.consigne_mire),
    H264_ENTRELACE(R.string.essai_h264_entrelace, "h264-entrelace.ts", setOf(IMAGE), R.string.consigne_mire),
    MPEG2_ENTRELACE(R.string.essai_mpeg2_entrelace, "mpeg2-entrelace.ts", setOf(IMAGE), R.string.consigne_mire),
    AAC(R.string.essai_aac, "aac.ts", setOf(IMAGE, SON), R.string.consigne_bips),
    MP2(R.string.essai_mp2, "mp2.ts", setOf(IMAGE, SON), R.string.consigne_bips),
    AC3(R.string.essai_ac3, "ac3.ts", setOf(IMAGE, SON), R.string.consigne_bips),
    EAC3(R.string.essai_eac3, "eac3.ts", setOf(IMAGE, SON), R.string.consigne_bips),
    SOUS_TITRES(R.string.essai_sous_titres, "sous-titres.mkv", setOf(IMAGE, TEXTE), R.string.consigne_texte),
    VERS_HTTPS(R.string.essai_vers_https, "aac.ts", setOf(IMAGE, SON), null, Reseau.VERS_HTTPS),
    VERS_HTTP(R.string.essai_vers_http, "aac.ts", setOf(IMAGE, SON), null, Reseau.VERS_HTTP),
    CERTIFICATS(R.string.essai_certificats, "aac.ts", setOf(IMAGE, SON), null, Reseau.MAUVAIS_CERTIFICATS),
}

/** Serveurs ouverts le temps des essais : un en HTTP, un en HTTPS valable, trois en HTTPS à refuser. */
class ServeursEssai(
    contexte: Context,
) : Closeable {
    private val ressources = contexte.assets
    private val http = ServeurEssai(::video, { "https://localhost:${https.port}/essais/$it" })
    private val https: ServeurEssai =
        ServeurEssai(::video, { "http://localhost:${http.port}/essais/$it" }, tls("bon"))
    val refuses = listOf("inconnu", "nom", "expire").associateWith { ServeurEssai(::video, tls = tls(it)) }

    fun adresses(essai: Essai): List<String> =
        when (essai.reseau) {
            Reseau.DIRECT -> listOf("http://localhost:${http.port}/essais/${essai.fichier}")
            Reseau.VERS_HTTPS -> listOf("http://localhost:${http.port}/ailleurs/${essai.fichier}")
            Reseau.VERS_HTTP -> listOf("https://localhost:${https.port}/ailleurs/${essai.fichier}")
            Reseau.MAUVAIS_CERTIFICATS ->
                refuses.values.map { "https://localhost:${it.port}/essais/${essai.fichier}" }
        }

    override fun close() = (listOf(http, https) + refuses.values).forEach { it.close() }

    private fun video(nom: String): ByteArray? =
        if (Essai.entries.none { it.fichier == nom }) null else octets("essais/$nom")

    private fun octets(chemin: String): ByteArray? =
        try {
            ressources.open(chemin).use { it.readBytes() }
        } catch (_: IOException) {
            null
        }

    private fun tls(nom: String) =
        contexteTls(
            requireNotNull(octets("certificats/$nom.crt")),
            requireNotNull(octets("certificats/$nom.key")),
        )
}

private const val PAS_MS = 200L
private const val LIMITE_MS = 10_000L

/** Lit une adresse jusqu'à une issue connue, ou dix secondes. [assez] : le geste attendu a été fait. */
suspend fun observer(
    lecteur: Lecteur,
    surface: SurfaceView,
    adresse: String,
    attendu: Set<TypePiste>,
    sousTitres: (String) -> Unit = {},
    assez: (reussi: Boolean) -> Boolean,
): Constat {
    lecteur.ouvrir(adresse, surface, { lus -> sousTitres(lus.mapNotNull { it.texte }.joinToString("\n")) })
    try {
        var reste = LIMITE_MS
        while (reste > 0) {
            val constat = lecteur.constat()
            val reussi = juger(constat, attendu, null).verdict == Verdict.LU
            if (constat.issueConnue(attendu) && assez(reussi)) return constat
            delay(PAS_MS)
            reste -= PAS_MS
        }
        return lecteur.constat()
    } finally {
        lecteur.fermer()
    }
}

suspend fun essayer(
    essai: Essai,
    serveurs: ServeursEssai,
    lecteur: Lecteur,
    surface: SurfaceView,
    sousTitres: (String) -> Unit = {},
    confirme: () -> Boolean,
): Jugement {
    val demandee = essai.consigne != null
    // Sans geste, un essai réussi continue : l'utilisateur doit avoir le temps de voir ou d'entendre.
    val constats =
        serveurs.adresses(essai).map { adresse ->
            observer(lecteur, surface, adresse, essai.attendu, sousTitres) { reussi ->
                !reussi || !demandee || confirme()
            }
        }
    val jugements = constats.map { juger(it, essai.attendu, if (demandee) confirme() else null) }
    if (essai.reseau != Reseau.MAUVAIS_CERTIFICATS) return jugements.single()
    val tousRefuses = jugements.all { it.cause == Cause.CERTIFICAT }
    return if (tousRefuses) Jugement(Verdict.LU) else Jugement(Verdict.NON_LU, Cause.CERTIFICAT)
}
