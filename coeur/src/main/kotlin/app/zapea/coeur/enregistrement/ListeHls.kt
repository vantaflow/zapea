package app.zapea.coeur.enregistrement

import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.Lignes
import app.zapea.coeur.listes.ouvrirFlux
import app.zapea.coeur.secrets.octetsHexa
import java.io.InputStream

private const val LISTE_MAX = 1_000_000L
private const val LIGNE_MAX = 8 * 1024
private const val MORCEAUX_MAX = 5_000
private const val VARIANTES_MAX = 100
private const val VECTEUR = 16

/** Au-delà, un numéro de morceau ne peut être qu'une erreur. */
private const val NUMERO_MAX = Long.MAX_VALUE / 2
private const val DUREE_DEFAUT_MS = 6_000L
private const val DUREE_MAX_S = 3_600L

/** Un nom ne se cherche qu'à son début : une longue ligne sans « = » se relirait sinon à chaque lettre. */
private val ATTRIBUT = Regex("(?<![A-Z0-9-])([A-Z0-9-]+)=(?:\"([^\"]*)\"|([^\",]*))")
private val HEXA = Regex("0[xX][0-9a-fA-F]{1,${2 * VECTEUR}}")

sealed interface ListeHls

/** Liste maîtresse : seule compte la variante au plus grand débit. */
class ListeVariantes(
    val lien: String,
) : ListeHls

/** Morceaux numérotés à la suite depuis [premier]. [dureeMs] : celle qu'annonce la liste pour un morceau. */
class ListeMorceaux(
    val premier: Long,
    val morceaux: List<MorceauHls>,
    val dureeMs: Long,
    val finie: Boolean,
) : ListeHls {
    /** Numéro qui viendra après le dernier. */
    val suivant: Long get() = premier + morceaux.size
}

/** [rupture] : il ne continue pas le précédent. [absent] : annoncé, mais jamais fourni. Liens tels qu'écrits. */
class MorceauHls(
    val lien: String,
    val cle: CleHls? = null,
    val rupture: Boolean = false,
    val absent: Boolean = false,
)

/** [vecteur] nul : c'est le numéro du morceau. */
class CleHls(
    val lien: String,
    val vecteur: ByteArray?,
)

/** Lit une liste HLS. Lève [RefusEnregistrement] si son contenu ne s'enregistre pas ou dépasse les bornes. */
fun lireListeHls(flux: InputStream): ListeHls {
    val lecture = LectureHls()
    try {
        val lignes = Lignes(ouvrirFlux(flux, LISTE_MAX), LIGNE_MAX)
        if (lignes.lire()?.startsWith("#EXTM3U") != true) refuser(CauseFin.FORMAT)
        while (true) {
            val ligne = lignes.lire() ?: break
            if (lignes.tropLongue) refuser(CauseFin.FORMAT)
            if (ligne.isNotBlank()) lecture.passer(ligne.trim())
        }
    } catch (e: EchecLecture) {
        if (e.raison == CauseEchec.TROP_GROS) refuser(CauseFin.FORMAT)
        throw e
    }
    return lecture.finir()
}

private class Variante(
    val lien: String,
    val debit: Long,
    val groupeSon: String?,
)

private class LectureHls {
    private val variantes = mutableListOf<Variante>()
    private val morceaux = mutableListOf<MorceauHls>()

    /** Vrai si toutes les pistes de ce groupe ont leur propre adresse. */
    private val sonsSepares = mutableMapOf<String, Boolean>()
    private var variante: Map<String, String>? = null
    private var premier = 0L
    private var dureeMs = DUREE_DEFAUT_MS
    private var finie = false
    private var cle: CleHls? = null
    private var rupture = false
    private var absent = false

    fun passer(ligne: String) {
        if (!ligne.startsWith("#")) return adresse(ligne)
        val valeur = ligne.substringAfter(':', "")
        when (ligne.substringBefore(':')) {
            "#EXT-X-STREAM-INF" -> variante = attributs(valeur)
            "#EXT-X-MEDIA" -> piste(attributs(valeur))
            // Elle annonce les clés des morceaux : la contrôler évite de commencer pour rien.
            "#EXT-X-SESSION-KEY" -> lireCle(attributs(valeur))
            "#EXT-X-KEY" -> cle = lireCle(attributs(valeur))
            "#EXT-X-MEDIA-SEQUENCE" -> premier = numero(valeur)
            "#EXT-X-TARGETDURATION" -> dureeMs = duree(valeur)
            "#EXT-X-DISCONTINUITY" -> rupture = true
            "#EXT-X-GAP" -> absent = true
            "#EXT-X-MAP" -> refuser(CauseFin.FMP4)
            "#EXT-X-BYTERANGE" -> refuser(CauseFin.FORMAT)
            "#EXT-X-ENDLIST" -> finie = true
        }
    }

    fun finir(): ListeHls {
        val choisie = variantes.maxByOrNull { it.debit }
        if (choisie == null) return ListeMorceaux(premier, morceaux, dureeMs, finie)
        if (sonsSepares[choisie.groupeSon] == true) refuser(CauseFin.SON_SEPARE)
        return ListeVariantes(choisie.lien)
    }

    private fun adresse(lien: String) {
        val annonce = variante
        if (annonce != null) {
            if (variantes.size == VARIANTES_MAX) refuser(CauseFin.FORMAT)
            variantes += Variante(lien, annonce["BANDWIDTH"]?.toLongOrNull() ?: 0, annonce["AUDIO"])
            variante = null
        } else {
            if (morceaux.size == MORCEAUX_MAX) refuser(CauseFin.FORMAT)
            morceaux += MorceauHls(lien, cle, rupture, absent)
            rupture = false
            absent = false
        }
    }

    private fun piste(attributs: Map<String, String>) {
        if (attributs["TYPE"] != "AUDIO") return
        val groupe = attributs["GROUP-ID"] ?: return
        sonsSepares[groupe] = sonsSepares[groupe] != false && "URI" in attributs
    }

    private fun lireCle(attributs: Map<String, String>): CleHls? {
        val methode = attributs["METHOD"]
        if (methode == "NONE") return null
        val connue = methode == "AES-128" && (attributs["KEYFORMAT"] ?: "identity") == "identity"
        if (!connue) refuser(CauseFin.PROTEGE)
        return CleHls(attributs["URI"] ?: refuser(CauseFin.FORMAT), attributs["IV"]?.let(::vecteur))
    }

    private fun vecteur(texte: String): ByteArray {
        if (!HEXA.matches(texte)) refuser(CauseFin.FORMAT)
        return texte.drop(2).padStart(2 * VECTEUR, '0').octetsHexa()
    }

    private fun numero(texte: String): Long =
        texte.trim().toLongOrNull()?.takeIf { it in 0..NUMERO_MAX } ?: refuser(CauseFin.FORMAT)

    private fun duree(texte: String): Long {
        val secondes = texte.trim().substringBefore('.').toLongOrNull() ?: return DUREE_DEFAUT_MS
        return secondes.coerceIn(0, DUREE_MAX_S) * 1_000
    }

    private fun attributs(texte: String): Map<String, String> =
        ATTRIBUT.findAll(texte).associate { it.groupValues[1] to it.groupValues[2].ifEmpty { it.groupValues[3] } }
}
