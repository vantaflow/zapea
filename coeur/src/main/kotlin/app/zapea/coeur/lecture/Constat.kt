package app.zapea.coeur.lecture

enum class TypePiste { IMAGE, SON, TEXTE }

/** [REFUS] : accès refusé ; [COMPLET] : trop de connexions ; [PROTEGE] : contenu protégé contre la copie. */
enum class Panne { FORMAT, PROTEGE, CERTIFICAT, RESEAU, REFUS, COMPLET, AUTRE }

data class Piste(
    val type: TypePiste,
    val codec: String,
    val lisible: Boolean = true,
    val largeur: Int = 0,
    val hauteur: Int = 0,
    val langue: String? = null,
    val nom: String? = null,
    val choisie: Boolean = false,
    val protegee: Boolean = false,
)

/** Ce que le lecteur a réellement observé. Ne contient jamais d'adresse. */
data class Constat(
    val pistes: List<Piste> = emptyList(),
    val imageAffichee: Boolean = false,
    val texteAffiche: Boolean = false,
    val positionMs: Long = 0,
    val panne: Panne? = null,
    val enLecture: Boolean = false,
    /** Temps entre l'ouverture et la première image. */
    val imageMs: Long? = null,
    /** Largeur sur hauteur de l'image, ou 0 si elle est inconnue. */
    val ratio: Float = 0f,
    /** Le serveur a fermé le flux sans erreur : normal pour un fichier, une coupure pour une chaîne. */
    val terminee: Boolean = false,
    /** 0 : inconnue, ou une chaîne en direct. */
    val dureeMs: Long = 0,
    /** Vrai si l'on peut avancer dans ce flux : le lecteur le sait, et le serveur l'accepte. */
    val deplacable: Boolean = false,
) {
    /** Quelque chose sort vraiment : une image, ou le son d'une radio. */
    val commencee: Boolean
        get() {
            val sansImage = pistes.none { it.type == TypePiste.IMAGE }
            val avecSon = pistes.any { it.type == TypePiste.SON && it.lisible }
            return imageAffichee || (enLecture && sansImage && avecSon)
        }

    /** Pourquoi une chaîne en direct ne peut pas continuer, ou nul si tout va bien. */
    val arret: Panne?
        get() {
            val images = pistes.filter { it.type == TypePiste.IMAGE }
            return when {
                panne != null -> panne
                images.isNotEmpty() && images.none { it.lisible } ->
                    if (images.all { it.protegee }) Panne.PROTEGE else Panne.FORMAT
                terminee -> Panne.RESEAU
                else -> null
            }
        }
}
