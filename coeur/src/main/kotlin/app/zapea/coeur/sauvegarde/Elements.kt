package app.zapea.coeur.sauvegarde

import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Marque
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.Relecture
import app.zapea.coeur.secrets.TypeListe

private const val CLE_OCTETS = 32

/** Une ligne de la sauvegarde. Aucun de ces objets ne montre son contenu en texte. */
sealed class Element {
    final override fun toString(): String = "Element"

    class Debut(
        val quand: Long,
    ) : Element()

    /** Sans elle, les favoris et les verrous ne retrouveraient pas leurs chaînes sur un autre appareil. */
    class CleEmpreintes(
        val cle: ByteArray,
    ) : Element()

    class Reglage(
        val cle: String,
        val valeur: String,
    ) : Element()

    class Code(
        val empreinte: String,
    ) : Element()

    /** [acces] nul : identifiants devenus illisibles, à ressaisir. [fichier] : seulement pour une liste par fichier. */
    class Liste(
        val nom: String,
        val type: TypeListe,
        val acces: Acces?,
        val active: Boolean,
        val fichier: DepuisFichier? = null,
    ) : Element()

    /** Chaîne de la dernière liste écrite, qui vient d'un fichier. */
    class Chaine(
        val nom: String,
        val groupe: String,
        val cle: String,
        val empreinte: String,
        val adresse: String?,
        val numero: Int? = null,
        val logo: String? = null,
        val tvg: String = "",
        val relecture: Relecture? = null,
    ) : Element()

    /** Choix fait sur la dernière liste écrite. */
    class Choix(
        val marque: Marque,
    ) : Element()

    class Guide(
        val adresse: String,
    ) : Element()

    class Fin(
        val lignes: Long,
    ) : Element()
}

/** Ce qu'une liste par fichier ne pourra pas retrouver seule. */
class DepuisFichier(
    val guides: List<String>,
    val fuseau: String?,
    val importee: Long?,
    val ignorees: Int,
)

internal fun Element.enChamps(): Map<String, Any?> =
    when (this) {
        is Element.Debut -> mapOf("g" to "debut", "quand" to quand)
        is Element.CleEmpreintes -> mapOf("g" to "empreintes", "cle" to cle.joinToString("") { "%02x".format(it) })
        is Element.Reglage -> mapOf("g" to "reglage", "cle" to cle, "valeur" to valeur)
        is Element.Code -> mapOf("g" to "code", "empreinte" to empreinte)
        is Element.Liste -> champsDeListe(this)
        is Element.Chaine -> champsDeChaine(this)
        is Element.Choix ->
            mapOf(
                "g" to "marque",
                "genre" to marque.genre.name,
                "cle" to marque.trace.cle,
                "empreinte" to marque.trace.empreinte,
            )
        is Element.Guide -> mapOf("g" to "guide", "adresse" to adresse)
        is Element.Fin -> mapOf("g" to "fin", "lignes" to lignes)
    }

private fun champsDeListe(liste: Element.Liste): Map<String, Any?> =
    mapOf(
        "g" to "liste",
        "nom" to liste.nom,
        "type" to liste.type.name,
        "acces" to liste.acces?.enTexte(),
        "active" to liste.active,
        "guides" to liste.fichier?.guides,
        "fuseau" to liste.fichier?.fuseau,
        "importee" to liste.fichier?.importee,
        "ignorees" to liste.fichier?.ignorees,
    )

private fun champsDeChaine(chaine: Element.Chaine): Map<String, Any?> =
    mapOf(
        "g" to "chaine",
        "nom" to chaine.nom,
        "groupe" to chaine.groupe,
        "cle" to chaine.cle,
        "empreinte" to chaine.empreinte,
        "adresse" to chaine.adresse,
        "numero" to chaine.numero,
        "logo" to chaine.logo,
        "tvg" to chaine.tvg,
        "mode" to chaine.relecture?.mode,
        "jours" to chaine.relecture?.jours,
        "source" to chaine.relecture?.source,
    )

/** Nul : ligne ou genre de marque inconnu de cette version, à ignorer. Refuse un champ absent ou du mauvais type. */
internal fun elementDepuis(champs: Map<String, Any?>): Element? {
    val lu = Champs(champs)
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

private fun liste(lu: Champs): Element.Liste {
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

private fun chaine(lu: Champs) =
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

private fun choix(lu: Champs): Element.Choix? {
    val trace = Trace(lu.texte("cle"), lu.texte("empreinte"))
    val nom = lu.texte("genre")
    return Genre.entries.firstOrNull { it.name == nom }?.let { Element.Choix(Marque(it, trace)) }
}

private fun octets(hexa: String): ByteArray {
    if (hexa.length != 2 * CLE_OCTETS || hexa.any { it !in "0123456789abcdef" }) refuser()
    return ByteArray(CLE_OCTETS) { hexa.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

internal fun refuser(): Nothing = throw EchecSauvegarde(CauseSauvegarde.REFUSE)

private class Champs(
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
