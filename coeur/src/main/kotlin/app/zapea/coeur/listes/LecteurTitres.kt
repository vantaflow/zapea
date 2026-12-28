package app.zapea.coeur.listes

import java.io.InputStream

private const val CONTENEUR_COURANT = "mp4"

/** Au-delà, l'entrée est fabriquée. La raccourcir ferait perdre un verrou : elle est ignorée. */
private const val CATEGORIES_MAX = 100

/** Plafond de tous les textes gardés à la fois : une seule adresse peut compter des milliers de caractères. */
internal const val CARACTERES_MAX = 16_000_000L
private val CONTENEUR = Regex("[a-z0-9]{1,5}")
private val ANNEE = Regex("[12]\\d{3}")
private val NOTE = Regex("\\d{1,2}(?:[.,]\\d{1,6})?")
private val VRAI = setOf("1", "true")

enum class Sorte { FILM, SERIE }

/**
 * Film ou série lu dans un catalogue. [categories] : identifiants du fournisseur ; [groupe] : liste M3U seulement.
 * [adresse] est nulle pour un compte Xtream.
 */
class TitreImporte(
    val cle: String,
    val nom: String,
    val conteneur: String = "",
    val adulte: Boolean = false,
    val categories: List<String> = emptyList(),
    val affiche: String? = null,
    val annee: String? = null,
    val note: String? = null,
    val groupe: String = "",
    val sorte: Sorte = Sorte.FILM,
    val repere: String? = null,
    val adresse: String? = null,
    val episode: NomEpisode? = null,
) {
    /** Caractères à garder. */
    internal val taille: Int
        get() {
            val textes = listOf(cle, nom, groupe, affiche, repere, adresse) + categories
            return textes.sumOf { it?.length ?: 0 }
        }

    override fun toString(): String = "TitreImporte($cle)"
}

/** Ce qui entrera dans une adresse de lecture : quelques lettres ou chiffres, sinon le conteneur le plus courant. */
fun conteneurDe(texte: String?): String =
    texte?.trim()?.lowercase()?.takeIf { it.matches(CONTENEUR) } ?: CONTENEUR_COURANT

/** Lit au fil de l'eau les titres d'une [categorie] d'un compte Xtream. */
class LecteurTitres(
    private val flux: InputStream,
    private val sorte: Sorte,
    private val categorie: String,
) {
    private var lus = 0
    private var caracteres = 0L
    private val clesLues = mutableSetOf<String>()

    /** Entrées abîmées, sans identifiant, ou rangées dans trop de catégories. */
    var ignores = 0
        private set

    /** Titres déjà lus dans cette réponse : le verrou de chacun relirait tous les autres. */
    var doublons = 0
        private set

    /** Titres d'autres catégories : certains fournisseurs ignorent la demande et envoient tout. */
    var etrangers = 0
        private set

    /** Lève [EchecLecture] si la réponse n'est pas une liste de titres de cette catégorie. */
    fun titres(): Sequence<TitreImporte> =
        sequence {
            var premier = true
            for (objet in objetsJson(flux)) {
                if (premier && objet != null) verifierCompte(objet)
                premier = false
                val categories = objet?.let(::categoriesDe).orEmpty()
                val demesuree = categories.size > CATEGORIES_MAX
                if (!demesuree && categories.isNotEmpty() && categorie !in categories) {
                    etrangers++
                    continue
                }
                val titre = objet?.takeIf { !demesuree }?.let { titre(it, categories) }
                if (titre == null) {
                    ignores++
                } else if (!clesLues.add(titre.cle)) {
                    doublons++
                } else {
                    lus++
                    caracteres += titre.taille
                    if (caracteres > CARACTERES_MAX) throw EchecLecture(CauseEchec.TROP_GROS)
                    yield(titre)
                }
            }
            verifierFin()
        }

    private fun verifierFin() {
        if (ignores > lus || (lus == 0 && etrangers > 0)) throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
        if (lus == 0) throw EchecLecture(CauseEchec.VIDE)
    }

    private fun categoriesDe(objet: Map<String, Any?>): List<String> {
        val autres = (objet["category_ids"] as? List<*>).orEmpty().mapNotNull { it?.enTexte() }
        return (listOfNotNull(objet.texte("category_id")) + autres).filter { it.matches(IDENTIFIANT) }.distinct()
    }

    private fun titre(
        objet: Map<String, Any?>,
        categories: List<String>,
    ): TitreImporte? {
        val film = sorte == Sorte.FILM
        val numero = objet.texte(if (film) "stream_id" else "series_id")
        val id = numero?.takeIf { it.matches(IDENTIFIANT) } ?: return null
        val nom = nettoyerNom(objet.texte("name").orEmpty()).ifEmpty { return null }
        return TitreImporte(
            cle = if (film) "f:$id" else "s:$id",
            nom = nom,
            conteneur = if (film) conteneurDe(objet.texte("container_extension")) else "",
            // Les fournisseurs ne marquent pas les séries : ce qu'ils y écriraient ne voudrait rien dire.
            adulte = film && objet.texte("is_adult")?.lowercase() in VRAI,
            categories = categories.ifEmpty { listOf(categorie) },
            affiche = objet.texte(if (film) "stream_icon" else "cover")?.takeIf(::estUneImage),
            annee = anneeDe(objet.texte("releaseDate")),
            note = objet.texte("rating")?.takeIf(::estUneNote),
            sorte = sorte,
        )
    }
}

/** Un compte refusé répond par son état, au lieu de ce qui est demandé. */
internal fun verifierCompte(objet: Map<*, *>) {
    if ("auth" !in objet) return
    if (objet.estInactif()) throw EchecLecture(CauseEchec.EXPIRE)
    if (objet.estRefuse()) throw EchecLecture(CauseEchec.REFUSE)
}

/** Les quatre chiffres du début d'une date. */
internal fun anneeDe(date: String?): String? = date?.take(4)?.takeIf { it.matches(ANNEE) }

/** « 0 » veut dire que personne n'a noté. */
internal fun estUneNote(texte: String) = texte.matches(NOTE) && texte.any { it in '1'..'9' }
