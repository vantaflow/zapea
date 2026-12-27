package app.zapea.coeur.secrets

enum class TypeListe { M3U, XTREAM, FICHIER }

/** Ce qu'il faut pour lire une liste. Chiffré dès qu'il quitte la mémoire, et jamais affiché en entier. */
sealed class Acces(
    val type: TypeListe,
) {
    class M3u(
        val adresse: String,
    ) : Acces(TypeListe.M3U)

    class Xtream(
        val serveur: String,
        val utilisateur: String,
        val motDePasse: String,
    ) : Acces(TypeListe.XTREAM)

    /** Liste lue dans un fichier : aucune adresse pour la recharger. */
    object Fichier : Acces(TypeListe.FICHIER)

    final override fun toString(): String = "Acces($type)"

    fun enTexte(): String =
        when (this) {
            is M3u -> listOf(type.name, adresse)
            is Xtream -> listOf(type.name, serveur, utilisateur, motDePasse)
            Fichier -> listOf(type.name)
        }.joinToString(SEPARATEUR)

    companion object {
        private const val SEPARATEUR = "\u0000"

        fun depuis(texte: String): Acces? {
            val champs = texte.split(SEPARATEUR)
            return when {
                champs[0] == TypeListe.M3U.name && champs.size == 2 -> M3u(champs[1])
                champs[0] == TypeListe.XTREAM.name && champs.size == 4 -> Xtream(champs[1], champs[2], champs[3])
                champs == listOf(TypeListe.FICHIER.name) -> Fichier
                else -> null
            }
        }
    }
}

/**
 * Chaîne lue dans une liste. [cle] la reconnaît d'un import à l'autre ;
 * [repere] est son adresse sans identifiants, [adresse] est nulle pour un compte Xtream.
 */
class ChaineImportee(
    val nom: String,
    val groupe: String,
    val cle: String,
    val repere: String? = null,
    val adresse: String? = null,
    val numero: Int? = null,
    val logo: String? = null,
    /** Identifiant de la chaîne dans les guides. */
    val tvg: String = "",
    val relecture: Relecture? = null,
) {
    override fun toString(): String = "ChaineImportee($nom)"
}

/** Façon de revoir les programmes passés ; [jours] à 0 : durée inconnue. [source] est un modèle d'adresse. */
class Relecture(
    val mode: String,
    val jours: Int,
    val source: String? = null,
) {
    override fun toString(): String = "Relecture($mode, $jours)"
}
