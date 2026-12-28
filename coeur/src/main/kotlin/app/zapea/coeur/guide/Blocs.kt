package app.zapea.coeur.guide

import java.io.ByteArrayOutputStream
import java.io.InputStream

const val BLOC_MAX = 256 * 1024
private const val TAMPON = 64 * 1024
private const val BALISE_MAX = 12
private const val CHAINE = "channel"
private const val PROGRAMME = "programme"

internal class Bloc(
    val programme: Boolean,
    val octets: ByteArray,
)

/**
 * Découpe un guide en blocs `<channel>` et `<programme>` de taille bornée. Tout le reste est sauté : un DOCTYPE
 * et ses entités n'atteignent donc jamais l'analyseur. Un bloc jamais fermé n'emporte pas les suivants.
 */
internal class Blocs(
    private val flux: InputStream,
) {
    private val tampon = ByteArray(TAMPON)
    private var position = 0
    private var fin = 0
    private val bloc = ByteArrayOutputStream()
    private val balise = StringBuilder()

    /** Élément en cours, ou nul en dehors. */
    private var ouvert: String? = null
    private var dansNom = false
    private var dansOuverture = false
    private var fermeture = false
    private var precedent = 0

    /** Blocs jamais fermés, ou trop longs. */
    var perdus = 0
        private set

    /** La fin normale du guide a été rencontrée. */
    var complet = false
        private set

    /** Au moins une balise de guide a été vue. */
    var reconnu = false
        private set

    /** Première balise du fichier, qui dit son codage. */
    var prologue = ""
        private set

    /** Nul à la fin. */
    fun suivant(): Bloc? {
        while (true) {
            val c = octet()
            if (c < 0) {
                if (ouvert != null) perdre()
                return null
            }
            if (avancer(c)) return rendre()
        }
    }

    /** Vrai quand le bloc en cours vient de se fermer. */
    private fun avancer(c: Int): Boolean {
        if (dansNom && !continueLeNom(c)) {
            dansNom = false
            reconnaitre(balise.toString())
        }
        if (c == '<'.code) {
            dansNom = true
            balise.setLength(0)
        } else if (dansNom && balise.length < BALISE_MAX) {
            balise.append(c.toChar())
        }
        if (ouvert != null) {
            bloc.write(c)
            if (bloc.size() > BLOC_MAX) perdre()
        }
        val seule = dansOuverture && precedent == '/'.code
        val finie = c == '>'.code && ouvert != null && (fermeture || seule)
        if (c == '>'.code) dansOuverture = false
        precedent = c
        return finie
    }

    private fun continueLeNom(c: Int): Boolean {
        val lettre = c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c == '-'.code
        return lettre || (balise.isEmpty() && (c == '/'.code || c == '!'.code || c == '?'.code))
    }

    private fun reconnaitre(nom: String) {
        when (nom) {
            CHAINE, PROGRAMME -> {
                if (ouvert != null) perdre()
                reconnu = true
                ouvert = nom
                dansOuverture = true
                bloc.write("<$nom".toByteArray())
            }
            "/$CHAINE", "/$PROGRAMME" -> fermeture = ouvert != null && nom.drop(1) == ouvert
            "tv" -> reconnu = true
            "/tv" -> complet = true
            "?xml" -> if (prologue.isEmpty()) prologue = jusquA(">")
            "!--" -> if (ouvert == null) jusquA("-->")
        }
    }

    /** Saute jusqu'à [marque], dans la limite d'un bloc : un commentaire jamais fermé ne mange pas le guide. */
    private fun jusquA(marque: String): String {
        val lu = StringBuilder()
        while (lu.length < BLOC_MAX && !lu.endsWith(marque)) {
            val c = octet()
            if (c < 0) break
            lu.append(c.toChar())
        }
        return lu.toString()
    }

    private fun perdre() {
        perdus++
        vider()
    }

    private fun rendre(): Bloc {
        val rendu = Bloc(ouvert == PROGRAMME, bloc.toByteArray())
        vider()
        return rendu
    }

    private fun vider() {
        ouvert = null
        fermeture = false
        dansOuverture = false
        bloc.reset()
    }

    private fun octet(): Int {
        if (position == fin) {
            fin = maxOf(0, flux.read(tampon, 0, TAMPON))
            position = 0
            if (fin == 0) return -1
        }
        return tampon[position++].toInt() and 0xff
    }
}
