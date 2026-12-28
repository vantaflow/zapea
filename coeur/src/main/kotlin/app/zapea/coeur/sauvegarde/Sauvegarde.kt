package app.zapea.coeur.sauvegarde

import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.JsonInvalide
import app.zapea.coeur.listes.Lignes
import app.zapea.coeur.listes.analyserJson
import app.zapea.coeur.listes.ecrireJson
import app.zapea.coeur.secrets.TypeListe
import java.io.Closeable
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipException

private const val TAMPON = 32 * 1024
private const val LIGNE_MAX = 1_000_000
private const val CLAIR_MAX = 1_000_000_000L
private const val LISTES_MAX = 500
private const val CHAINES_MAX = 200_000
private const val GUIDES_MAX = 500
private const val MARQUES_MAX = 400_000

/** Bien au-delà de ce qu'un import accepte : seul un fichier fabriqué les dépasse. */
private const val NOM_MAX = 1_000
private const val TEXTE_MAX = 70_000
private val JOURS_PERMIS = 0..3_650

/** Mêmes règles à l'écriture et à la lecture : ce qui s'écrit se relit toujours. */
private class Regles {
    private var lignes = 0L
    private var octets = 0L
    private var listes = 0
    private var guides = 0
    private var marques = 0
    private var chaines = 0
    private var enFichier = false
    private var empreintes = false
    private var code = false
    private var verrou = false

    var finie = false
        private set

    fun compter(taille: Int) {
        lignes++
        octets += taille
        if (taille > LIGNE_MAX || octets > CLAIR_MAX) trop()
    }

    fun suivre(element: Element?) {
        if (finie || (lignes == 1L) != (element is Element.Debut)) refuser()
        when (element) {
            is Element.CleEmpreintes -> empreintes = if (empreintes) refuser() else true
            is Element.Code -> code = if (code) refuser() else true
            is Element.Liste -> {
                borner(NOM_MAX, element.nom)
                element.fichier?.guides?.forEach { borner(TEXTE_MAX, it) }
                if (++listes > LISTES_MAX) trop()
                chaines = 0
                enFichier = element.type == TypeListe.FICHIER
            }
            is Element.Chaine -> {
                if (!enFichier) refuser()
                verifier(element)
                if (++chaines > CHAINES_MAX) trop()
            }
            is Element.Choix -> {
                if (listes == 0) refuser()
                if (++marques > MARQUES_MAX) trop()
                borner(TEXTE_MAX, element.marque.trace.cle, element.marque.trace.empreinte)
                verrou = verrou || element.marque.genre == Genre.VERROU
            }
            is Element.Guide -> {
                borner(TEXTE_MAX, element.adresse)
                if (++guides > GUIDES_MAX) trop()
            }
            is Element.Fin -> {
                // Un verrou sans code ne protégerait plus rien.
                if (element.lignes != lignes || !empreintes || (verrou && !code)) refuser()
                finie = true
            }
            is Element.Debut, is Element.Reglage, null -> Unit
        }
    }

    private fun verifier(chaine: Element.Chaine) {
        borner(NOM_MAX, chaine.nom, chaine.groupe)
        borner(TEXTE_MAX, chaine.cle, chaine.empreinte, chaine.tvg, chaine.adresse, chaine.logo)
        val relecture = chaine.relecture ?: return
        borner(TEXTE_MAX, relecture.mode, relecture.source)
        if (relecture.jours !in JOURS_PERMIS) refuser()
    }

    private fun borner(
        maximum: Int,
        vararg textes: String?,
    ) {
        if (textes.any { it != null && it.length > maximum }) trop()
    }

    fun fin() = Element.Fin(lignes + 1)

    private fun trop(): Nothing = throw EchecSauvegarde(CauseSauvegarde.TROP_GROS)
}

/** Un petit fichier peut se décompresser sans fin, sur une seule ligne. */
private class Borne(
    flux: InputStream,
    private var reste: Long,
) : FilterInputStream(flux) {
    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        val lus = super.read(b, off, len)
        reste -= maxOf(lus, 0)
        if (reste < 0) throw EchecSauvegarde(CauseSauvegarde.TROP_GROS)
        return lus
    }
}

/**
 * Écrit au fil de l'eau, déjà chiffré. Fermer sans [terminer] laisse un fichier refusé à la lecture.
 * [avancer] est appelé pendant le calcul de la clé : y lever une erreur l'arrête. [sortie] reste à fermer.
 */
class EcrivainSauvegarde(
    motDePasse: String,
    sortie: OutputStream,
    iterations: Int = ITERATIONS,
    avancer: () -> Unit = {},
) : Closeable {
    private val compresseur = Deflater()
    private val regles = Regles()
    private val scelle: SortieScellee
    private val flux: DeflaterOutputStream

    init {
        require(motDePasse.length >= MOT_DE_PASSE_MIN)
        val enTete = EnTete.neuf(iterations, SecureRandom()::nextBytes)
        scelle = SortieScellee(sortie, enTete.cle(motDePasse, avancer), enTete.octets)
        flux = DeflaterOutputStream(scelle, compresseur, TAMPON)
        sortie.write(enTete.octets)
    }

    fun ecrire(element: Element) {
        val ligne = ecrireJson(element.enChamps()).toByteArray()
        regles.compter(ligne.size)
        regles.suivre(element)
        flux.write(ligne)
        flux.write('\n'.code)
    }

    fun terminer() {
        ecrire(regles.fin())
        flux.finish()
        scelle.terminer()
    }

    override fun close() = compresseur.end()
}

/**
 * Chaque élément rendu est authentique, mais la sauvegarde n'est complète qu'une fois la suite finie :
 * rien ne doit devenir définitif avant. [entree] reste à fermer.
 */
class LecteurSauvegarde(
    private val motDePasse: String,
    private val entree: InputStream,
    private val avancer: () -> Unit = {},
) : Closeable {
    private val decompresseur = Inflater()

    /** À parcourir une seule fois. */
    fun elements(): Sequence<Element> =
        sequence {
            val enTete = EnTete.lire(entree)
            val scelle = EntreeScellee(entree, enTete.cle(motDePasse, avancer), enTete.octets)
            val clair = Borne(InflaterInputStream(scelle, decompresseur, TAMPON), CLAIR_MAX)
            val lignes = Lignes(clair, LIGNE_MAX + 1)
            val regles = Regles()
            while (true) {
                val ligne = suivante(lignes) ?: break
                // Même une suite de lignes inconnues doit pouvoir s'arrêter.
                avancer()
                regles.compter(ligne.toByteArray().size)
                val element = elementDepuis(objet(ligne))
                regles.suivre(element)
                if (element != null) yield(element)
            }
            // Rien ne doit rester derrière la fin annoncée.
            if (!regles.finie || decompresseur.remaining > 0 || scelle.read() >= 0) refuser()
        }

    private fun suivante(lignes: Lignes): String? {
        val ligne =
            try {
                lignes.lire()
            } catch (_: ZipException) {
                refuser()
            } catch (_: EOFException) {
                refuser()
            }
        if (lignes.tropLongue) throw EchecSauvegarde(CauseSauvegarde.TROP_GROS)
        return ligne
    }

    @Suppress("UNCHECKED_CAST")
    private fun objet(ligne: String): Map<String, Any?> =
        try {
            analyserJson(ligne) as? Map<String, Any?> ?: refuser()
        } catch (_: JsonInvalide) {
            refuser()
        }

    override fun close() = decompresseur.end()
}
