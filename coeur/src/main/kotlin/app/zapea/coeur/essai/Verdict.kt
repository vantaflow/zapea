package app.zapea.coeur.essai

enum class TypePiste { IMAGE, SON, TEXTE }

/** [REFUS] : accès refusé ; [COMPLET] : trop de connexions ; [PROTEGE] : contenu protégé contre la copie. */
enum class Panne { FORMAT, PROTEGE, CERTIFICAT, RESEAU, REFUS, COMPLET, AUTRE }

enum class Verdict { LU, A_REVOIR, NON_LU, PAS_DE_REPONSE }

enum class Cause {
    NON_PRIS_EN_CHARGE,
    PISTE_ABSENTE,
    PAS_D_IMAGE,
    PAS_DE_TEXTE,
    FIGE,
    CERTIFICAT,
    RESEAU,
    AUTRE,
}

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

private val NOMS_CODECS =
    mapOf(
        "avc" to "H.264",
        "hevc" to "HEVC",
        "mpeg2" to "MPEG-2",
        "mp4a-latm" to "AAC",
        "mpeg-L2" to "MP2",
        "mpeg" to "MP3",
        "ac3" to "AC-3",
        "eac3" to "E-AC-3",
    )

/** Nom courant d'un format, tel qu'on le lit sur une boîte ou un site. */
fun nomCodec(codec: String): String = NOMS_CODECS[codec] ?: codec

data class Jugement(
    val verdict: Verdict,
    val cause: Cause? = null,
)

private const val AVANCE_MINIMALE_MS = 1_000L

/**
 * Un lecteur peut continuer sans erreur alors que le son ou l'image manque :
 * chaque piste attendue doit donc être trouvée, prise en charge et réellement sortie.
 * [attendu] vide : toutes les pistes trouvées comptent. [confirme] nul : aucun geste demandé.
 */
fun juger(
    constat: Constat,
    attendu: Set<TypePiste>,
    confirme: Boolean?,
): Jugement {
    val cause = causeEchec(constat, attendu)
    return when {
        cause == Cause.RESEAU -> Jugement(Verdict.PAS_DE_REPONSE, cause)
        cause != null -> Jugement(Verdict.NON_LU, cause)
        confirme == false -> Jugement(Verdict.A_REVOIR)
        else -> Jugement(Verdict.LU)
    }
}

/** Vrai quand attendre plus longtemps ne changera plus la mesure. */
fun Constat.issueConnue(attendu: Set<TypePiste>): Boolean =
    panne != null || pistes.any { !it.lisible && it.type.compte(attendu) } || causeEchec(this, attendu) == null

private fun TypePiste.compte(attendu: Set<TypePiste>) = attendu.isEmpty() || this in attendu

private fun causeEchec(
    constat: Constat,
    attendu: Set<TypePiste>,
): Cause? {
    val pistes = constat.pistes.filter { it.type.compte(attendu) }
    val types = pistes.map { it.type }.toSet()
    return when {
        constat.panne != null -> constat.panne.cause()
        types.isEmpty() || !types.containsAll(attendu) -> Cause.PISTE_ABSENTE
        types.any { type -> pistes.none { it.type == type && it.lisible } } -> Cause.NON_PRIS_EN_CHARGE
        TypePiste.IMAGE in types && !constat.imageAffichee -> Cause.PAS_D_IMAGE
        constat.positionMs < AVANCE_MINIMALE_MS -> Cause.FIGE
        TypePiste.TEXTE in attendu && !constat.texteAffiche -> Cause.PAS_DE_TEXTE
        else -> null
    }
}

private fun Panne.cause() =
    when (this) {
        Panne.FORMAT, Panne.PROTEGE -> Cause.NON_PRIS_EN_CHARGE
        Panne.CERTIFICAT -> Cause.CERTIFICAT
        Panne.RESEAU, Panne.REFUS, Panne.COMPLET -> Cause.RESEAU
        Panne.AUTRE -> Cause.AUTRE
    }
