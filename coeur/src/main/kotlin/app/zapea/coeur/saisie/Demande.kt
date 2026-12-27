package app.zapea.coeur.saisie

import java.io.IOException
import java.io.InputStream

private const val PREMIERE_MAX = 2 * 1024
private const val LIGNE_MAX = 8 * 1024
private const val TOTAL_MAX = 16 * 1024
private const val LIGNES_MAX = 64
private val METHODE = Regex("[A-Z]{1,16}")
private val CHEMIN = Regex("/[a-z./-]{0,100}")
private val NOM = Regex("[A-Za-z0-9!#$%&'*+.^_`|~-]+")
private val UNIQUES = setOf("host", "origin", "content-length", "content-type", "x-code")

/** Refus d'une requête. [etat] est le code HTTP à rendre ; rien d'autre n'est dit. */
class Refus(
    val etat: Int,
) : IOException()

class Demande(
    val methode: String,
    val chemin: String,
    private val enTetes: Map<String, String>,
) {
    /** [nom] en minuscules. */
    fun enTete(nom: String): String? = enTetes[nom]

    /** Longueur du corps ; lève [Refus] si elle est absente ou absurde. */
    fun longueur(): Long {
        val texte = enTete("content-length") ?: throw Refus(411)
        if (!texte.matches(Regex("\\d{1,12}"))) throw Refus(400)
        return texte.toLong()
    }

    /** Vrai si la page qui envoie est bien la nôtre. Un vieux téléphone peut ne rien dire de son origine. */
    fun vientDe(hote: String): Boolean {
        val origine = enTete("origin")
        return enTete("host") == hote && (origine == null || origine == "http://$hote")
    }
}

/** Lit la première ligne et les en-têtes, sans jamais dépasser les limites. */
fun lireDemande(flux: InputStream): Demande {
    val lignes = LignesDemande(flux)
    val premiere = lignes.lire(PREMIERE_MAX).split(' ')
    if (premiere.size != 3 || premiere[2] !in setOf("HTTP/1.1", "HTTP/1.0")) throw Refus(400)
    val (methode, chemin) = premiere
    if (!methode.matches(METHODE) || !chemin.matches(CHEMIN) || ".." in chemin) throw Refus(400)
    val enTetes = mutableMapOf<String, String>()
    repeat(LIGNES_MAX + 1) {
        val ligne = lignes.lire(LIGNE_MAX)
        if (ligne.isEmpty()) {
            if ("transfer-encoding" in enTetes) throw Refus(400)
            return Demande(methode, chemin, enTetes)
        }
        val nom = ligne.substringBefore(':', "")
        if (!nom.matches(NOM)) throw Refus(400)
        val cle = nom.lowercase()
        if (enTetes.put(cle, ligne.substringAfter(':').trim()) != null && cle in UNIQUES) throw Refus(400)
    }
    throw Refus(431)
}

private class LignesDemande(
    private val flux: InputStream,
) {
    private var total = 0

    fun lire(limite: Int): String {
        val ligne = StringBuilder()
        while (true) {
            val c = flux.read()
            if (c < 0) throw Refus(400)
            if (++total > TOTAL_MAX) throw Refus(431)
            if (c == '\n'.code) return ligne.removeSuffix("\r").toString()
            if (ligne.length >= limite) throw Refus(431)
            if (c < ' '.code && c != '\r'.code && c != '\t'.code) throw Refus(400)
            ligne.append(c.toChar())
        }
    }
}
