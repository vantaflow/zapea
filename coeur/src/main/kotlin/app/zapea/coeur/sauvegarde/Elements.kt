package app.zapea.coeur.sauvegarde

import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Marque
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.Relecture
import app.zapea.coeur.secrets.TypeListe
import app.zapea.coeur.secrets.enHexa
import app.zapea.coeur.secrets.octetsHexa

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

    /**
     * Film ou série favori de la dernière liste écrite. [verrous] : ceux de toutes les catégories où il a été vu ;
     * vide, on ne sait rien et il se fermera dès qu'un code existe. [affiche] est une adresse.
     */
    class FilmFavori(
        val cle: String,
        val empreinte: String,
        val nom: String,
        val conteneur: String,
        val adulte: Boolean,
        val verrous: List<String>,
        val affiche: String?,
        val annee: String?,
        val note: String?,
        val quand: Long,
    ) : Element()

    /** Où en est un film ou un épisode de la dernière liste écrite. [titre] : clé du film, ou de la série. */
    class Position(
        val cle: String,
        val empreinte: String,
        val titre: String,
        val nom: String,
        val conteneur: String,
        val adulte: Boolean,
        val verrous: List<String>,
        val affiche: String?,
        val saison: Int?,
        val episode: Int?,
        val positionMs: Long,
        val dureeMs: Long,
        val vu: Boolean,
        val quand: Long,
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
        is Element.CleEmpreintes -> mapOf("g" to "empreintes", "cle" to cle.enHexa())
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
        is Element.FilmFavori -> champsDeFavori(this)
        is Element.Position -> champsDePosition(this)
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

private fun champsDeFavori(favori: Element.FilmFavori): Map<String, Any?> =
    mapOf(
        "g" to "film-favori",
        "cle" to favori.cle,
        "empreinte" to favori.empreinte,
        "nom" to favori.nom,
        "conteneur" to favori.conteneur,
        "adulte" to favori.adulte,
        "verrous" to favori.verrous,
        "affiche" to favori.affiche,
        "annee" to favori.annee,
        "note" to favori.note,
        "quand" to favori.quand,
    )

private fun champsDePosition(position: Element.Position): Map<String, Any?> =
    mapOf(
        "g" to "position",
        "cle" to position.cle,
        "empreinte" to position.empreinte,
        "titre" to position.titre,
        "nom" to position.nom,
        "conteneur" to position.conteneur,
        "adulte" to position.adulte,
        "verrous" to position.verrous,
        "affiche" to position.affiche,
        "saison" to position.saison,
        "episode" to position.episode,
        "position" to position.positionMs,
        "duree" to position.dureeMs,
        "vu" to position.vu,
        "quand" to position.quand,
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
        "film-favori" -> favori(lu)
        "position" -> position(lu)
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

private fun favori(lu: Champs) =
    Element.FilmFavori(
        cle = lu.texte("cle"),
        empreinte = lu.texte("empreinte"),
        nom = lu.texte("nom"),
        conteneur = lu.texte("conteneur"),
        adulte = lu.booleen("adulte"),
        verrous = lu.textes("verrous"),
        affiche = lu.texteOuNul("affiche"),
        annee = lu.texteOuNul("annee"),
        note = lu.texteOuNul("note"),
        quand = lu.entier("quand"),
    )

private fun position(lu: Champs) =
    Element.Position(
        cle = lu.texte("cle"),
        empreinte = lu.texte("empreinte"),
        titre = lu.texte("titre"),
        nom = lu.texte("nom"),
        conteneur = lu.texte("conteneur"),
        adulte = lu.booleen("adulte"),
        verrous = lu.textes("verrous"),
        affiche = lu.texteOuNul("affiche"),
        saison = lu.petitOuNul("saison"),
        episode = lu.petitOuNul("episode"),
        positionMs = lu.entier("position"),
        dureeMs = lu.entier("duree"),
        vu = lu.booleen("vu"),
        quand = lu.entier("quand"),
    )

private fun octets(hexa: String): ByteArray {
    if (hexa.length != 2 * CLE_OCTETS || hexa.any { it !in "0123456789abcdef" }) refuser()
    return hexa.octetsHexa()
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
