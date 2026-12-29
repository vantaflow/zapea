package app.zapea.coeur.sauvegarde

import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.JsonInvalide
import app.zapea.coeur.listes.Lignes
import app.zapea.coeur.listes.Marque
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.listes.analyserJson
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.Relecture
import app.zapea.coeur.secrets.TypeListe
import app.zapea.coeur.secrets.octetsHexa
import java.io.Closeable
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipException

/*
 * Lecture d'une sauvegarde par la version 0.2.0, copiée de l'étiquette « apk-3 » : seuls les noms ont changé, et une
 * ligne qui arrête l'essai si un élément qu'elle ne connaît pas lui parvenait. À ne jamais corriger : c'est ce que font
 * les télés restées à cette version. En-tête, chiffrement et lecture du JSON, inchangés depuis, sont partagés.
 */
private const val TAMPON = 32 * 1024
private const val LIGNE_MAX = 1_000_000
private const val CLAIR_MAX = 1_000_000_000L
private const val LISTES_MAX = 500
private const val CHAINES_MAX = 200_000
private const val GUIDES_MAX = 500
private const val MARQUES_MAX = 400_000
private const val CLE_OCTETS = 32

/** Bien au-delà de ce qu'un import accepte : seul un fichier fabriqué les dépasse. */
private const val NOM_MAX = 1_000
private const val TEXTE_MAX = 70_000
private val JOURS_PERMIS = 0..3_650

/** Mêmes règles à l'écriture et à la lecture : ce qui s'écrit se relit toujours. */
private class Regles020 {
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
            else -> throw AssertionError("élément inconnu de la version 0.2.0")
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
private class Borne020(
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
 * Chaque élément rendu est authentique, mais la sauvegarde n'est complète qu'une fois la suite finie :
 * rien ne doit devenir définitif avant. [entree] reste à fermer.
 */
class Lecture020(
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
            val clair = Borne020(InflaterInputStream(scelle, decompresseur, TAMPON), CLAIR_MAX)
            val lignes = Lignes(clair, LIGNE_MAX + 1)
            val regles = Regles020()
            while (true) {
                val ligne = suivante(lignes) ?: break
                // Même une suite de lignes inconnues doit pouvoir s'arrêter.
                avancer()
                regles.compter(ligne.toByteArray().size)
                val element = elementDepuis020(objet(ligne))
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

/** Nul : ligne ou genre de marque inconnu de cette version, à ignorer. Refuse un champ absent ou du mauvais type. */
internal fun elementDepuis020(champs: Map<String, Any?>): Element? {
    val lu = Champs020(champs)
    return when (lu.texte("g")) {
        "debut" -> Element.Debut(lu.entier("quand"))
        "empreintes" -> Element.CleEmpreintes(octets(lu.texte("cle")))
        "reglage" -> Element.Reglage(lu.texte("cle"), lu.texte("valeur"))
        "code" -> Element.Code(lu.texte("empreinte"))
        "liste" -> liste(lu)
        "chaine" -> chaine(lu)
        "marque" -> choix(lu)
        "guide" -> Element.Guide(lu.texte("adresse"))
        "fin" -> Element.Fin(lu.entier("lignes"))
        else -> null
    }
}

private fun liste(lu: Champs020): Element.Liste {
    val type = TypeListe.entries.firstOrNull { it.name == lu.texte("type") } ?: refuser()
    val acces = lu.texteOuNul("acces")?.let { Acces.depuis(it) ?: refuser() }
    if (acces != null && acces.type != type) refuser()
    val fichier =
        if (type == TypeListe.FICHIER) {
            DepuisFichier(
                guides = lu.textes("guides"),
                fuseau = lu.texteOuNul("fuseau"),
                importee = lu.entierOuNul("importee"),
                ignorees = lu.petit("ignorees"),
            )
        } else {
            null
        }
    return Element.Liste(lu.texte("nom"), type, acces, lu.booleen("active"), fichier)
}

private fun chaine(lu: Champs020) =
    Element.Chaine(
        nom = lu.texte("nom"),
        groupe = lu.texte("groupe"),
        cle = lu.texte("cle"),
        empreinte = lu.texte("empreinte"),
        adresse = lu.texteOuNul("adresse"),
        numero = lu.petitOuNul("numero"),
        logo = lu.texteOuNul("logo"),
        tvg = lu.texteOuNul("tvg").orEmpty(),
        relecture = lu.texteOuNul("mode")?.let { Relecture(it, lu.petit("jours"), lu.texteOuNul("source")) },
    )

private fun choix(lu: Champs020): Element.Choix? {
    val trace = Trace(lu.texte("cle"), lu.texte("empreinte"))
    val nom = lu.texte("genre")
    return Genre.entries.firstOrNull { it.name == nom }?.let { Element.Choix(Marque(it, trace)) }
}

private fun octets(hexa: String): ByteArray {
    if (hexa.length != 2 * CLE_OCTETS || hexa.any { it !in "0123456789abcdef" }) refuser()
    return hexa.octetsHexa()
}

private class Champs020(
    private val champs: Map<String, Any?>,
) {
    fun texte(nom: String): String = texteOuNul(nom) ?: refuser()

    fun texteOuNul(nom: String): String? = champs[nom]?.let { it as? String ?: refuser() }

    fun entier(nom: String): Long = entierOuNul(nom) ?: refuser()

    fun entierOuNul(nom: String): Long? = champs[nom]?.let { it as? Long ?: refuser() }

    fun petit(nom: String): Int = petitOuNul(nom) ?: refuser()

    fun petitOuNul(nom: String): Int? =
        entierOuNul(nom)?.let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else refuser() }

    fun booleen(nom: String): Boolean = champs[nom] as? Boolean ?: refuser()

    fun textes(nom: String): List<String> {
        val liste = champs[nom] as? List<*> ?: refuser()
        return liste.map { it as? String ?: refuser() }
    }
}
